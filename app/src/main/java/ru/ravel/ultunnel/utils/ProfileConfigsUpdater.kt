package ru.ravel.ultunnel.utils

import android.content.Context
import android.util.Log
import android.widget.Toast
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.nekohasekai.libbox.Libbox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ru.ravel.ultunnel.Application
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.bg.DefaultNetworkMonitor
import ru.ravel.ultunnel.bg.SubscriptionRefreshWorker
import ru.ravel.ultunnel.database.Profile
import ru.ravel.ultunnel.database.ProfileManager
import ru.ravel.ultunnel.database.Settings
import ru.ravel.ultunnel.database.TypedProfile
import ru.ravel.ultunnel.model.ConfigFileFromServer
import ru.ravel.ultunnel.model.ConfigWithServerName
import java.io.File
import java.io.IOException

object ProfileConfigsUpdater {

	private const val TAG = "ProfileConfigsUpdater"
	private val mutex = Mutex()

	/** Итог синхронизации списка серверов. */
	data class SyncResult(val total: Int, val added: Int, val removed: Int, val updated: Int) {
		val changed: Boolean get() = added + removed + updated > 0
	}

	/** Обновление по кнопке: с сообщениями пользователю. */
	suspend fun refreshProfiles(context: Context): Boolean {
		if (Settings.accessKey.isBlank()) {
			toast(context, Application.localizedString(R.string.profiles_updater_enter_key))
			return false
		}
		val result = runCatching { sync(context) }
		result.onSuccess {
			toast(context, Application.localizedString(if (it.changed) R.string.profiles_updater_updated else R.string.profiles_updater_unchanged))
			SubscriptionRefreshWorker.schedule(context)
		}.onFailure {
			if (it is CancellationException) throw it
			Log.e(TAG, "refreshProfiles", it)
			toast(context, Application.localizedString(R.string.profiles_updater_failed, it.message ?: it.javaClass.simpleName))
		}
		return result.isSuccess
	}

	/**
	 * Загружает список серверов и приводит к нему профили на месте: совпадающие по имени
	 * профили сохраняют id (выбор, рейтинг и порядок не сбрасываются), VPN не останавливается —
	 * если изменился конфиг выбранного профиля, сервис перезагружается.
	 * @throws IOException если сервер недоступен или ответ некорректен.
	 */
	suspend fun sync(context: Context): SyncResult = withContext(Dispatchers.IO) {
		val key = Settings.accessKey.trim()
		if (key.isEmpty()) throw IOException(Application.localizedString(R.string.profiles_updater_no_key))
		mutex.withLock {
			val response = try {
				DeviceLicense.profiles(context, key)
			} catch (e: CancellationException) {
				throw e
			} catch (e: DeviceLicense.LicenseException) {
				throw e
			} catch (e: Exception) {
				val fallback = syncLocalOlcrtcFromDocuments()
				if (fallback != null) {
					Log.w(TAG, "Server unreachable (${e.message}); refreshed olcRTC from Yandex document: $fallback")
					return@withLock fallback
				}
				throw e
			}
			val fetched = fetchData(response)
			if (fetched.isEmpty()) throw IOException(Application.localizedString(R.string.profiles_updater_empty_list))
			if (Settings.accessKey.trim() != key) throw IOException(Application.localizedString(R.string.profiles_updater_no_key))
			val enriched = enrichOlcrtcFromDocuments(fetched)
			apply(context, enriched)
		}
	}

	private suspend fun enrichOlcrtcFromDocuments(fetched: List<ConfigFileFromServer>): List<ConfigFileFromServer> {
		val docUrls = fetched.mapNotNull { it.olcrtcDocUrl?.trim()?.takeIf(String::isNotEmpty) }.distinct()
		if (docUrls.isEmpty()) return fetched
		val roomsByUrl = OlcrtcDocumentClient.fetchRoomsByUrl(docUrls, DefaultNetworkMonitor.defaultNetwork)
		if (roomsByUrl.isEmpty()) return fetched
		return applyOlcrtcDocumentRooms(fetched, roomsByUrl)
	}

