package ru.ravel.ultunnel.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import ru.ravel.ultunnel.Application
import ru.ravel.ultunnel.BuildConfig
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.bg.EventNotifier
import ru.ravel.ultunnel.constant.Status
import ru.ravel.ultunnel.database.Settings
import ru.ravel.ultunnel.utils.CheckServiceRunner
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Обновление приложения с apk.ultunnel.ru — тот же сервер раздачи, что win/mac.ultunnel.ru
 * у десктопа (updater.rs): `GET /update?version=…&format=json` → описание сборки,
 * `GET /{version}` → сам APK. Сборка проверяется по sha256 и размеру, затем — что это
 * наш пакет, новее текущего и подписан тем же ключом, и ставится через PackageInstaller.
 */
object UltunnelUpdater {

	private const val TAG = "UltunnelUpdater"
	const val HOST = "apk.ultunnel.ru"
	const val CHECK_INTERVAL_MS = 6 * 3600 * 1000L

	/** В Play-сборке обновления приходят из Google Play, ставить APK мимо него нельзя. */
	val supported: Boolean get() = BuildConfig.FLAVOR != "play"

	val currentVersion: String get() = BuildConfig.VERSION_NAME
	val currentVersionCode: Int get() = BuildConfig.VERSION_CODE

	data class Release(
		val version: String,
		val versionCode: Int?,
		val fileName: String?,
		val sizeBytes: Long?,
		val sha256: String?,
		val releaseNotes: String?,
		val mandatory: Boolean,
		val publishedAt: String?,
	)

	data class State(
		val checking: Boolean = false,
		val lastCheckedAt: Long? = null,
		val available: Release? = null,
		val downloading: Boolean = false,
		val downloadedBytes: Long = 0,
		val totalBytes: Long? = null,
		val readyFile: File? = null,
		val installing: Boolean = false,
		val error: String? = null,
	)

	private val _state = MutableStateFlow(State())
	val state: StateFlow<State> = _state.asStateFlow()
	private val busy = Mutex()

	// region Версии

	private fun splitVersion(v: String): List<String> =
		v.trim().removePrefix("v").split('.', '-', '_', '+').filter { it.isNotEmpty() }

	private fun compareParts(a: String, b: String): Int {
		val x = a.toLongOrNull()
		val y = b.toLongOrNull()
		return when {
			x != null && y != null -> x.compareTo(y)
			// число старше суффикса: 1.4.1 новее 1.4.rc1
			x != null -> 1
			y != null -> -1
			else -> a.lowercase().compareTo(b.lowercase())
		}
	}

	/** Как compare_versions на десктопе и AppVersions.kt на сервере. */
	fun compareVersions(left: String, right: String): Int {
		val a = splitVersion(left)
		val b = splitVersion(right)
		for (i in 0 until maxOf(a.size, b.size)) {
			val pa = a.getOrNull(i)
			val pb = b.getOrNull(i)
			val r = when {
				pa == null && pb == null -> 0
				// «1.4» и «1.4.0» равны; релиз старше своей пре-сборки «1.4-rc1»
				pa == null -> if (pb!!.all { it.isDigit() }) compareParts("0", pb) else 1
				pb == null -> if (pa.all { it.isDigit() }) compareParts(pa, "0") else -1
				else -> compareParts(pa, pb)
			}
			if (r != 0) return r
		}
		return 0
	}

	/** Версия годится для пути на сервере раздачи (`apk.ultunnel.ru/1.4.2`). */
	fun validVersion(v: String): Boolean =
		v.isNotEmpty() && v.length <= 64 && v[0].isDigit() && v.all { it.isLetterOrDigit() || it in "._+-" }

	/** Сборка новее установленной: по versionCode, если сервер его прислал, иначе по имени версии. */
	fun isNewer(release: Release): Boolean {
		if (!validVersion(release.version)) return false
		release.versionCode?.let { return it > currentVersionCode }
		return compareVersions(release.version, currentVersion) > 0
	}

	// endregion

	fun parseRelease(json: String): Release? {
		val o = JSONObject(json)
		val version = o.optString("version").takeIf { o.has("version") && !o.isNull("version") && it.isNotBlank() }
			?: return null
		fun str(key: String) = if (o.has(key) && !o.isNull(key)) o.optString(key).takeIf { it.isNotBlank() } else null
		return Release(
			version = version,
			versionCode = if (o.has("versionCode") && !o.isNull("versionCode")) o.optInt("versionCode") else null,
			fileName = str("fileName"),
			sizeBytes = if (o.has("sizeBytes") && !o.isNull("sizeBytes")) o.optLong("sizeBytes") else null,
			sha256 = str("sha256"),
			releaseNotes = str("releaseNotes"),
			mandatory = o.optBoolean("mandatory", false),
			publishedAt = str("publishedAt"),
		)
	}

