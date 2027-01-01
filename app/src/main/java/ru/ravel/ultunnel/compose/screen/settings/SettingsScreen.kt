package ru.ravel.ultunnel.compose.screen.settings

import androidx.compose.material.icons.outlined.AltRoute
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.SystemUpdate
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
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.FilterAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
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
import ru.ravel.ultunnel.compose.topbar.LocalScaffoldPadding
import ru.ravel.ultunnel.compose.topbar.OverrideTopBar
import ru.ravel.ultunnel.database.Settings
import androidx.navigation.NavGraph.Companion.findStartDestination
import kotlinx.coroutines.launch
import ru.ravel.ultunnel.compose.navigation.Screen
import ru.ravel.ultunnel.utils.DeviceLicense
import ru.ravel.ultunnel.utils.ProfileConfigsUpdater


@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(navController: NavController, showStartFab: Boolean = false) {
	OverrideTopBar {
		TopAppBar(
			title = { Text(stringResource(R.string.title_settings)) },
		)
	}

	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	// Ключ доступа (как в старом коде: хранится в Settings.accessKey)
	var accessKey by remember { mutableStateOf(Settings.accessKey) }
	var refreshingProfiles by remember { mutableStateOf(false) }
	val appUpdate by UltunnelUpdater.state.collectAsState()
	var licenseOpen by remember { mutableStateOf(false) }
	var license by remember { mutableStateOf<DeviceLicense.Status?>(null) }
	var licenseError by remember { mutableStateOf<String?>(null) }
	var licenseBusy by remember { mutableStateOf(false) }
	var revokeDevice by remember { mutableStateOf<DeviceLicense.Device?>(null) }

	fun loadLicense(revoke: String? = null) {
		val key = accessKey.trim()
		if (key.isEmpty() || licenseBusy) return
		licenseBusy = true
		licenseError = null
		scope.launch {
			runCatching { DeviceLicense.status(context, key, revoke) }
				.onSuccess { license = it }
				.onFailure { licenseError = it.message }
			licenseBusy = false
		}
	}

	if (licenseOpen) {
		AlertDialog(
			onDismissRequest = { licenseOpen = false },
			title = { Text(stringResource(R.string.license_title)) },
			text = {
				Column(Modifier.verticalScroll(rememberScrollState())) {
					val status = license
					if (status != null) {
						Text(stringResource(R.string.license_count, status.used, status.limit))
						status.devices.forEach { device ->
							ListItem(
								headlineContent = { Text(device.platform) },
								supportingContent = { Text(if (device.current) stringResource(R.string.license_current) else device.activatedAt.take(10)) },
								trailingContent = {
									TextButton(enabled = !licenseBusy && status.devices.any { it.current }, onClick = { revokeDevice = device }) {
										Text(stringResource(if (device.revocationPending) R.string.license_pending else R.string.license_revoke))
									}
								},
							)
						}
					}
					if (licenseBusy) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
					if (accessKey.isBlank()) Text(stringResource(R.string.profiles_updater_enter_key))
					licenseError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
				}
			},
			confirmButton = { TextButton(onClick = { licenseOpen = false }) { Text(stringResource(android.R.string.ok)) } },
		)
	}
	revokeDevice?.let { device ->
		AlertDialog(
			onDismissRequest = { revokeDevice = null },
			title = { Text(stringResource(R.string.license_revoke_confirm)) },
			confirmButton = { TextButton(onClick = { revokeDevice = null; loadLicense(device.id) }) { Text(stringResource(R.string.license_revoke)) } },
			dismissButton = { TextButton(onClick = { revokeDevice = null }) { Text(stringResource(android.R.string.cancel)) } },
		)
	}

	val scaffoldPadding = LocalScaffoldPadding.current
	val bottomPadding = if (showStartFab) 140.dp else 8.dp

	Column(
		modifier =
			Modifier
				.fillMaxSize()
				.background(MaterialTheme.colorScheme.surface)
				.verticalScroll(rememberScrollState())
			.padding(
				top = scaffoldPadding.calculateTopPadding() + 8.dp,
				bottom = scaffoldPadding.calculateBottomPadding() + bottomPadding,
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
				Text(text = stringResource(R.string.access_key_title), style = MaterialTheme.typography.bodyLarge)
				Spacer(Modifier.height(8.dp))

				OutlinedTextField(
					value = accessKey,
					onValueChange = {
						accessKey = it
						Settings.accessKey = it.trim()
					},
					singleLine = true,
					label = { Text(stringResource(R.string.access_key_hint)) },
					modifier = Modifier.fillMaxWidth(),
				)

				Spacer(Modifier.height(12.dp))

				Button(
					enabled = !refreshingProfiles,
					onClick = {
						refreshingProfiles = true
						scope.launch {
							try {
								if (!ProfileConfigsUpdater.refreshProfiles(context)) return@launch
								navController.navigate(Screen.Dashboard.route) {
									popUpTo(navController.graph.findStartDestination().id) { saveState = true }
									launchSingleTop = true
									restoreState = true
								}
							} finally {
								refreshingProfiles = false
							}
						}
					},
					modifier = Modifier.fillMaxWidth(),
				) {
					Text(stringResource(if (refreshingProfiles) R.string.profiles_updating else R.string.refresh_configs))
				}

				ListItem(
					headlineContent = { Text(stringResource(R.string.license_title)) },
					modifier = Modifier.clickable {
						license = null
						licenseError = null
						licenseOpen = true
						loadLicense()
					},
					colors = ListItemDefaults.colors(containerColor = Color.Transparent),
				)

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
						if (appUpdate.available != null) {
							Badge(containerColor = MaterialTheme.colorScheme.primary)
						}
					},
					modifier =
						Modifier
							.clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp))
							.clickable { navController.navigate("settings/app") },
					colors = ListItemDefaults.colors(containerColor = Color.Transparent),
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
			}
		}

		Spacer(modifier = Modifier.height(16.dp))
	}
}
