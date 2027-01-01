package ru.ravel.ultunnel.constant

object SettingsKey {

	const val SELECTED_PROFILE = "selected_profile"
	const val SERVICE_MODE = "service_mode"
	const val CHECK_UPDATE_ENABLED = "check_update_enabled"
	const val UPDATE_CHECK_PROMPTED = "update_check_prompted"
	const val UPDATE_SOURCE = "update_source"
	const val UPDATE_TRACK = "update_track"
	const val GITHUB_TOKEN = "github_token"
	const val FDROID_MIRROR_URL = "fdroid_mirror_url"
	const val FDROID_CUSTOM_MIRRORS = "fdroid_custom_mirrors"
	const val SILENT_INSTALL_ENABLED = "silent_install_enabled"
	const val SILENT_INSTALL_METHOD = "silent_install_method"
	const val AUTO_UPDATE_ENABLED = "auto_update_enabled"
	const val DYNAMIC_NOTIFICATION = "dynamic_notification"
	const val DISABLE_DEPRECATED_WARNINGS = "disable_deprecated_warnings"

	const val AUTO_RECOVERY_ENABLED = "auto_recovery_enabled"

	const val AUTO_REDIRECT = "auto_redirect"
	const val PER_APP_PROXY_ENABLED = "per_app_proxy_enabled"
	const val PER_APP_PROXY_MODE = "per_app_proxy_mode"
	const val PER_APP_PROXY_LIST = "per_app_proxy_list"
	const val PER_APP_PROXY_MANAGED_MODE = "per_app_proxy_managed_mode"
	const val PER_APP_PROXY_MANAGED_LIST = "per_app_proxy_managed_list"
	const val PER_APP_PROXY_PACKAGE_QUERY_MODE = "per_app_proxy_package_query_mode"
	const val PER_APP_PROXY_UPDATE_ON_CHANGE = "per_app_proxy_update_on_change"

	const val ALLOW_BYPASS = "allow_bypass"
	const val SYSTEM_PROXY_ENABLED = "system_proxy_enabled"

	const val PRIVILEGE_SETTINGS_ENABLED = "hide_settings_enabled"
	const val PRIVILEGE_SETTINGS_LIST = "hide_settings_list"
	const val PRIVILEGE_SETTINGS_INTERFACE_RENAME_ENABLED = "hide_settings_interface_rename_enabled"
	const val PRIVILEGE_SETTINGS_INTERFACE_PREFIX = "hide_settings_interface_prefix"

	// OOM killer
	const val OOM_KILLER_ENABLED = "oom_killer_enabled"
	const val OOM_KILLER_DISABLED = "oom_killer_disabled"
	const val OOM_MEMORY_LIMIT_MB = "oom_memory_limit_mb"

	// Power report
	const val POWER_REPORT_ENABLED = "power_report_enabled"

	// dashboard
	const val DASHBOARD_ITEM_ORDER = "dashboard_item_order"
	const val DASHBOARD_DISABLED_ITEMS = "dashboard_disabled_items"

	// Remote Control
	const val ACTIVE_REMOTE_SERVER_ID = "active_remote_server_id"

	// Tailscale SSH
	const val TAILSCALE_SSH_REMEMBERED_USERNAMES = "tailscale_ssh_remembered_usernames"
	const val TAILSCALE_SSH_REMEMBERED_TERMINAL_TYPES = "tailscale_ssh_remembered_terminal_types"
	const val TAILSCALE_SSH_QUICK_CONNECT_PEERS = "tailscale_ssh_quick_connect_peers"
	const val TAILSCALE_SSH_LIGHT_THEME = "tailscale_ssh_light_theme"
	const val TAILSCALE_SSH_DARK_THEME = "tailscale_ssh_dark_theme"
	const val TAILSCALE_SSH_FONT_FAMILY = "tailscale_ssh_font_family"
	const val TAILSCALE_SSH_FONT_SIZE = "tailscale_ssh_font_size"
	const val TAILSCALE_SSH_CUSTOM_FONT_PATH = "tailscale_ssh_custom_font_path"
	const val TAILSCALE_SSH_LIGHT_CONFIG = "tailscale_ssh_light_config"
	const val TAILSCALE_SSH_DARK_CONFIG = "tailscale_ssh_dark_config"
	const val TAILSCALE_SSH_FONT_FOLLOW_THEME = "tailscale_ssh_font_follow_theme"

	// cache

	const val STARTED_BY_USER = "started_by_user"


	const val ACCESS_KEY = "access_key"

	const val CACHED_UPDATE_INFO = "cached_update_info"
	const val CACHED_APK_PATH = "cached_apk_path"
	const val LAST_SHOWN_UPDATE_VERSION = "last_shown_update_version"

	const val SERVER_RATING_RESULTS = "server_rating_results"

	// Перенесено из десктопной версии
	const val AUTO_BEST_SERVER = "auto_best_server"
	const val PROFILE_RANKING = "profile_ranking"
	const val CONNECT_ON_LAUNCH = "connect_on_launch"
	const val EVENT_NOTIFICATIONS = "event_notifications"
	const val SUBSCRIPTION_AUTO_UPDATE = "subscription_auto_update"
	const val SUBSCRIPTION_UPDATE_HOURS = "subscription_update_hours"
	const val SUBSCRIPTION_UPDATED_AT = "subscription_updated_at"
	const val BYPASS_LAN = "bypass_lan"
	const val DOMAIN_SPLIT_ENABLED = "domain_split_enabled"
	const val PROXY_DOMAINS = "proxy_domains"
	const val DIRECT_DOMAINS = "direct_domains"
	const val APP_AUTO_UPDATE = "app_auto_update"
	const val APP_UPDATE_CHECKED_AT = "app_update_checked_at"
	const val APP_UPDATE_ATTEMPTED_VERSION = "app_update_attempted_version"
	const val RESUME_VPN_AFTER_UPDATE = "resume_vpn_after_update"
	const val WELCOME_COMPLETED = "welcome_completed"
	const val ANONYMOUS_DATA_CONSENT = "anonymous_data_consent"
	const val LAST_RUN_VERSION_CODE = "last_run_version_code"
}