	private fun open(url: String, timeoutMs: Int): HttpURLConnection {
		val connection = URL(url).openConnection() as HttpURLConnection
		connection.connectTimeout = 15_000
		connection.readTimeout = timeoutMs
		// сборку берём только с нашего хоста: перенаправление на чужой не выполняем
		connection.instanceFollowRedirects = false
		connection.setRequestProperty("User-Agent", "ultunnel-android/$currentVersion")
		return connection
	}

	/** Проверяет наличие новой версии. @return более новая сборка или null. */
	suspend fun check(): Release? = withContext(Dispatchers.IO) {
		if (!supported) return@withContext null
		_state.update { it.copy(checking = true, error = null) }
		try {
			val url = "https://$HOST/update?version=${URLEncoder.encode(currentVersion, "UTF-8")}" +
				"&versionCode=$currentVersionCode&format=json"
			val connection = open(url, 20_000)
			val body = try {
				connection.setRequestProperty("Accept", "application/json")
				when (val code = connection.responseCode) {
					HttpURLConnection.HTTP_OK -> connection.inputStream.bufferedReader().readText()
					HttpURLConnection.HTTP_NOT_FOUND -> throw IOException(Application.localizedString(R.string.updater_no_android_build))
					in 300..399 -> throw IOException(Application.localizedString(R.string.updater_redirect, code))
					else -> throw IOException(Application.localizedString(R.string.updater_http_error, code))
				}
			} finally {
				connection.disconnect()
			}
			val release = try {
				parseRelease(body)
			} catch (e: Exception) {
				throw IOException(Application.localizedString(R.string.updater_invalid_response))
			}
			// Сервер тоже сравнивает версии, но доверяем только своему сравнению:
			// откат на старую сборку не должен ставиться.
			val newer = release?.takeIf { isNewer(it) }
			val now = System.currentTimeMillis()
			Settings.appUpdateCheckedAt = now
			_state.update {
				it.copy(
					checking = false,
					lastCheckedAt = now,
					available = newer,
					readyFile = it.readyFile?.takeIf { newer != null && it.name == apkName(newer) },
				)
			}
			withContext(Dispatchers.Main) { UpdateState.hasUpdate.value = newer != null }
			Log.i(TAG, "check: current $currentVersion ($currentVersionCode), server ${release?.version} (${release?.versionCode}) → ${newer != null}")
			newer
		} catch (e: Exception) {
			Log.w(TAG, "check failed: ${e.message}")
			_state.update { it.copy(checking = false, error = e.message ?: e.javaClass.simpleName) }
			throw e
		}
	}

	private fun updatesDir() = File(Application.application.cacheDir, "updates").also { it.mkdirs() }

	private fun apkName(release: Release) = "ultunnel-${release.version}.apk"

	/** Скачивает и проверяет сборку. Уже скачанную и проверенную повторно не качает. */
	suspend fun download(release: Release): File = withContext(Dispatchers.IO) {
		busy.withLock {
			require(validVersion(release.version)) { Application.localizedString(R.string.updater_invalid_version, release.version) }
			val target = File(updatesDir(), apkName(release))
			if (target.exists() && runCatching { verify(target, release) }.isSuccess) {
				_state.update { it.copy(readyFile = target) }
				return@withLock target
			}
			// старые скачанные версии больше не нужны
			updatesDir().listFiles()?.forEach { it.delete() }

			_state.update { it.copy(downloading = true, downloadedBytes = 0, totalBytes = release.sizeBytes, error = null) }
			val part = File(updatesDir(), "${apkName(release)}.part")
			try {
				// качаем конкретную версию: если пока мы качаем, опубликуют новую,
				// sha256 из проверки всё равно совпадёт
				val connection = open("https://$HOST/${release.version}", 60_000)
				try {
					val code = connection.responseCode
					if (code != HttpURLConnection.HTTP_OK) throw IOException(Application.localizedString(R.string.updater_http_error, code))
					val total = connection.contentLengthLong.takeIf { it > 0 } ?: release.sizeBytes
					connection.inputStream.use { input ->
						part.outputStream().use { output ->
							val buffer = ByteArray(64 * 1024)
							var done = 0L
							var lastEmit = 0L
							while (true) {
								val n = input.read(buffer)
								if (n < 0) break
								output.write(buffer, 0, n)
								done += n
								val now = System.currentTimeMillis()
								if (now - lastEmit > 300) {
									lastEmit = now
									_state.update { it.copy(downloadedBytes = done, totalBytes = total) }
								}
							}
						}
					}
				} finally {
					connection.disconnect()
				}
				verify(part, release)
				if (!part.renameTo(target)) throw IOException(Application.localizedString(R.string.updater_save_failed))
				_state.update { it.copy(downloading = false, readyFile = target, downloadedBytes = target.length()) }
				target
			} catch (e: Exception) {
				part.delete()
				_state.update { it.copy(downloading = false, error = e.message ?: e.javaClass.simpleName) }
				throw e
			}
		}
	}

