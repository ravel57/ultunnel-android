package ru.ravel.ultunnel

//import io.nekohasekai.sfa.vendor.Vendor
import android.app.Application
import android.app.NotificationManager
import android.content.ClipboardManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.SetupOptions
import ru.ravel.ultunnel.bg.AppChangeReceiver
import ru.ravel.ultunnel.bg.CrashReportManager
import ru.ravel.ultunnel.bg.OOMReportManager
import ru.ravel.ultunnel.bg.PowerReportManager
import ru.ravel.ultunnel.bg.UpdateProfileWork
import ru.ravel.ultunnel.bg.SubscriptionRefreshWorker
import ru.ravel.ultunnel.bg.EventNotifier
import ru.ravel.ultunnel.update.AppUpdateWorker
import ru.ravel.ultunnel.compose.screen.tools.TaildropFiles
import ru.ravel.ultunnel.compose.theme.Appearance
import ru.ravel.ultunnel.constant.Bugs
import ru.ravel.ultunnel.constant.SettingsKey
import ru.ravel.ultunnel.database.Settings
import ru.ravel.ultunnel.utils.AppLifecycleObserver
import ru.ravel.ultunnel.utils.HookModuleUpdateNotifier
import ru.ravel.ultunnel.utils.HookStatusClient
import ru.ravel.ultunnel.utils.PrivilegeSettingsClient
import ru.ravel.ultunnel.vendor.PackageQueryManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject
import java.io.File
import java.util.Locale
import ru.ravel.ultunnel.Application as BoxApplication

class Application : Application() {
	private val setupAccess = Mutex()
	private var workingDir: File? = null
	private var setupCompleted = false
	private val welcomeInitialized = CompletableDeferred<Unit>()

	suspend fun needsWelcome(): Boolean {
		welcomeInitialized.await()
		return !Settings.welcomeCompleted
	}

	override fun attachBaseContext(base: Context?) {
		super.attachBaseContext(base)
		application = this
	}

	override fun onCreate() {
		super.onCreate()
		AppCompatDelegate.setDefaultNightMode(Appearance.load(this).nightMode)
		AppLifecycleObserver.register(this)

//        Seq.setContext(this)
		runCatching {
			Libbox.setLocale(Locale.getDefault().toLanguageTag())
		}.onFailure {
			Log.d("Application", "set locale: ${it.message}")
		}

		filesDir.mkdirs()
		cacheDir.mkdirs()
		installWorkingDir()

		@Suppress("OPT_IN_USAGE")
		GlobalScope.launch(Dispatchers.IO) {
			Settings.dataStore.initialize()
			if (Settings.dataStore.getBoolean(SettingsKey.WELCOME_COMPLETED) == null) {
				// Record the decision before this release updates lastRunVersionCode.
				val existingInstallation = Settings.lastRunVersionCode > 0
				if (!existingInstallation && Settings.dataStore.getBoolean(SettingsKey.ANONYMOUS_DATA_CONSENT) == null) {
					Settings.anonymousDataConsent = true
				}
				Settings.welcomeCompleted = existingInstallation
			}
			welcomeInitialized.complete(Unit)
			runCatching {
				HookStatusClient.register(this@Application)
			}.onFailure {
				Log.w("Application", "HookStatusClient disabled", it)
			}
			runCatching {
				PrivilegeSettingsClient.register(this@Application)
			}.onFailure {
				Log.w("Application", "PrivilegeSettingsClient disabled", it)
			}
			PackageQueryManager.registerListeners()
			runCatching {
				setupLibbox()
			}.onFailure {
				Log.w("Application", "setup libbox: ${it.message}")
			}
			UpdateProfileWork.reconfigureUpdater()
			runCatching {
				val lastRun = Settings.lastRunVersionCode
				if (lastRun != BuildConfig.VERSION_CODE) {
					Settings.lastRunVersionCode = BuildConfig.VERSION_CODE
					if (lastRun in 1 until BuildConfig.VERSION_CODE) {
						EventNotifier.notify(
							EventNotifier.ID_UPDATE,
							getString(R.string.app_updated_title),
							getString(R.string.app_updated_text, BuildConfig.VERSION_NAME),
							onlyInBackground = false,
						)
					}
				}
			}
			runCatching {
				SubscriptionRefreshWorker.schedule(this@Application)
				AppUpdateWorker.schedule(this@Application)
			}.onFailure {
				Log.w("Application", "schedule background updates", it)
			}

			runCatching {
				HookModuleUpdateNotifier.sync(this@Application)
			TaildropFiles.cleanCache()
			}.onFailure {
				android.util.Log.w("Application", "HookModuleUpdateNotifier failed", it)
			}
		}
	}

	private fun installWorkingDir(): File {
		workingDir?.let { return it }
		val dir = getExternalFilesDir(null) ?: filesDir
		dir.mkdirs()
		CrashReportManager.install(dir, filesDir)
		OOMReportManager.install(dir)
		PowerReportManager.install(dir)
		workingDir = dir
		return dir
	}

	suspend fun setupLibbox() = setupAccess.withLock {
		if (setupCompleted) return@withLock
		val dir = installWorkingDir()
		Libbox.setup(createSetupOptions(filesDir, dir, cacheDir))
		setupCompleted = true
	}

	fun reloadSetupOptions() {
		val dir = installWorkingDir()
		Libbox.reloadSetupOptions(createSetupOptions(filesDir, dir, cacheDir))
	}

	private fun createSetupOptions(baseDir: File, workingDir: File, tempDir: File): SetupOptions = SetupOptions().also {
		it.basePath = baseDir.path
		it.workingPath = workingDir.path
		it.tempPath = tempDir.path
		it.fixAndroidStack = Bugs.fixAndroidStack
		it.logMaxLines = 3000
		it.debug = false
		it.crashReportSource = "Application"
		it.appVersion = BuildConfig.VERSION_CODE.toString()
		it.appMarketingVersion = BuildConfig.VERSION_NAME
		it.oomKillerEnabled = Settings.oomKillerEnabled
		it.oomKillerDisabled = Settings.oomKillerDisabled
		it.oomMemoryLimit = Settings.oomMemoryLimitMB.toLong() * 1024L * 1024L
		it.powerReportEnabled = Settings.powerReportEnabled
		it.platformMetadata = JSONObject().apply {
			put("os", "Android " + Build.VERSION.RELEASE)
			put("sdk", Build.VERSION.SDK_INT)
			put("manufacturer", Build.MANUFACTURER)
			put("model", Build.MODEL)
		}.toString()
	}

	companion object {
		lateinit var application: BoxApplication
		val notification by lazy { application.getSystemService<NotificationManager>()!! }
		val connectivity by lazy { application.getSystemService<ConnectivityManager>()!! }
		val packageManager by lazy { application.packageManager }
		val powerManager by lazy { application.getSystemService<PowerManager>()!! }
		val notificationManager by lazy { application.getSystemService<NotificationManager>()!! }
		val wifiManager by lazy { application.getSystemService<WifiManager>()!! }
		val clipboard by lazy { application.getSystemService<ClipboardManager>()!! }

		fun localizedString(@StringRes resId: Int, vararg formatArgs: Any): String {
			val localizedContext = ContextCompat.getContextForLanguage(application)
			return if (formatArgs.isEmpty()) {
				localizedContext.getString(resId)
			} else {
				localizedContext.getString(resId, *formatArgs)
			}
		}
	}

}