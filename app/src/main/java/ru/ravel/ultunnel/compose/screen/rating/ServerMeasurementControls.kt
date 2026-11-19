package ru.ravel.ultunnel.compose.screen.rating

import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.dp
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.utils.CheckServiceRunner
import ru.ravel.ultunnel.utils.speedtest.MeasureState
import ru.ravel.ultunnel.utils.speedtest.ServerRatingManager

/** Measurement controls stay in the profile picker while the process-wide manager owns the test. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ServerMeasurementControls(state: ServerRatingManager.State, hasProfiles: Boolean, modifier: Modifier = Modifier) {
    val busy by CheckServiceRunner.busy.collectAsState()
    val context = LocalContext.current
    var showMeteredWarning by remember { mutableStateOf(false) }
    val enabled = hasProfiles && !state.running && !busy

    if (showMeteredWarning) {
        AlertDialog(
            onDismissRequest = { showMeteredWarning = false },
            title = { Text(stringResource(R.string.network_quality_metered_title)) },
            text = { Text(stringResource(R.string.server_rating_metered_message)) },
            confirmButton = {
                TextButton(onClick = {
                    showMeteredWarning = false
                    ServerRatingManager.start(ServerRatingManager.Mode.Full)
                }) { Text(stringResource(R.string.network_quality_metered_continue)) }
            },
            dismissButton = {
                TextButton(onClick = { showMeteredWarning = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { ServerRatingManager.start(ServerRatingManager.Mode.Ping) }, enabled = enabled) {
                Text(stringResource(R.string.server_rating_ping_only))
            }
            TextButton(onClick = {
                val connectivity = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                if (connectivity?.isActiveNetworkMetered == true) showMeteredWarning = true
                else ServerRatingManager.start(ServerRatingManager.Mode.Full)
            }, enabled = enabled) {
                Text(stringResource(R.string.server_rating_full))
            }
            if (state.running) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                TextButton(onClick = ServerRatingManager::cancel) { Text(stringResource(R.string.server_rating_stop)) }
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
