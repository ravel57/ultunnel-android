package ru.ravel.ultunnel.compose.screen.settings

import android.app.LocaleConfig
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.text.format.DateUtils
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Language
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import io.nekohasekai.libbox.Libbox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import ru.ravel.ultunnel.Application
import ru.ravel.ultunnel.BuildConfig
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.bg.SubscriptionRefreshWorker
import ru.ravel.ultunnel.compose.base.UiEvent
import ru.ravel.ultunnel.compose.base.rememberApplyServiceChangeNotifier
import ru.ravel.ultunnel.compose.theme.Appearance
import ru.ravel.ultunnel.compose.topbar.LocalScaffoldPadding
import ru.ravel.ultunnel.compose.topbar.OverrideTopBar
import ru.ravel.ultunnel.constant.Status
import ru.ravel.ultunnel.database.Settings
import ru.ravel.ultunnel.update.UltunnelUpdater
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppSettingsScreen(
    navController: NavController,
    serviceStatus: Status = Status.Stopped,
) {
    OverrideTopBar {
        TopAppBar(
            title = { Text(stringResource(R.string.title_app_settings)) },
            navigationIcon = {
                IconButton(onClick = { navController.navigateUp() }) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.content_description_back),
                    )
                }
            },
        )
    }

    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val notifyApplyChange = rememberApplyServiceChangeNotifier(serviceStatus)
    val appUpdate by UltunnelUpdater.state.collectAsState()

    var connectOnLaunch by remember { mutableStateOf(Settings.connectOnLaunch) }
    var autoRecovery by remember { mutableStateOf(Settings.autoRecoveryEnabled) }
    var autoBestServer by remember { mutableStateOf(Settings.autoBestServer) }
    var anonymousDataConsent by remember { mutableStateOf(Settings.anonymousDataConsent) }
    var eventNotifications by remember { mutableStateOf(Settings.eventNotifications) }

    var subscriptionAutoUpdate by remember { mutableStateOf(Settings.subscriptionAutoUpdate) }
    var subscriptionHours by remember { mutableStateOf(Settings.subscriptionUpdateHours) }
    var subscriptionUpdatedAt by remember { mutableStateOf(Settings.subscriptionUpdatedAt) }
    var showIntervalMenu by remember { mutableStateOf(false) }

    var appAutoUpdate by remember { mutableStateOf(Settings.appAutoUpdate) }

    var notificationEnabled by remember { mutableStateOf(true) }
    var dynamicNotification by remember { mutableStateOf(Settings.dynamicNotification) }
    var showDisableNotificationDialog by remember { mutableStateOf(false) }

    var appearance by remember { mutableStateOf(Appearance.load(context)) }
    var showAppearanceMenu by remember { mutableStateOf(false) }

    var showLanguageDialog by remember { mutableStateOf(false) }
    val availableLocales = remember { getSupportedLocales(context) }
    var currentLocaleTag by remember {
        val appLocales = AppCompatDelegate.getApplicationLocales()
        mutableStateOf(if (appLocales.isEmpty) "" else appLocales.toLanguageTags())
    }
    val coreVersion = remember { runCatching { Libbox.version() }.getOrDefault("—") }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        subscriptionUpdatedAt = Settings.subscriptionUpdatedAt
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Application.notification.createNotificationChannel(
                NotificationChannel(
                    "service",
                    "Service Notifications",
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
            val channel = Application.notification.getNotificationChannel("service")
            notificationEnabled = channel?.importance != NotificationManager.IMPORTANCE_NONE
        }
    }

    if (showDisableNotificationDialog) {
        AlertDialog(
            onDismissRequest = { showDisableNotificationDialog = false },
            title = { Text(stringResource(R.string.enable_notification)) },
            text = {
                Text(
                    stringResource(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            R.string.disable_notification_description
                        } else {
                            R.string.disable_notification_description_legacy
                        },
                    ),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showDisableNotificationDialog = false
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        context.startActivity(
                            Intent(AndroidSettings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                                putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName)
                                putExtra(AndroidSettings.EXTRA_CHANNEL_ID, "service")
                            },
                        )
                    } else {
                        context.startActivity(
                            Intent(
                                AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}"),
                            ),
                        )
                    }
                }) {
                    Text(stringResource(R.string.ok))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisableNotificationDialog = false }) {
                    Text(stringResource(android.R.string.cancel))
                }
            },
        )
    }

    if (showLanguageDialog) {
        LanguageDialog(
            currentTag = currentLocaleTag,
            availableLocales = availableLocales,
            onLocaleSelected = { tag ->
                currentLocaleTag = tag
                val localeList = if (tag.isEmpty()) {
                    LocaleListCompat.getEmptyLocaleList()
                } else {
                    LocaleListCompat.forLanguageTags(tag)
                }
                AppCompatDelegate.setApplicationLocales(localeList)
                showLanguageDialog = false
            },
            onDismiss = { showLanguageDialog = false },
        )
    }

    val scaffoldPadding = LocalScaffoldPadding.current

    Column(
        modifier =
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .verticalScroll(rememberScrollState())
            .padding(
                top = scaffoldPadding.calculateTopPadding() + 8.dp,
                bottom = scaffoldPadding.calculateBottomPadding() + 16.dp,
            ),
    ) {
        SectionHeader(stringResource(R.string.appearance_title))
        SettingsCard {
            Box {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.appearance_theme)) },
                    supportingContent = { Text(stringResource(appearance.title)) },
                    leadingContent = {
                        Icon(Icons.Outlined.DarkMode, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    },
                    modifier = Modifier.clickable { showAppearanceMenu = true },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
                DropdownMenu(
                    expanded = showAppearanceMenu,
                    onDismissRequest = { showAppearanceMenu = false },
                ) {
                    Appearance.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(stringResource(option.title)) },
                            onClick = {
                                showAppearanceMenu = false
                                if (option != appearance) {
                                    appearance = option
                                    option.save(context)
                                }
                            },
                        )
                    }
                }
            }
        }

        SectionHeader(stringResource(R.string.app_section_privacy))
        SettingsCard {
            ListItem(
                headlineContent = { Text(stringResource(R.string.anonymous_data_consent_title)) },
                supportingContent = { Text(stringResource(R.string.anonymous_data_consent_description)) },
                leadingContent = {
                    Icon(Icons.Outlined.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                },
                trailingContent = {
                    Switch(
                        checked = anonymousDataConsent,
                        onCheckedChange = { checked ->
                            anonymousDataConsent = checked
                            Settings.anonymousDataConsent = checked
                        },
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }

        // Launch Section
        SectionHeader(stringResource(R.string.app_section_launch))
        SettingsCard {
            ListItem(
                headlineContent = { Text(stringResource(R.string.connect_on_launch_title)) },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Outlined.PowerSettingsNew,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                trailingContent = {
                    Switch(
                        checked = connectOnLaunch,
                        onCheckedChange = { checked ->
                            connectOnLaunch = checked
                            scope.launch(Dispatchers.IO) { Settings.connectOnLaunch = checked }
                        },
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
        SettingCaption(stringResource(R.string.connect_on_launch_description))

        // Connection Section
        SectionHeader(stringResource(R.string.app_section_connection))
        SettingsCard {
            ListItem(
                headlineContent = { Text(stringResource(R.string.auto_recovery_title)) },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Outlined.Autorenew,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                trailingContent = {
                    Switch(
                        checked = autoRecovery,
                        onCheckedChange = { checked ->
                            autoRecovery = checked
                            scope.launch(Dispatchers.IO) {
                                Settings.autoRecoveryEnabled = checked
                                Settings.dataStore.flush()
                                withContext(Dispatchers.Main) {
                                    notifyApplyChange(UiEvent.ApplyServiceChange.Mode.Reload)
                                }
                            }
                        },
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
        SettingCaption(stringResource(R.string.auto_recovery_description))

        SettingsCard {
            ListItem(
                headlineContent = { Text(stringResource(R.string.auto_best_server_title)) },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Outlined.StarOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                trailingContent = {
                    Switch(
                        checked = autoBestServer,
                        onCheckedChange = { checked ->
                            autoBestServer = checked
                            scope.launch(Dispatchers.IO) { Settings.autoBestServer = checked }
                        },
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
        SettingCaption(stringResource(R.string.auto_best_server_description))

        SettingsCard {
            ListItem(
                headlineContent = { Text(stringResource(R.string.event_notifications_title)) },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Outlined.Notifications,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                trailingContent = {
                    Switch(
                        checked = eventNotifications,
                        onCheckedChange = { checked ->
                            eventNotifications = checked
                            scope.launch(Dispatchers.IO) { Settings.eventNotifications = checked }
                        },
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
        SettingCaption(stringResource(R.string.event_notifications_description))

        // Subscription Section
        SectionHeader(stringResource(R.string.app_section_subscription))
        SettingsCard {
            ListItem(
                headlineContent = { Text(stringResource(R.string.subscription_auto_update_title)) },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Outlined.Sync,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                trailingContent = {
                    Switch(
                        checked = subscriptionAutoUpdate,
                        onCheckedChange = { checked ->
                            subscriptionAutoUpdate = checked
                            scope.launch(Dispatchers.IO) {
                                Settings.subscriptionAutoUpdate = checked
                                SubscriptionRefreshWorker.schedule(context)
                            }
                        },
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )

            if (subscriptionAutoUpdate) {
                Box {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.subscription_interval_title)) },
                        leadingContent = {
                            Icon(
                                imageVector = Icons.Outlined.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        },
                        trailingContent = {
                            Text(stringResource(R.string.subscription_interval_hours, subscriptionHours))
                        },
                        modifier = Modifier.clickable { showIntervalMenu = true },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                    DropdownMenu(
                        expanded = showIntervalMenu,
                        onDismissRequest = { showIntervalMenu = false },
                    ) {
                        SubscriptionRefreshWorker.INTERVAL_HOURS.forEach { hours ->
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.subscription_interval_hours, hours)) },
                                onClick = {
                                    showIntervalMenu = false
                                    subscriptionHours = hours
                                    scope.launch(Dispatchers.IO) {
                                        Settings.subscriptionUpdateHours = hours
                                        SubscriptionRefreshWorker.schedule(context)
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
        SettingCaption(
            if (subscriptionUpdatedAt > 0) {
                stringResource(
                    R.string.subscription_updated_at,
                    DateUtils.getRelativeTimeSpanString(subscriptionUpdatedAt).toString(),
                )
            } else {
                stringResource(R.string.subscription_auto_update_description)
            },
        )

        Spacer(modifier = Modifier.height(8.dp))

        // Service Notifications Section
        SectionHeader(stringResource(R.string.notification_settings))
        SettingsCard {
            ListItem(
                headlineContent = {
                    Text(
                        stringResource(R.string.enable_notification),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Outlined.Notifications,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                trailingContent = {
                    Switch(
                        checked = notificationEnabled,
                        onCheckedChange = null,
                    )
                },
                modifier =
                Modifier
                    .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
                    .clickable { showDisableNotificationDialog = true },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
            ListItem(
                headlineContent = {
                    Text(
                        stringResource(R.string.dynamic_notification),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Outlined.Speed,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                trailingContent = {
                    Switch(
                        checked = dynamicNotification,
                        onCheckedChange = { checked ->
                            dynamicNotification = checked
                            scope.launch(Dispatchers.IO) {
                                Settings.dynamicNotification = checked
                            }
                        },
                    )
                },
                modifier = Modifier.clip(RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp)),
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        // About & Updates Section
        SectionHeader(stringResource(R.string.app_section_about))
        SettingsCard {
            ListItem(
                headlineContent = {
                    Text(
                        stringResource(R.string.app_version_title),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                },
                supportingContent = {
                    Text(
                        BuildConfig.VERSION_NAME,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Outlined.Info,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                trailingContent = {
                    if (appUpdate.available != null) {
                        Badge(containerColor = MaterialTheme.colorScheme.primary) { Text("New") }
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )

            ListItem(
                headlineContent = {
                    Text(
                        stringResource(R.string.core_version_title),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                },
                supportingContent = {
                    Text(
                        coreVersion,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Outlined.Memory,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )

            ListItem(
                headlineContent = {
                    Text(
                        stringResource(R.string.language),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                },
                supportingContent = {
                    val displayName = if (currentLocaleTag.isEmpty()) {
                        stringResource(R.string.system_default)
                    } else {
                        val locale = Locale.forLanguageTag(currentLocaleTag)
                        locale.getDisplayName(locale).replaceFirstChar { it.uppercase(locale) }
                    }
                    Text(displayName, style = MaterialTheme.typography.bodyMedium)
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Outlined.Language,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                modifier = Modifier.clickable { showLanguageDialog = true },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )

            if (UltunnelUpdater.supported) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.app_update_auto_title)) },
                    leadingContent = {
                        Icon(
                            imageVector = Icons.Outlined.Autorenew,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = appAutoUpdate,
                            onCheckedChange = { checked ->
                                appAutoUpdate = checked
                                scope.launch(Dispatchers.IO) { Settings.appAutoUpdate = checked }
                            },
                        )
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }

            ListItem(
                headlineContent = { Text(stringResource(R.string.app_update_title)) },
                supportingContent = {
                    Text(
                        appUpdate.available?.let { stringResource(R.string.app_update_available_text, it.version) }
                            ?: stringResource(R.string.app_update_current_version, UltunnelUpdater.currentVersion),
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = Icons.Outlined.SystemUpdate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                },
                trailingContent = {
                    if (appUpdate.available != null) {
                        Badge(containerColor = MaterialTheme.colorScheme.primary)
                    }
                },
                modifier =
                Modifier
                    .clip(RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp))
                    .clickable { navController.navigate("settings/app_update") },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
        }
        if (UltunnelUpdater.supported) {
            SettingCaption(stringResource(R.string.app_update_auto_description))
        }
    }
}

@Composable
private fun SettingCaption(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 32.dp, vertical = 6.dp),
    )
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
    )
}

@Composable
private fun SettingsCard(content: @Composable () -> Unit) {
    Card(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        colors =
        CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
        ),
    ) {
        Column {
            content()
        }
    }
}

@Composable
private fun LanguageDialog(
    currentTag: String,
    availableLocales: List<Locale>,
    onLocaleSelected: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.language)) },
        text = {
            Column {
                Row(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onLocaleSelected("") }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = currentTag.isEmpty(),
                        onClick = { onLocaleSelected("") },
                    )
                    Text(
                        text = stringResource(R.string.system_default),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                availableLocales.forEach { locale ->
                    val tag = locale.toLanguageTag()
                    Row(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onLocaleSelected(tag) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = currentTag == tag,
                            onClick = { onLocaleSelected(tag) },
                        )
                        Text(
                            text = locale.getDisplayName(locale).replaceFirstChar { it.uppercase(locale) },
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(android.R.string.cancel))
            }
        },
    )
}

private fun getSupportedLocales(context: Context): List<Locale> {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val localeConfig = LocaleConfig(context)
        val localeList = localeConfig.supportedLocales ?: return emptyList()
        return (0 until localeList.size()).map { localeList.get(it) }
    }
    return parseLocalesConfig(context)
}

private fun parseLocalesConfig(context: Context): List<Locale> {
    val locales = mutableListOf<Locale>()
    try {
        val resId = context.resources.getIdentifier(
            "_generated_res_locale_config",
            "xml",
            context.packageName,
        )
        if (resId == 0) return emptyList()
        val parser = context.resources.getXml(resId)
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (parser.eventType == XmlPullParser.START_TAG && parser.name == "locale") {
                val name = parser.getAttributeValue(
                    "http://schemas.android.com/apk/res/android",
                    "name",
                )
                if (name != null) {
                    locales.add(Locale.forLanguageTag(name))
                }
            }
        }
    } catch (_: Exception) {
    }
    return locales
}