	private fun verify(file: File, release: Release) {
		release.sizeBytes?.let { size ->
			if (file.length() != size) throw IOException(Application.localizedString(R.string.updater_size_mismatch, file.length(), size))
		}
		val expected = release.sha256?.lowercase()?.trim()
			?: throw IOException(Application.localizedString(R.string.updater_missing_sha256))
		val digest = MessageDigest.getInstance("SHA-256")
		FileInputStream(file).use { input ->
			val buffer = ByteArray(64 * 1024)
			while (true) {
				val n = input.read(buffer)
				if (n < 0) break
				digest.update(buffer, 0, n)
			}
		}
		val actual = digest.digest().joinToString("") { "%02x".format(it) }
		if (actual != expected) throw IOException(Application.localizedString(R.string.updater_checksum_mismatch))
		verifyPackage(file)
	}

	/** Это наш пакет, он новее установленного и подписан тем же ключом. */
	@Suppress("DEPRECATION")
	private fun verifyPackage(file: File) {
		val pm = Application.application.packageManager
		val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
			PackageManager.GET_SIGNING_CERTIFICATES
		} else {
			PackageManager.GET_SIGNATURES
		}
		val archive = pm.getPackageArchiveInfo(file.path, flags) ?: throw IOException(Application.localizedString(R.string.updater_not_apk))
		val packageName = Application.application.packageName
		if (archive.packageName != packageName) throw IOException(Application.localizedString(R.string.updater_wrong_package, archive.packageName))
		val archiveCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) archive.longVersionCode else archive.versionCode.toLong()
		if (archiveCode <= currentVersionCode) throw IOException(Application.localizedString(R.string.updater_not_newer, archiveCode))
		val installed = pm.getPackageInfo(packageName, flags)
		val expected = signatures(installed)
		val actual = signatures(archive)
		// Если система не отдала подписи архива, её проверит сам PackageInstaller при установке.
		if (expected.isNotEmpty() && actual.isNotEmpty() && expected != actual) {
			throw IOException(Application.localizedString(R.string.updater_wrong_signature))
		}
	}

	@Suppress("DEPRECATION")
	private fun signatures(info: PackageInfo): Set<String> {
		val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
			val signing = info.signingInfo ?: return emptySet()
			if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
		} else {
			info.signatures
		} ?: return emptySet()
		return raw.map { sig ->
			MessageDigest.getInstance("SHA-256").digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
		}.toSet()
	}

	/** Запускает установку. Результат придёт в [UpdateInstallReceiver]. */
	suspend fun install(context: Context, file: File) = withContext(Dispatchers.IO) {
		val installer = context.packageManager.packageInstaller
		val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
		params.setAppPackageName(context.packageName)
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
			// Тихо, если приложение само себя ставило ранее; иначе Android спросит пользователя.
			params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
		}
		_state.update { it.copy(installing = true, error = null) }
		// VPN был включён — подключиться снова после замены пакета (см. BootReceiver).
		Settings.resumeVpnAfterUpdate = CheckServiceRunner.serviceStatus.value == Status.Started || Settings.startedByUser
		try {
			val sessionId = installer.createSession(params)
			installer.openSession(sessionId).use { session ->
				session.openWrite("update.apk", 0, file.length()).use { output ->
					FileInputStream(file).use { it.copyTo(output) }
					session.fsync(output)
				}
				val intent = Intent(context, UpdateInstallReceiver::class.java).setAction(UpdateInstallReceiver.ACTION)
				val flags = PendingIntent.FLAG_UPDATE_CURRENT or
					(if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
				session.commit(PendingIntent.getBroadcast(context, sessionId, intent, flags).intentSender)
			}
		} catch (e: Exception) {
			onInstallFinished(e.message ?: e.javaClass.simpleName)
			throw e
		}
	}

	internal fun onInstallFinished(error: String?) {
		_state.update { it.copy(installing = false, error = error) }
		if (error != null) Settings.resumeVpnAfterUpdate = false
	}

	/** Фоновая проверка: ставит сам при включённом автообновлении, иначе уведомляет. */
	suspend fun backgroundCheck(context: Context) {
		val release = check() ?: return
		val canAutoInstall = Settings.appAutoUpdate && Settings.appUpdateAttemptedVersion != release.version
		if (!canAutoInstall) {
			notifyAvailable(context, release)
			return
		}
		val file = download(release)
		// Защита от цикла «установка → перезапуск → установка», если обновление не встаёт.
		Settings.appUpdateAttemptedVersion = release.version
		Settings.dataStore.flush()
		install(context, file)
	}

	fun notifyAvailable(context: Context, release: Release) {
		EventNotifier.notify(
			EventNotifier.ID_UPDATE,
			context.getString(R.string.app_update_available_title),
			context.getString(R.string.app_update_available_text, release.version),
			onlyInBackground = false,
		)
	}
}
