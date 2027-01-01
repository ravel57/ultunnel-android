package ru.ravel.ultunnel.database

import android.os.Build
import androidx.room.Room
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import io.nekohasekai.libbox.Libbox
import ru.ravel.ultunnel.Application
import ru.ravel.ultunnel.BuildConfig
import ru.ravel.ultunnel.bg.ProxyService
import ru.ravel.ultunnel.bg.VPNService
import ru.ravel.ultunnel.constant.Path
import ru.ravel.ultunnel.constant.ServiceMode
import ru.ravel.ultunnel.constant.SettingsKey
import ru.ravel.ultunnel.database.preference.KeyValueDatabase
import ru.ravel.ultunnel.database.preference.RoomPreferenceDataStore
import ru.ravel.ultunnel.ktx.boolean
import ru.ravel.ultunnel.ktx.int
import ru.ravel.ultunnel.ktx.long
import ru.ravel.ultunnel.ktx.map
import ru.ravel.ultunnel.ktx.string
import ru.ravel.ultunnel.ktx.stringSet
import java.io.File

object Settings {
	@OptIn(DelicateCoroutinesApi::class)
	private val instance by lazy {
		Application.application.getDatabasePath(Path.SETTINGS_DATABASE_PATH).parentFile?.mkdirs()
		Room.databaseBuilder(
			Application.application,
			KeyValueDatabase::class.java,
			Path.SETTINGS_DATABASE_PATH,
		).fallbackToDestructiveMigration()
			.enableMultiInstanceInvalidation()
			.setQueryExecutor { GlobalScope.launch { it.run() } }
			.build()
	}
	val dataStore = RoomPreferenceDataStore { instance.keyValuePairDao() }
	var selectedProfile by dataStore.long(SettingsKey.SELECTED_PROFILE) { -1L }
	var serviceMode by dataStore.string(SettingsKey.SERVICE_MODE) { ServiceMode.NORMAL }
	var startedByUser by dataStore.boolean(SettingsKey.STARTED_BY_USER)

