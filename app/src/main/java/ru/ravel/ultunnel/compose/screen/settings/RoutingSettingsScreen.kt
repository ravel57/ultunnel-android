package ru.ravel.ultunnel.compose.screen.settings

import android.widget.Toast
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material.icons.outlined.FileUpload
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.compose.base.UiEvent
import ru.ravel.ultunnel.compose.base.rememberApplyServiceChangeNotifier
import ru.ravel.ultunnel.compose.topbar.LocalScaffoldPadding
import ru.ravel.ultunnel.compose.topbar.OverrideTopBar
import ru.ravel.ultunnel.constant.Status
import ru.ravel.ultunnel.database.Settings
import ru.ravel.ultunnel.utils.RoutingConfig
import ru.ravel.ultunnel.utils.RoutingTransfer

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RoutingSettingsScreen(
	navController: NavController,
	serviceStatus: Status = Status.Stopped,
) {
	OverrideTopBar {
		TopAppBar(
			title = { Text(stringResource(R.string.routing_title)) },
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
	var state by remember { mutableStateOf(RoutingTransfer.current()) }

	fun save(next: RoutingTransfer.State) {
		val previous = state
		state = next
		// Список приложений задаётся при создании VPN-интерфейса — его смена требует перезапуска.
		val perAppChanged = previous.perAppEnabled != next.perAppEnabled ||
			previous.perAppMode != next.perAppMode || previous.perAppList != next.perAppList
		scope.launch(Dispatchers.IO) {
			RoutingTransfer.save(next)
			Settings.dataStore.flush()
			withContext(Dispatchers.Main) {
				notifyApplyChange(
					if (perAppChanged) UiEvent.ApplyServiceChange.Mode.Restart else UiEvent.ApplyServiceChange.Mode.Reload,
				)
			}
		}
	}

	val exportLauncher = rememberLauncherForActivityResult(
		ActivityResultContracts.CreateDocument("application/json"),
	) { uri ->
		uri ?: return@rememberLauncherForActivityResult
		scope.launch {
			val result = withContext(Dispatchers.IO) {
				runCatching {
					context.contentResolver.openOutputStream(uri, "wt")!!.use {
						it.write(RoutingTransfer.export(state).toByteArray())
					}
				}
			}
			Toast.makeText(
				context,
				if (result.isSuccess) {
					context.getString(R.string.routing_exported)
				} else {
					context.getString(R.string.routing_io_failed, result.exceptionOrNull()?.message ?: "")
				},
				Toast.LENGTH_SHORT,
			).show()
		}
	}

	val importLauncher = rememberLauncherForActivityResult(
		ActivityResultContracts.OpenDocument(),
	) { uri ->
		uri ?: return@rememberLauncherForActivityResult
		scope.launch {
			val result = withContext(Dispatchers.IO) {
				runCatching {
					val text = context.contentResolver.openInputStream(uri)!!.use { input ->
						val bytes = input.readNBytesCompat(MAX_IMPORT_BYTES + 1)
						require(bytes.size <= MAX_IMPORT_BYTES) { context.getString(R.string.error_file_too_large) }
						String(bytes)
					}
					RoutingTransfer.import(text, state)
				}
			}
			result.onSuccess { next ->
				save(next)
				Toast.makeText(context, R.string.routing_imported, Toast.LENGTH_SHORT).show()
			}.onFailure {
				Toast.makeText(
					context,
					context.getString(R.string.routing_io_failed, it.message ?: ""),
					Toast.LENGTH_LONG,
				).show()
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
			headlineContent = { Text(stringResource(R.string.routing_bypass_lan)) },
			supportingContent = { Text(stringResource(R.string.routing_bypass_lan_description)) },
			trailingContent = {
				Switch(checked = state.bypassLan, onCheckedChange = { save(state.copy(bypassLan = it)) })
			},
		)
		ListItem(
			headlineContent = { Text(stringResource(R.string.routing_domain_split)) },
			supportingContent = { Text(stringResource(R.string.routing_domain_split_description)) },
			trailingContent = {
				Switch(checked = state.domainSplit, onCheckedChange = { save(state.copy(domainSplit = it)) })
			},
		)

		DomainListCard(
			title = stringResource(R.string.routing_proxy_domains),
			hint = stringResource(
				if (state.domainSplit) R.string.routing_proxy_domains_hint else R.string.routing_proxy_domains_inactive,
			),
			domains = state.proxyDomains,
			onChange = { save(state.copy(proxyDomains = it)) },
		)
		DomainListCard(
			title = stringResource(R.string.routing_direct_domains),
			hint = stringResource(R.string.routing_direct_domains_hint),
			domains = state.directDomains,
			onChange = { save(state.copy(directDomains = it)) },
		)

		Text(
			text = stringResource(R.string.routing_transfer_hint),
			style = MaterialTheme.typography.bodySmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
		)
		Row(
			modifier = Modifier
				.fillMaxWidth()
				.padding(horizontal = 16.dp),
			horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			OutlinedButton(
				onClick = { importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) },
				modifier = Modifier.weight(1f),
			) {
				Icon(Icons.Outlined.FileDownload, contentDescription = null)
				Spacer(Modifier.width(8.dp))
				Text(stringResource(R.string.routing_import))
			}
			OutlinedButton(
				onClick = { exportLauncher.launch("ultunnel-routing.json") },
				modifier = Modifier.weight(1f),
			) {
				Icon(Icons.Outlined.FileUpload, contentDescription = null)
				Spacer(Modifier.width(8.dp))
				Text(stringResource(R.string.routing_export))
			}
		}
	}
}

private const val MAX_IMPORT_BYTES = 1 shl 20

private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
	val out = java.io.ByteArrayOutputStream()
	val buffer = ByteArray(8192)
	while (out.size() < limit) {
		val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
		if (n < 0) break
		out.write(buffer, 0, n)
	}
	return out.toByteArray()
}

@Composable
private fun DomainListCard(
	title: String,
	hint: String,
	domains: Set<String>,
	onChange: (Set<String>) -> Unit,
) {
	var input by remember { mutableStateOf("") }
	var error by remember { mutableStateOf(false) }

	fun add() {
		val parts = input.split(',', ' ', '\n').filter { it.isNotBlank() }
		val parsed = parts.map { RoutingConfig.normalizeDomain(it) }
		if (parsed.isEmpty() || parsed.any { it == null }) {
			error = true
			return
		}
		onChange(domains + parsed.filterNotNull())
		input = ""
		error = false
	}

	Card(
		modifier = Modifier
			.fillMaxWidth()
			.padding(horizontal = 16.dp, vertical = 8.dp),
		colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
	) {
		Column(modifier = Modifier.padding(vertical = 8.dp)) {
			Text(
				text = title,
				style = MaterialTheme.typography.titleMedium,
				modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
			)
			Text(
				text = hint,
				style = MaterialTheme.typography.bodySmall,
				color = MaterialTheme.colorScheme.onSurfaceVariant,
				modifier = Modifier.padding(horizontal = 16.dp),
			)
			Spacer(Modifier.height(8.dp))
			domains.sorted().forEach { domain ->
				ListItem(
					headlineContent = { Text(domain) },
					trailingContent = {
						IconButton(onClick = { onChange(domains - domain) }) {
							Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.routing_remove_domain))
						}
					},
					colors = ListItemDefaults.colors(containerColor = Color.Transparent),
				)
			}
			Row(
				modifier = Modifier
					.fillMaxWidth()
					.padding(horizontal = 16.dp),
				verticalAlignment = Alignment.CenterVertically,
			) {
				OutlinedTextField(
					value = input,
					onValueChange = {
						input = it
						error = false
					},
					singleLine = true,
					isError = error,
					label = { Text(stringResource(R.string.routing_domain_input)) },
					supportingText = if (error) {
						{ Text(stringResource(R.string.routing_domain_invalid)) }
					} else {
						null
					},
					keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Done),
					keyboardActions = KeyboardActions(onDone = { add() }),
					modifier = Modifier.weight(1f),
				)
				TextButton(onClick = { add() }, enabled = input.isNotBlank()) {
					Text(stringResource(R.string.routing_add_domain))
				}
			}
		}
	}
}
