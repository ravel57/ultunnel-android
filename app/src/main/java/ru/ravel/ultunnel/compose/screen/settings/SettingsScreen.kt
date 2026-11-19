package ru.ravel.ultunnel.compose.screen.settings

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.outlined.AltRoute
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
import kotlinx.coroutines.Dispatchers
import ru.ravel.ultunnel.bg.SubscriptionRefreshWorker
import ru.ravel.ultunnel.update.UltunnelUpdater
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.AdminPanelSettings
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SettingsRemote
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.compose.theme.LocalStatusColors
import ru.ravel.ultunnel.compose.topbar.LocalScaffoldPadding
import ru.ravel.ultunnel.compose.topbar.OverrideTopBar
import ru.ravel.ultunnel.database.Settings
import ru.ravel.ultunnel.update.UpdateState
import ru.ravel.ultunnel.utils.HookModuleUpdateNotifier
import ru.ravel.ultunnel.utils.HookStatusClient
import androidx.navigation.NavGraph.Companion.findStartDestination
import kotlinx.coroutines.launch
import ru.ravel.ultunnel.compose.navigation.Screen
import ru.ravel.ultunnel.utils.ProfileConfigsUpdater


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(navController: NavController) {
	OverrideTopBar {
		TopAppBar(
			title = { Text(stringResource(R.string.title_settings)) },
		)
	}

	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	val hasUpdate by UpdateState.hasUpdate
	val hookStatus by HookStatusClient.status.collectAsState()
	val hasPendingPrivilegeDowngrade = HookModuleUpdateNotifier.isDowngrade(hookStatus)
	val hasPendingPrivilegeUpdate = HookModuleUpdateNotifier.isUpgrade(hookStatus)
	// Ключ доступа (как в старом коде: хранится в Settings.accessKey)
	var accessKey by remember { mutableStateOf(Settings.accessKey) }
	var subscriptionAutoUpdate by remember { mutableStateOf(Settings.subscriptionAutoUpdate) }
	var subscriptionHours by remember { mutableStateOf(Settings.subscriptionUpdateHours) }
	var subscriptionUpdatedAt by remember { mutableStateOf(Settings.subscriptionUpdatedAt) }
	var showIntervalMenu by remember { mutableStateOf(false) }
	val appUpdate by UltunnelUpdater.state.collectAsState()

	LaunchedEffect(Unit) {
		HookStatusClient.refresh()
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
		// General Settings Group
		Card(
			modifier =
				Modifier
					.fillMaxWidth()
					.padding(horizontal = 16.dp, vertical = 8.dp),
			colors =
				CardDefaults.cardColors(
					containerColor = MaterialTheme.colorScheme.surfaceContainer,
				),
		) {
			Column {
				// Access key
				Text(text = "Ключ доступа", style = MaterialTheme.typography.bodyLarge)
				Spacer(Modifier.height(8.dp))

				OutlinedTextField(
					value = accessKey,
					onValueChange = {
						accessKey = it
						Settings.accessKey = it.trim()
					},
					singleLine = true,
					label = { Text("Введите ключ") },
					modifier = Modifier.fillMaxWidth(),
				)

				Spacer(Modifier.height(12.dp))

				Button(
				onClick = {
					scope.launch {
						if (Settings.accessKey.isBlank()) return@launch
						ProfileConfigsUpdater.refreshProfiles(context)
						subscriptionUpdatedAt = Settings.subscriptionUpdatedAt
						navController.navigate(Screen.Dashboard.route) {
							popUpTo(navController.graph.findStartDestination().id) { saveState = true }
							launchSingleTop = true
							restoreState = true
						}
					}
				},
				modifier = Modifier.fillMaxWidth(),
				) {
					Text("Обновить конфиги")
				}

				ListItem(
					headlineContent = { Text(stringResource(R.string.subscription_auto_update_title)) },
					supportingContent = {
						Text(
							if (subscriptionUpdatedAt > 0) {
								stringResource(
									R.string.subscription_updated_at,
									DateUtils.getRelativeTimeSpanString(subscriptionUpdatedAt).toString(),
								)
							} else {
								stringResource(R.string.subscription_auto_update_description)
							},
						)
					},
					trailingContent = {
						Switch(checked = subscriptionAutoUpdate, onCheckedChange = { checked ->
							subscriptionAutoUpdate = checked
							scope.launch(Dispatchers.IO) {
								Settings.subscriptionAutoUpdate = checked
								SubscriptionRefreshWorker.schedule(context)
							}
						})
					},
					colors = ListItemDefaults.colors(containerColor = Color.Transparent),
				)
				if (subscriptionAutoUpdate) {
					Box {
						ListItem(
							headlineContent = { Text(stringResource(R.string.subscription_interval_title)) },
							trailingContent = { Text(stringResource(R.string.subscription_interval_hours, subscriptionHours)) },
							modifier = Modifier.clickable { showIntervalMenu = true },
							colors = ListItemDefaults.colors(containerColor = Color.Transparent),
						)
						DropdownMenu(expanded = showIntervalMenu, onDismissRequest = { showIntervalMenu = false }) {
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

				ListItem(
					headlineContent = {
						Text(
							stringResource(R.string.title_app_settings),
							style = MaterialTheme.typography.bodyLarge,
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
						if (hasUpdate) {
							Badge(containerColor = MaterialTheme.colorScheme.primary)
						}
					},
					modifier =
						Modifier
							.clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
							.clickable { navController.navigate("settings/app") },
					colors =
						ListItemDefaults.colors(
							containerColor = Color.Transparent,
						),
				)

				ListItem(
					headlineContent = {
						Text(
							stringResource(R.string.app_update_title),
							style = MaterialTheme.typography.bodyLarge,
						)
					},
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
					modifier = Modifier.clickable { navController.navigate("settings/app_update") },
					colors = ListItemDefaults.colors(containerColor = Color.Transparent),
				)

				ListItem(
					headlineContent = {
						Text(
							stringResource(R.string.core),
							style = MaterialTheme.typography.bodyLarge,
						)
					},
					leadingContent = {
						Icon(
							imageVector = Icons.Outlined.Settings,
							contentDescription = null,
							tint = MaterialTheme.colorScheme.primary,
						)
					},
					modifier =
						Modifier
							.clickable { navController.navigate("settings/core") },
					colors =
						ListItemDefaults.colors(
							containerColor = Color.Transparent,
						),
				)

				ListItem(
					headlineContent = {
						Text(
							stringResource(R.string.service),
							style = MaterialTheme.typography.bodyLarge,
						)
					},
					leadingContent = {
						Icon(
							imageVector = Icons.Outlined.Tune,
							contentDescription = null,
							tint = MaterialTheme.colorScheme.primary,
						)
					},
					modifier = Modifier.clickable { navController.navigate("settings/service") },
					colors =
						ListItemDefaults.colors(
							containerColor = Color.Transparent,
						),
				)

				ListItem(
					headlineContent = {
						Text(
							stringResource(R.string.profile_override),
							style = MaterialTheme.typography.bodyLarge,
						)
					},
					leadingContent = {
						Icon(
							imageVector = Icons.Outlined.FilterAlt,
							contentDescription = null,
							tint = MaterialTheme.colorScheme.primary,
						)
					},
					modifier =
						Modifier
							.clickable { navController.navigate("settings/profile_override") },
					colors =
						ListItemDefaults.colors(
							containerColor = Color.Transparent,
						),
				)

				ListItem(
					headlineContent = {
						Text(
							stringResource(R.string.routing_title),
							style = MaterialTheme.typography.bodyLarge,
						)
					},
					supportingContent = { Text(stringResource(R.string.routing_summary)) },
					leadingContent = {
						Icon(
							imageVector = Icons.Outlined.AltRoute,
							contentDescription = null,
							tint = MaterialTheme.colorScheme.primary,
						)
					},
					modifier = Modifier.clickable { navController.navigate("settings/routing") },
					colors = ListItemDefaults.colors(containerColor = Color.Transparent),
				)

				ListItem(
					headlineContent = {
						Text(
							stringResource(R.string.remote_control),
							style = MaterialTheme.typography.bodyLarge,
						)
					},
					leadingContent = {
						Icon(
							imageVector = Icons.Outlined.SettingsRemote,
							contentDescription = null,
							tint = MaterialTheme.colorScheme.primary,
						)
					},
					modifier =
					Modifier
						.clickable { navController.navigate("settings/remote_control") },
					colors =
					ListItemDefaults.colors(
						containerColor = Color.Transparent,
					),
				)

				ListItem(
					headlineContent = {
						Text(
							stringResource(R.string.privilege_settings),
							style = MaterialTheme.typography.bodyLarge,
						)
					},
					leadingContent = {
						Icon(
							imageVector = Icons.Outlined.AdminPanelSettings,
							contentDescription = null,
							tint = MaterialTheme.colorScheme.primary,
						)
					},
					trailingContent = {
						if (hasPendingPrivilegeDowngrade) {
							Badge(containerColor = MaterialTheme.colorScheme.error)
						} else if (hasPendingPrivilegeUpdate) {
							Badge(containerColor = LocalStatusColors.current.medium)
						}
					},
					modifier =
						Modifier
							.clip(RoundedCornerShape(bottomStart = 12.dp, bottomEnd = 12.dp))
							.clickable { navController.navigate("settings/privilege") },
					colors =
						ListItemDefaults.colors(
							containerColor = Color.Transparent,
						),
				)
			}
		}

		Spacer(modifier = Modifier.height(16.dp))
	}
}