	var updateSource by dataStore.string(SettingsKey.UPDATE_SOURCE) { "github" }
	var checkUpdateEnabled by dataStore.boolean(SettingsKey.CHECK_UPDATE_ENABLED) { false }
	var updateCheckPrompted by dataStore.boolean(SettingsKey.UPDATE_CHECK_PROMPTED) { false }
	var updateTrack by dataStore.string(SettingsKey.UPDATE_TRACK) {
		val versionName = BuildConfig.VERSION_NAME.lowercase()
		if (versionName.contains("-alpha") ||
			versionName.contains("-beta") ||
			versionName.contains("-rc")
		) {
			"beta"
		} else {
			"stable"
		}
	}
	var githubToken by dataStore.string(SettingsKey.GITHUB_TOKEN) { "" }
	var silentInstallEnabled by dataStore.boolean(SettingsKey.SILENT_INSTALL_ENABLED) { false }
	var silentInstallMethod by dataStore.string(SettingsKey.SILENT_INSTALL_METHOD) {
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
			"PACKAGE_INSTALLER"
		} else {
			"SHIZUKU"
		}
	}
	var fdroidMirrorUrl by dataStore.string(SettingsKey.FDROID_MIRROR_URL) { "https://f-droid.org/repo" }
	var fdroidCustomMirrors by dataStore.stringSet(SettingsKey.FDROID_CUSTOM_MIRRORS) { emptySet() }
	var autoUpdateEnabled by dataStore.boolean(SettingsKey.AUTO_UPDATE_ENABLED) { false }
	var dynamicNotification by dataStore.boolean(SettingsKey.DYNAMIC_NOTIFICATION) { true }
	var disableDeprecatedWarnings by dataStore.boolean(SettingsKey.DISABLE_DEPRECATED_WARNINGS) { false }

	const val PER_APP_PROXY_DISABLED = 0
	const val PER_APP_PROXY_EXCLUDE = 1
	const val PER_APP_PROXY_INCLUDE = 2

	var autoRecoveryEnabled by dataStore.boolean(SettingsKey.AUTO_RECOVERY_ENABLED) { true }
	var autoRedirect by dataStore.boolean(SettingsKey.AUTO_REDIRECT) { false }
	var perAppProxyEnabled by dataStore.boolean(SettingsKey.PER_APP_PROXY_ENABLED) { false }
	var perAppProxyMode by dataStore.int(SettingsKey.PER_APP_PROXY_MODE) {
		// Old app lists without a stored mode were exclusion lists.
		if (perAppProxyList.isEmpty()) PER_APP_PROXY_INCLUDE else PER_APP_PROXY_EXCLUDE
	}
	var perAppProxyList by dataStore.stringSet(SettingsKey.PER_APP_PROXY_LIST) { emptySet() }
	var perAppProxyManagedMode by dataStore.boolean(SettingsKey.PER_APP_PROXY_MANAGED_MODE) { false }
	var perAppProxyManagedList by dataStore.stringSet(SettingsKey.PER_APP_PROXY_MANAGED_LIST) { emptySet() }

	const val PACKAGE_QUERY_MODE_SHIZUKU = "SHIZUKU"
	const val PACKAGE_QUERY_MODE_ROOT = "ROOT"
	const val PACKAGE_QUERY_MODE_VISIBLE = "VISIBLE"
	var perAppProxyPackageQueryMode by dataStore.string(SettingsKey.PER_APP_PROXY_PACKAGE_QUERY_MODE) { PACKAGE_QUERY_MODE_SHIZUKU }

	fun getEffectivePerAppProxyMode(): Int = if (perAppProxyManagedMode) {
		PER_APP_PROXY_EXCLUDE
	} else {
		perAppProxyMode
	}

	fun getEffectivePerAppProxyList(): Set<String> = if (perAppProxyManagedMode) {
		perAppProxyManagedList
	} else {
		perAppProxyList
	}

	var allowBypass by dataStore.boolean(SettingsKey.ALLOW_BYPASS) { false }
	var systemProxyEnabled by dataStore.boolean(SettingsKey.SYSTEM_PROXY_ENABLED) { true }

	var privilegeSettingsEnabled by dataStore.boolean(SettingsKey.PRIVILEGE_SETTINGS_ENABLED) { false }
	var privilegeSettingsList by dataStore.stringSet(SettingsKey.PRIVILEGE_SETTINGS_LIST) { emptySet() }
	var privilegeSettingsInterfaceRenameEnabled by dataStore.boolean(
		SettingsKey.PRIVILEGE_SETTINGS_INTERFACE_RENAME_ENABLED,
	) { false }
	var privilegeSettingsInterfacePrefix by dataStore.string(SettingsKey.PRIVILEGE_SETTINGS_INTERFACE_PREFIX) { "wlan" }

	var oomKillerEnabled by dataStore.boolean(SettingsKey.OOM_KILLER_ENABLED) { false }
	var oomKillerDisabled by dataStore.boolean(SettingsKey.OOM_KILLER_DISABLED) { true }
	var oomMemoryLimitMB by dataStore.int(SettingsKey.OOM_MEMORY_LIMIT_MB) { 50 }

	var powerReportEnabled by dataStore.boolean(SettingsKey.POWER_REPORT_ENABLED) { false }

	var dashboardItemOrder by dataStore.string(SettingsKey.DASHBOARD_ITEM_ORDER) { "" }
	var dashboardDisabledItems by dataStore.stringSet(SettingsKey.DASHBOARD_DISABLED_ITEMS) { emptySet() }

	var activeRemoteServerId by dataStore.long(SettingsKey.ACTIVE_REMOTE_SERVER_ID) { 0L }

	// Tailscale SSH
	var tailscaleSSHRememberedUsernames by dataStore.map(SettingsKey.TAILSCALE_SSH_REMEMBERED_USERNAMES)
	var tailscaleSSHRememberedTerminalTypes by dataStore.map(SettingsKey.TAILSCALE_SSH_REMEMBERED_TERMINAL_TYPES)
	var tailscaleSSHQuickConnectPeers by dataStore.stringSet(SettingsKey.TAILSCALE_SSH_QUICK_CONNECT_PEERS)
	var tailscaleSSHLightTheme by dataStore.string(SettingsKey.TAILSCALE_SSH_LIGHT_THEME) { "Alabaster" }
	var tailscaleSSHDarkTheme by dataStore.string(SettingsKey.TAILSCALE_SSH_DARK_THEME) { "Afterglow" }
	var tailscaleSSHFontFamily by dataStore.string(SettingsKey.TAILSCALE_SSH_FONT_FAMILY)
	var tailscaleSSHFontSize by dataStore.int(SettingsKey.TAILSCALE_SSH_FONT_SIZE) { 14 }
	var tailscaleSSHCustomFontPath by dataStore.string(SettingsKey.TAILSCALE_SSH_CUSTOM_FONT_PATH)
	var tailscaleSSHLightConfig by dataStore.string(SettingsKey.TAILSCALE_SSH_LIGHT_CONFIG)
	var tailscaleSSHDarkConfig by dataStore.string(SettingsKey.TAILSCALE_SSH_DARK_CONFIG)
	var tailscaleSSHFontFollowTheme by dataStore.boolean(SettingsKey.TAILSCALE_SSH_FONT_FOLLOW_THEME) { true }

	var cachedUpdateInfo by dataStore.string(SettingsKey.CACHED_UPDATE_INFO) { "" }
	var cachedApkPath by dataStore.string(SettingsKey.CACHED_APK_PATH) { "" }
	var lastShownUpdateVersion by dataStore.int(SettingsKey.LAST_SHOWN_UPDATE_VERSION) { 0 }

	var accessKey by dataStore.string(SettingsKey.ACCESS_KEY) { "" }

	/** Последние результаты замера пинга/скорости серверов (JSON, см. ServerRatingManager). */
	var serverRatingResults by dataStore.string(SettingsKey.SERVER_RATING_RESULTS) { "" }

	/** Подключаться к лучшему серверу по последней проверке и переключаться на следующий при сбое. */
	var autoBestServer by dataStore.boolean(SettingsKey.AUTO_BEST_SERVER) { false }

	/** Имена профилей от лучшего к худшему (JSON-массив), см. ProfileRanking. */
	var profileRanking by dataStore.string(SettingsKey.PROFILE_RANKING) { "" }

	/** Подключаться сразу после запуска приложения. */
	var connectOnLaunch by dataStore.boolean(SettingsKey.CONNECT_ON_LAUNCH) { false }

	/** Уведомления о событиях: смена сервера, разрыв, обновления. */
	var eventNotifications by dataStore.boolean(SettingsKey.EVENT_NOTIFICATIONS) { true }

	/** Фоновое обновление списка серверов с admin.ultunnel.ru. */
	var subscriptionAutoUpdate by dataStore.boolean(SettingsKey.SUBSCRIPTION_AUTO_UPDATE) { true }
	var subscriptionUpdateHours by dataStore.int(SettingsKey.SUBSCRIPTION_UPDATE_HOURS) { 6 }

	/** Время (мс) последнего успешного обновления списка серверов. */
	var subscriptionUpdatedAt by dataStore.long(SettingsKey.SUBSCRIPTION_UPDATED_AT) { 0L }

	/** Локальная сеть (192.168/16, 10/8, 172.16/12 и т.п.) всегда напрямую, мимо VPN. */
	var bypassLan by dataStore.boolean(SettingsKey.BYPASS_LAN) { true }

	/** Через VPN идут только домены из [proxyDomains], остальное — напрямую. */
	var domainSplitEnabled by dataStore.boolean(SettingsKey.DOMAIN_SPLIT_ENABLED) { false }
	var proxyDomains by dataStore.stringSet(SettingsKey.PROXY_DOMAINS) { emptySet() }

	/** Домены, которые всегда идут напрямую, мимо VPN. */
	var directDomains by dataStore.stringSet(SettingsKey.DIRECT_DOMAINS) { emptySet() }

	/** Скачивать и устанавливать обновления приложения с apk.ultunnel.ru без вопросов. */
	var appAutoUpdate by dataStore.boolean(SettingsKey.APP_AUTO_UPDATE) { true }
	var appUpdateCheckedAt by dataStore.long(SettingsKey.APP_UPDATE_CHECKED_AT) { 0L }

	/** Версия, установку которой уже пробовали автоматически (защита от цикла). */
	var appUpdateAttemptedVersion by dataStore.string(SettingsKey.APP_UPDATE_ATTEMPTED_VERSION) { "" }

	/** VPN был включён перед установкой обновления — подключиться после замены пакета. */
	var resumeVpnAfterUpdate by dataStore.boolean(SettingsKey.RESUME_VPN_AFTER_UPDATE) { false }

	/** versionCode при прошлом запуске — чтобы сообщить об успешном обновлении. */
	var welcomeCompleted by dataStore.boolean(SettingsKey.WELCOME_COMPLETED)
	var anonymousDataConsent by dataStore.boolean(SettingsKey.ANONYMOUS_DATA_CONSENT)
	var lastRunVersionCode by dataStore.int(SettingsKey.LAST_RUN_VERSION_CODE) { 0 }

	fun serviceClass(): Class<*> = when (serviceMode) {
		ServiceMode.VPN -> VPNService::class.java
		else -> ProxyService::class.java
	}

	suspend fun rebuildServiceMode() {
		val newMode = detectServiceMode()
		if (serviceMode != newMode) {
			serviceMode = newMode
		}
	}

	suspend fun detectServiceMode(): String {
		try {
			if (needVPNService()) {
				return ServiceMode.VPN
			}
		} catch (_: Exception) {
		}
		return ServiceMode.NORMAL
	}

	private suspend fun needVPNService(): Boolean {
		val selectedProfileId = selectedProfile
		if (selectedProfileId == -1L) return false
		val profile = ProfileManager.get(selectedProfileId) ?: return false
		return Libbox.hasTunInbound(File(profile.typed.path).readText())
	}

}