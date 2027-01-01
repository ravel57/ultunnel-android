package ru.ravel.ultunnel.compose.screen.rating

import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.database.Profile
import ru.ravel.ultunnel.utils.CheckServiceRunner
import ru.ravel.ultunnel.utils.speedtest.MeasureState
import ru.ravel.ultunnel.utils.speedtest.ServerRatingManager

/** Measurement controls stay in the profile picker while the process-wide manager owns the test. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ServerMeasurementControls(
    state: ServerRatingManager.State,
    profiles: List<Profile>,
    modifier: Modifier = Modifier,
) {
    val busy by CheckServiceRunner.busy.collectAsState()
    val context = LocalContext.current
    var showMeteredWarning by remember { mutableStateOf(false) }
    var speedMenuExpanded by remember { mutableStateOf(false) }
    var selectedServers by remember { mutableStateOf<Set<String>>(emptySet()) }
    var pendingSpeedIds by remember { mutableStateOf<Set<Long>?>(null) }
    val enabled = profiles.isNotEmpty() && !state.running && !busy
    val serverGroups = remember(profiles) {
        val grouped = LinkedHashMap<String, MutableList<Long>>()
        for (profile in profiles) {
            val idx = profile.name.lastIndexOf('-')
            val server = if (idx > 0) profile.name.substring(0, idx) else profile.name
            grouped.getOrPut(server) { mutableListOf() }.add(profile.id)
        }
        grouped.entries.map { it.key to it.value.toList() }
    }

    if (showMeteredWarning) {
        AlertDialog(
            onDismissRequest = {
                showMeteredWarning = false
                pendingSpeedIds = null
            },
            title = { Text(stringResource(R.string.network_quality_metered_title)) },
            text = { Text(stringResource(R.string.server_rating_metered_message)) },
            confirmButton = {
                TextButton(onClick = {
                    val chosen = pendingSpeedIds
                    showMeteredWarning = false
                    pendingSpeedIds = null
                    ServerRatingManager.start(ServerRatingManager.Mode.Full, chosen)
                }) { Text(stringResource(R.string.network_quality_metered_continue)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    showMeteredWarning = false
                    pendingSpeedIds = null
                }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                onClick = { ServerRatingManager.start(ServerRatingManager.Mode.Ping) },
                enabled = enabled,
                modifier = Modifier.align(Alignment.CenterVertically),
            ) {
                Text(stringResource(R.string.server_rating_ping_only))
            }
            Box(Modifier.align(Alignment.CenterVertically)) {
                TextButton(
                    onClick = {
                        selectedServers = emptySet()
                        speedMenuExpanded = true
                    },
                    enabled = enabled,
                ) {
                    Text(stringResource(R.string.server_rating_full))
                }
                DropdownMenu(
                    expanded = speedMenuExpanded,
                    onDismissRequest = { speedMenuExpanded = false },
                    modifier = Modifier.widthIn(min = 240.dp, max = 320.dp),
                ) {
                    Text(
                        text = stringResource(R.string.select_servers_for_speed_test),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    )
                    HorizontalDivider()
                    Column(
                        modifier = Modifier
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        serverGroups.forEach { (serverName, _) ->
                            val checked = serverName in selectedServers
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        selectedServers = if (checked) {
                                            selectedServers - serverName
                                        } else {
                                            selectedServers + serverName
                                        }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(
                                    checked = checked,
                                    onCheckedChange = { isChecked ->
                                        selectedServers = if (isChecked) {
                                            selectedServers + serverName
                                        } else {
                                            selectedServers - serverName
                                        }
                                    },
                                )
                                Text(
                                    text = serverName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                    HorizontalDivider()
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                    ) {
                        Button(
                            onClick = {
                                val chosen = serverGroups
                                    .filter { it.first in selectedServers }
                                    .flatMap { it.second }
                                    .toSet()
                                speedMenuExpanded = false
                                val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                                if (connectivity?.isActiveNetworkMetered == true) {
                                    pendingSpeedIds = chosen
                                    showMeteredWarning = true
                                } else {
                                    ServerRatingManager.start(ServerRatingManager.Mode.Full, chosen)
                                }
                            },
                            enabled = selectedServers.isNotEmpty() && enabled,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(stringResource(R.string.start_speed_test))
                        }
                    }
                }
            }
            if (state.running) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.CenterVertically).size(16.dp),
                    strokeWidth = 2.dp,
                )
                TextButton(
                    onClick = ServerRatingManager::cancel,
                    enabled = !state.stopping,
                    modifier = Modifier.align(Alignment.CenterVertically),
                ) {
                    Text(stringResource(if (state.stopping) R.string.status_stopping else R.string.server_rating_stop))
                }
            }
        }
        val measured = state.results.filter { it.state == MeasureState.Done || it.state == MeasureState.Failed }
        if (measured.isNotEmpty()) {
            Text(
                stringResource(R.string.server_rating_working, measured.count { it.available }, state.results.size),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.error?.let {
            Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
    }
}