	internal fun applyOlcrtcDocumentRooms(
		fetched: List<ConfigFileFromServer>,
		roomsByUrl: Map<String, String>,
	): List<ConfigFileFromServer> = fetched.map { config ->
		val docUrl = config.olcrtcDocUrl?.trim().orEmpty()
		if (docUrl.isEmpty()) return@map config
		val room = roomsByUrl[docUrl] ?: return@map config
		val updated = OlcrtcDocumentClient.applyRoomIfOlcrtc(config.content, room) ?: return@map config
		if (updated == config.content) config else config.copy(content = updated)
	}

	private suspend fun syncLocalOlcrtcFromDocuments(): SyncResult? {
		val existing = ProfileManager.list()
		val targets = existing.mapNotNull { profile ->
			val docUrl = profile.typed.olcrtcDocURL.trim()
			if (docUrl.isEmpty()) return@mapNotNull null
			val file = File(profile.typed.path)
			val raw = runCatching { file.readText() }.getOrNull() ?: return@mapNotNull null
			if (!MobileProfileConfig.isOlcrtc(raw)) return@mapNotNull null
			Triple(profile, file, docUrl to raw)
		}
		if (targets.isEmpty()) return null

		val roomsByUrl = OlcrtcDocumentClient.fetchRoomsByUrl(
			targets.map { it.third.first }.distinct(),
			DefaultNetworkMonitor.defaultNetwork,
		)
		if (roomsByUrl.isEmpty()) return null

		val previousSelected = Settings.selectedProfile
		var updated = 0
		var selectedContentChanged = false
		for ((profile, file, pair) in targets) {
			val (docUrl, raw) = pair
			val room = roomsByUrl[docUrl] ?: continue
			val nextContent = OlcrtcDocumentClient.applyRoomIfOlcrtc(raw, room) ?: continue
			if (nextContent != raw) {
				file.parentFile?.mkdirs()
				file.writeText(nextContent)
				updated++
				if (profile.id == previousSelected) selectedContentChanged = true
			}
		}
		if (selectedContentChanged) {
			runCatching { Libbox.newStandaloneCommandClient().serviceReload() }
		}
		return SyncResult(total = existing.size, added = 0, removed = 0, updated = updated)
	}

