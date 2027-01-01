package ru.ravel.ultunnel.compose.screen.rating

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.utils.speedtest.MeasureState
import ru.ravel.ultunnel.utils.speedtest.ServerMeasurement
import ru.ravel.ultunnel.utils.speedtest.serverRatingOrder

/**
 * Компактная строка с последним замером сервера для списков профилей:
 * флаг страны, IP, пинг и скорость.
 * Ничего не рисует, если профиль ещё не измерялся.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ServerMeasurementSummary(item: ServerMeasurement?, modifier: Modifier = Modifier) {
	item ?: return
	val muted = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
	val textStyle = MaterialTheme.typography.labelSmall

	when (item.state) {
		MeasureState.Idle -> return

		MeasureState.Measuring -> Row(modifier, verticalAlignment = Alignment.CenterVertically) {
			CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 1.5.dp)
			Spacer(Modifier.width(4.dp))
			Text(phaseText(item), style = textStyle, color = MaterialTheme.colorScheme.primary, maxLines = 1)
		}

		MeasureState.Failed -> Text(
			text = item.error ?: stringResource(R.string.server_rating_unavailable),
			style = textStyle,
			color = MaterialTheme.colorScheme.error,
			maxLines = 1,
			overflow = TextOverflow.Ellipsis,
			modifier = modifier,
		)

		MeasureState.Done -> FlowRow(
			modifier = modifier,
			horizontalArrangement = Arrangement.spacedBy(8.dp),
			verticalArrangement = Arrangement.spacedBy(2.dp),
		) {

			val countryFlag = flag(item.country)
			if (countryFlag.isNotEmpty()) Text(countryFlag, Modifier.align(Alignment.CenterVertically), style = textStyle, color = muted, maxLines = 1, softWrap = false)

			item.pingMs?.let { ping ->
				Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
					Box(Modifier.size(6.dp).background(pingColor(ping), CircleShape))
					Spacer(Modifier.width(3.dp))
					Text(stringResource(R.string.server_rating_ms, ping), style = textStyle, color = muted, maxLines = 1, softWrap = false)
				}
			}
			item.ip?.let { Text(it, Modifier.align(Alignment.CenterVertically), style = textStyle, color = muted) }
			item.downloadMbps?.let { SpeedValue(Icons.Default.ArrowDownward, it) }
			item.uploadMbps?.let { SpeedValue(Icons.Default.ArrowUpward, it) }

			item.speedError?.let { Text(it, Modifier.align(Alignment.CenterVertically), style = textStyle, color = muted) }
		}
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowScope.SpeedValue(icon: androidx.compose.ui.graphics.vector.ImageVector, mbps: Double) {
	val color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
	Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
		Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(10.dp))
		Text(formatMbps(mbps), style = MaterialTheme.typography.labelSmall, color = color, maxLines = 1, softWrap = false)
	}
}

/** Место в рейтинге (1 — лучший) для измеренных профилей, как на экране рейтинга. */
fun ratingRanks(results: List<ServerMeasurement>): Map<Long, Int> =
	results.filter { it.score != null && it.state == MeasureState.Done }
		.sortedWith(serverRatingOrder)
		.mapIndexed { index, item -> item.profileId to index + 1 }
		.toMap()
