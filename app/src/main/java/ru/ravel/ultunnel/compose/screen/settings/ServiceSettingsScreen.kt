package ru.ravel.ultunnel.compose.screen.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.BatteryChargingFull
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.compose.base.GlobalEventBus
import ru.ravel.ultunnel.bg.ServiceConnection
import ru.ravel.ultunnel.compose.base.UiEvent
import ru.ravel.ultunnel.compose.base.rememberApplyServiceChangeNotifier
import ru.ravel.ultunnel.compose.topbar.LocalScaffoldPadding
import ru.ravel.ultunnel.compose.topbar.OverrideTopBar
import ru.ravel.ultunnel.constant.Status
import ru.ravel.ultunnel.database.Settings
import ru.ravel.ultunnel.ktx.launchCustomTab
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServiceSettingsScreen(
    navController: NavController,
    serviceConnection: ServiceConnection? = null,
    serviceStatus: Status = Status.Stopped,
) {
    OverrideTopBar {
        TopAppBar(
            title = { Text(stringResource(R.string.service)) },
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

    var autoRecovery by remember { mutableStateOf(Settings.autoRecoveryEnabled) }
    var autoBestServer by remember { mutableStateOf(Settings.autoBestServer) }
    var connectOnLaunch by remember { mutableStateOf(Settings.connectOnLaunch) }
    var eventNotifications by remember { mutableStateOf(Settings.eventNotifications) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isBatteryOptimizationIgnored by remember { mutableStateOf(false) }
    var allowBypass by remember { mutableStateOf(Settings.allowBypass) }
    val notifyApplyChange = rememberApplyServiceChangeNotifier(serviceStatus)
    val requestBatteryOptimizationLauncher =
        rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult(),
        ) { _ ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val pm = context.getSystemService(PowerManager::class.java)
                isBatteryOptimizationIgnored =
                    pm?.isIgnoringBatteryOptimizations(context.packageName) == true
            }
        }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val pm = context.getSystemService(PowerManager::class.java)
            isBatteryOptimizationIgnored =
                pm?.isIgnoringBatteryOptimizations(context.packageName) == true
        } else {
            isBatteryOptimizationIgnored = true
        }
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
                bottom = scaffoldPadding.calculateBottomPadding() + 8.dp,
            ),
    ) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.auto_recovery_title)) },
            supportingContent = { Text(stringResource(R.string.auto_recovery_description)) },
            trailingContent = {
                Switch(checked = autoRecovery, onCheckedChange = { checked ->
                    autoRecovery = checked
                    scope.launch(Dispatchers.IO) {
                        Settings.autoRecoveryEnabled = checked
                        Settings.dataStore.flush()
                        withContext(Dispatchers.Main) {
                            notifyApplyChange(UiEvent.ApplyServiceChange.Mode.Reload)
                        }
                    }
                })
            },
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.auto_best_server_title)) },
            supportingContent = { Text(stringResource(R.string.auto_best_server_description)) },
            trailingContent = {
                Switch(checked = autoBestServer, onCheckedChange = { checked ->
                    autoBestServer = checked
                    scope.launch(Dispatchers.IO) { Settings.autoBestServer = checked }
                })
            },
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.connect_on_launch_title)) },
            supportingContent = { Text(stringResource(R.string.connect_on_launch_description)) },
            trailingContent = {
                Switch(checked = connectOnLaunch, onCheckedChange = { checked ->
                    connectOnLaunch = checked
                    scope.launch(Dispatchers.IO) { Settings.connectOnLaunch = checked }
                })
            },
        )
        ListItem(
            headlineContent = { Text(stringResource(R.string.event_notifications_title)) },
            supportingContent = { Text(stringResource(R.string.event_notifications_description)) },
            trailingContent = {
                Switch(checked = eventNotifications, onCheckedChange = { checked ->
                    eventNotifications = checked
                    scope.launch(Dispatchers.IO) { Settings.eventNotifications = checked }
                })
            },
        )
        if (!isBatteryOptimizationIgnored && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Card(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                colors =
                CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.5f),
                ),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.BatteryChargingFull,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.padding(end = 12.dp),
                        )
                        Text(
                            stringResource(R.string.background_permission),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    }

                    Text(
                        stringResource(R.string.background_permission_description),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.padding(top = 8.dp, bottom = 16.dp),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        OutlinedButton(
                            onClick = {
                                context.launchCustomTab("https://dontkillmyapp.com/")
                            },
                            modifier = Modifier.padding(end = 8.dp),
                        ) {
                            Text(stringResource(R.string.read_more))
                        }

                        Button(
                            onClick = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                                    val intent =
                                        Intent(
                                            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                            Uri.parse("package:${context.packageName}"),
                                        )
                                    requestBatteryOptimizationLauncher.launch(intent)
                                }
                            },
                        ) {
                            Text(stringResource(R.string.request_background_permission))
                        }
                    }
                }
            }
        }

        // VPN Section
        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "VPN",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
        )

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
            val descriptionText = stringResource(R.string.allow_bypass_description)
            val linkText = stringResource(R.string.android_documentation)
            val linkColor = MaterialTheme.colorScheme.primary
            val textColor = MaterialTheme.colorScheme.onSurfaceVariant
            val textStyle = MaterialTheme.typography.bodyMedium

            ListItem(
                headlineContent = {
                    Text(
                        stringResource(R.string.allow_bypass),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                },
                supportingContent = {
                    val annotatedString = buildAnnotatedString {
                        withStyle(SpanStyle(color = textColor)) {
                            append(descriptionText)
                        }
                        append("\n\n")
                        pushStringAnnotation(tag = "URL", annotation = ALLOW_BYPASS_DOC_URL)
                        withStyle(
                            SpanStyle(
                                color = linkColor,
                                textDecoration = TextDecoration.Underline,
                            ),
                        ) {
                            append(linkText)
                        }
                        pop()
                    }
                    ClickableText(
                        text = annotatedString,
                        style = textStyle,
                        modifier = Modifier.padding(top = 4.dp),
                        onClick = { offset ->
                            annotatedString.getStringAnnotations(
                                tag = "URL",
                                start = offset,
                                end = offset,
                            ).firstOrNull()?.let {
                                context.launchCustomTab(it.item)
                            }
                },
                    )
                },
                trailingContent = {
                    Switch(
                        checked = allowBypass,
                        onCheckedChange = { checked ->
                            allowBypass = checked
                        scope.launch(Dispatchers.IO) {
                                Settings.allowBypass = checked
                                withContext(Dispatchers.Main) {
                                    notifyApplyChange(UiEvent.ApplyServiceChange.Mode.Reload)
                        }
                            }
                        },
                    )
                },
                modifier = Modifier.clip(RoundedCornerShape(12.dp)),
                colors =
                ListItemDefaults.colors(
                    containerColor = Color.Transparent,
                ),
            )
        }

        Spacer(modifier = Modifier.height(16.dp))
    }
}

private const val ALLOW_BYPASS_DOC_URL =
    "https://developer.android.com/reference/android/net/VpnService.Builder#allowBypass()"