	private suspend fun apply(context: Context, fetched: List<ConfigFileFromServer>): SyncResult {
		val configDirectory = File(context.filesDir, "configs").also { it.mkdirs() }
		val existing = ProfileManager.list()
		val unused = existing.toMutableList()
		val previousSelected = Settings.selectedProfile
		var added = 0
		var updated = 0
		var selectedContentChanged = false
		val toUpdate = mutableListOf<Profile>()

		fetched.forEachIndexed { index, config ->
			val match = unused.firstOrNull { it.name == config.name }
			if (match != null) {
				unused.remove(match)
				val file = File(match.typed.path)
				val existingContent = runCatching { file.readText() }.getOrNull()
				val nextContent = OlcrtcDocumentClient.preserveRoomIfMissing(config.content, existingContent)
				val contentChanged = existingContent != nextContent
				val subscriptionUrl = config.subscriptionUrl.orEmpty()
				val speedtestUrl = config.speedtestBaseUrl.orEmpty()
				val olcrtcDocUrl = config.olcrtcDocUrl.orEmpty()
				val metaChanged = match.typed.subscriptionURL != subscriptionUrl ||
					match.typed.speedtestBaseURL != speedtestUrl ||
					match.typed.olcrtcDocURL != olcrtcDocUrl ||
					match.userOrder != index.toLong()
				if (contentChanged) {
					file.parentFile?.mkdirs()
					file.writeText(nextContent)
					if (match.id == previousSelected) selectedContentChanged = true
				}
				if (contentChanged || metaChanged) {
					match.typed.subscriptionURL = subscriptionUrl
					match.typed.speedtestBaseURL = speedtestUrl
					match.typed.olcrtcDocURL = olcrtcDocUrl
					match.userOrder = index.toLong()
					toUpdate += match
					if (contentChanged) updated++
				}
			} else {
				val typedProfile = TypedProfile()
				val configFile = File(configDirectory, "${ProfileManager.nextFileID()}.json")
				typedProfile.path = configFile.path
				typedProfile.subscriptionURL = config.subscriptionUrl.orEmpty()
				typedProfile.speedtestBaseURL = config.speedtestBaseUrl.orEmpty()
				typedProfile.olcrtcDocURL = config.olcrtcDocUrl.orEmpty()
				configFile.writeText(config.content)
				val profile = Profile(name = config.name, typed = typedProfile)
				profile.userOrder = index.toLong()
				ProfileManager.create(profile)
				added++
			}
		}
		if (toUpdate.isNotEmpty()) ProfileManager.update(toUpdate)
		if (unused.isNotEmpty()) {
			ProfileManager.delete(unused)
			unused.forEach { profile ->
				val file = File(profile.typed.path)
				if (file.parentFile?.canonicalPath == configDirectory.canonicalPath) file.delete()
			}
		}

		val profiles = ProfileManager.list()
		val selected = profiles.firstOrNull { it.id == previousSelected } ?: profiles.firstOrNull()
		val selectionChanged = (selected?.id ?: -1L) != previousSelected
		if (selectionChanged) {
			Settings.selectedProfile = selected?.id ?: -1L
			ProfileManager.notifySelectionChanged()
		}
		Settings.rebuildServiceMode()
		Settings.subscriptionUpdatedAt = System.currentTimeMillis()
		DeviceLicense.markMigratedProfiles(context)
		Settings.dataStore.flush()

		if (selectedContentChanged || selectionChanged) {
			// Сервис не запущен — reload просто не к чему применить.
			runCatching { Libbox.newStandaloneCommandClient().serviceReload() }
		}
		return SyncResult(total = fetched.size, added = added, removed = unused.size, updated = updated)
	}

	internal fun fetchData(content: String): List<ConfigFileFromServer> {
		val gson = Gson()
		val jsonElement = try {
			JsonParser.parseString(content).asJsonObject.get("data")
		} catch (e: Exception) {
			throw IOException(Application.localizedString(R.string.profiles_updater_invalid_response))
		}
		if (!jsonElement.isJsonArray) throw IOException(Application.localizedString(R.string.profiles_updater_invalid_response))
		return jsonElement.asJsonArray.flatMap { configWithServerName ->
			val json = gson.fromJson(configWithServerName, ConfigWithServerName::class.java)
			val serverOlcrtcDocUrl = json.olcrtcDocUrl?.trim()?.takeIf { it.isNotEmpty() }
			json.configs
				.map { gson.fromJson(it, JsonObject::class.java) }
				.map { cfgJson ->
					val normalized = MobileProfileConfig.normalize(org.json.JSONObject(cfgJson.toString()))
					val protocol = MobileProfileConfig.protocol(normalized)
					val contentStr = if (protocol == "olcrtc") {
						OlcrtcDocumentClient.ensureIceHintIfOlcrtc(normalized.toString())
					} else {
						normalized.toString()
					}
					ConfigFileFromServer(
						content = contentStr,
						name = "${json.server}-$protocol",
						subscriptionUrl = json.subscriptionUrl,
						speedtestBaseUrl = json.speedtestBaseUrl,
						olcrtcDocUrl = if (protocol == "olcrtc") serverOlcrtcDocUrl else null,
					)
				}
		}
	}

	private suspend fun toast(context: Context, text: String) = withContext(Dispatchers.Main) {
		Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
	}
}
