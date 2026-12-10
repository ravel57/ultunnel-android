package ru.ravel.ultunnel.compose.screen.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import android.text.format.DateUtils
import android.text.format.Formatter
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.compose.topbar.LocalScaffoldPadding
import ru.ravel.ultunnel.compose.topbar.OverrideTopBar
import ru.ravel.ultunnel.database.Settings
import ru.ravel.ultunnel.update.UltunnelUpdater

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppUpdateScreen(navController: NavController) {
	OverrideTopBar {
		TopAppBar(
			title = { Text(stringResource(R.string.app_update_title)) },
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
	val state by UltunnelUpdater.state.collectAsState()
	var autoUpdate by remember { mutableStateOf(Settings.appAutoUpdate) }
	val lastChecked = state.lastCheckedAt ?: Settings.appUpdateCheckedAt.takeIf { it > 0 }

	LaunchedEffect(Unit) {
		// Экран открыт впервые за сессию — сразу узнаём, есть ли обновление.
		if (UltunnelUpdater.supported && state.lastCheckedAt == null && !state.checking) {
			runCatching { UltunnelUpdater.check() }
		}
	}

	fun installRelease() {
		val release = state.available ?: return
		// Без разрешения «Установка неизвестных приложений» Android не даст поставить APK.
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
			context.startActivity(
				Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")),
			)
			return
		}
		scope.launch(Dispatchers.IO) {
			runCatching {
				val file = UltunnelUpdater.download(release)
				UltunnelUpdater.install(context, file)
			}
		}
	}

	val scaffoldPadding = LocalScaffoldPadding.current
	Column(
		modifier = Modifier
			.fillMaxSize()
			.background(MaterialTheme.colorScheme.surface)
			.verticalScroll(rememberScrollState())
			.padding(
				top = scaffoldPadding.calculateTopPadding() + 8.dp,
				bottom = scaffoldPadding.calculateBottomPadding() + 8.dp,
			),
	) {
		ListItem(
			headlineContent = { Text(stringResource(R.string.app_update_current_version, UltunnelUpdater.currentVersion)) },
			supportingContent = {
				Text(
					if (lastChecked != null) {
						stringResource(R.string.app_update_last_checked, DateUtils.getRelativeTimeSpanString(lastChecked).toString())
					} else {
						stringResource(R.string.app_update_source, UltunnelUpdater.HOST)
					},
				)
			},
		)

		if (!UltunnelUpdater.supported) {
			Text(
				text = stringResource(R.string.app_update_play_only),
				style = MaterialTheme.typography.bodyMedium,
				modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
			)
			return@Column
		}

		Card(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 16.dp, vertical = 8.dp),
			colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
		) {
			Column(modifier = Modifier.padding(16.dp)) {
				val available = state.available
				Text(
					text = when {
						state.checking -> stringResource(R.string.app_update_checking)
						available != null -> stringResource(R.string.app_update_available_text, available.version)
						state.lastCheckedAt != null && state.error == null -> stringResource(R.string.app_update_up_to_date)
						else -> stringResource(R.string.app_update_not_checked)
					},
					style = MaterialTheme.typography.titleMedium,
				)
				available?.releaseNotes?.let { notes ->
					Spacer(Modifier.height(8.dp))
					Text(notes.take(1000), style = MaterialTheme.typography.bodyMedium)
				}
				available?.sizeBytes?.let { size ->
					Spacer(Modifier.height(4.dp))
					Text(
						stringResource(R.string.app_update_size, Formatter.formatShortFileSize(context, size)),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
				if (state.downloading) {
					Spacer(Modifier.height(12.dp))
					val total = state.totalBytes
					if (total != null && total > 0) {
						LinearProgressIndicator(
							progress = { (state.downloadedBytes.toFloat() / total).coerceIn(0f, 1f) },
							modifier = Modifier.fillMaxWidth(),
						)
					} else {
						LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
					}
					Spacer(Modifier.height(4.dp))
					Text(
						stringResource(R.string.app_update_downloading, Formatter.formatShortFileSize(context, state.downloadedBytes)),
						style = MaterialTheme.typography.bodySmall,
					)
				}
				if (state.installing) {
					Spacer(Modifier.height(8.dp))
					Text(stringResource(R.string.app_update_installing), style = MaterialTheme.typography.bodySmall)
				}
				state.error?.let { error ->
					Spacer(Modifier.height(8.dp))
					Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
				}
				Spacer(Modifier.height(12.dp))
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					OutlinedButton(
						onClick = { scope.launch { runCatching { UltunnelUpdater.check() } } },
						enabled = !state.checking && !state.downloading && !state.installing,
					) {
						Text(stringResource(R.string.app_update_check))
					}
					if (available != null) {
						Button(
							onClick = { installRelease() },
							enabled = !state.downloading && !state.installing,
						) {
							Text(stringResource(R.string.app_update_install))
						}
					}
				}
			}
		}

		ListItem(
			headlineContent = { Text(stringResource(R.string.app_update_auto_title)) },
			supportingContent = { Text(stringResource(R.string.app_update_auto_description)) },
			trailingContent = {
				Switch(checked = autoUpdate, onCheckedChange = { checked ->
					autoUpdate = checked
					scope.launch(Dispatchers.IO) { Settings.appAutoUpdate = checked }
				})
			},
		)
	}
}
