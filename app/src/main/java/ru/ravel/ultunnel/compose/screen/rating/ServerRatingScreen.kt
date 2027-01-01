package ru.ravel.ultunnel.compose.screen.rating

import android.content.Context
import android.net.ConnectivityManager
import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.NetworkPing
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.compose.theme.LocalStatusColors
import ru.ravel.ultunnel.compose.topbar.LocalScaffoldPadding
import ru.ravel.ultunnel.compose.topbar.OverrideTopBar
import ru.ravel.ultunnel.compose.util.RelativeTimeFormatter
import ru.ravel.ultunnel.utils.speedtest.MeasurePhase
import ru.ravel.ultunnel.utils.speedtest.MeasureState
import ru.ravel.ultunnel.utils.speedtest.ServerMeasurement
import ru.ravel.ultunnel.utils.speedtest.ServerRatingManager
import ru.ravel.ultunnel.utils.speedtest.serverRatingOrder
import java.util.Date
import java.util.Locale

private enum class RatingSort { Score, Ping, Speed }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerRatingScreen(
	navController: NavController,
	selectedProfileId: Long,
	onSelectProfile: (Long) -> Unit,
) {
	val state by ServerRatingManager.state.collectAsState()
	val context = LocalContext.current
	var sort by rememberSaveable { mutableStateOf(RatingSort.Score) }
	var showMeteredWarning by remember { mutableStateOf(false) }

	LaunchedEffect(Unit) { ServerRatingManager.refresh() }

	LaunchedEffect(state.error) {
		state.error?.let {
			Toast.makeText(context, it, Toast.LENGTH_LONG).show()
			ServerRatingManager.clearError()
		}
	}

	OverrideTopBar {
		TopAppBar(
			title = { Text(stringResource(R.string.server_rating_title)) },
			navigationIcon = {
				IconButton(onClick = { navController.navigateUp() }) {
					Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
				}
			},
		)
	}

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
				TextButton(onClick = { showMeteredWarning = false }) {
					Text(stringResource(android.R.string.cancel))
				}
			},
		)
	}

	val ranked = remember(state.results, sort) { rank(state.results, sort) }
	val best = remember(state.results) {
		state.results.filter { it.score != null && it.state == MeasureState.Done }.minWithOrNull(serverRatingOrder)
	}
	val selectProfile: (ServerMeasurement) -> Unit = { item ->
		onSelectProfile(item.profileId)
		Toast.makeText(context, context.getString(R.string.server_rating_selected_toast, item.name), Toast.LENGTH_SHORT).show()
	}

	LazyColumn(
		modifier = Modifier
			.fillMaxSize()
			.background(MaterialTheme.colorScheme.surface)
			.padding(LocalScaffoldPadding.current),
		// Снизу запас под FAB запуска VPN.
		contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 112.dp),
		verticalArrangement = Arrangement.spacedBy(12.dp),
	) {
		item(key = "controls") {
			ControlsCard(
				state = state,
				onPing = { ServerRatingManager.start(ServerRatingManager.Mode.Ping) },
				onFull = {
					if (isMetered(context)) showMeteredWarning = true else ServerRatingManager.start(ServerRatingManager.Mode.Full)
				},
				onStop = ServerRatingManager::cancel,
			)
		}

		if (best != null && !state.running) {
			item(key = "best") {
				BestServerCard(best, selected = best.profileId == selectedProfileId, onConnect = { selectProfile(best) })
			}
		}

		val locations = state.results.filter { it.available && it.country != null }
		if (locations.isNotEmpty()) {
			item(key = "locations") { LocationsRow(locations) }
		}

		if (state.results.any { it.score != null || it.state == MeasureState.Measuring }) {
			item(key = "sort") {
				Row(
					modifier = Modifier.horizontalScroll(rememberScrollState()),
					horizontalArrangement = Arrangement.spacedBy(8.dp),
				) {
					RatingSort.entries.forEach { option ->
						FilterChip(
							selected = sort == option,
							onClick = { sort = option },
							label = {
								Text(
									stringResource(
										when (option) {
											RatingSort.Score -> R.string.server_rating_sort_score
											RatingSort.Ping -> R.string.server_rating_sort_ping
											RatingSort.Speed -> R.string.server_rating_sort_speed
										},
									),
								)
							},
						)
					}
				}
			}
		} else if (state.loaded && !state.running) {
			item(key = "empty") {
				Text(
					text = stringResource(R.string.server_rating_empty),
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
					modifier = Modifier.padding(vertical = 24.dp),
				)
			}
		}

		itemsIndexed(ranked, key = { _, item -> item.name }) { index, item ->
			ServerRow(
				rank = if (item.score != null) index + 1 else null,
				item = item,
				selected = item.profileId == selectedProfileId,
				enabled = !state.running,
				onClick = { selectProfile(item) },
			)
		}
	}
}

private fun rank(results: List<ServerMeasurement>, sort: RatingSort): List<ServerMeasurement> {
	val (scored, rest) = results.partition { it.score != null }
	val bySpeedResult = compareBy<ServerMeasurement> { it.speedMeasurementOrder }
	val sorted = when (sort) {
		RatingSort.Score -> scored.sortedWith(serverRatingOrder)
		RatingSort.Ping -> scored.sortedWith(bySpeedResult.thenBy { it.pingMs })
		RatingSort.Speed -> scored.sortedWith(
			bySpeedResult.thenByDescending { it.downloadMbps }.thenBy { it.pingMs },
		)
	}
	// Без балла: сначала измеряемые, затем не измерявшиеся, в конце недоступные.
	val tail = rest.sortedBy {
		when (it.state) {
			MeasureState.Measuring -> 0
			MeasureState.Idle, MeasureState.Done -> 1
			MeasureState.Failed -> 2
		}
	}
	return sorted + tail
}

private fun isMetered(context: Context): Boolean =
	(context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.isActiveNetworkMetered == true

@Composable
private fun ControlsCard(
	state: ServerRatingManager.State,
	onPing: () -> Unit,
	onFull: () -> Unit,
	onStop: () -> Unit,
) {
	val context = LocalContext.current
	Card(
		modifier = Modifier.fillMaxWidth(),
		colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)),
	) {
		Column(
			modifier = Modifier
				.padding(16.dp)
				.animateContentSize(),
			verticalArrangement = Arrangement.spacedBy(12.dp),
		) {
			if (state.running) {
				val total = state.results.size
				val done = state.results.count { it.state != MeasureState.Measuring }
				val current = state.results.firstOrNull {
					it.phase == MeasurePhase.Download || it.phase == MeasurePhase.Upload
				}
				Text(
					text = stringResource(R.string.server_rating_progress, done, total),
					style = MaterialTheme.typography.titleMedium,
				)
				if (total > 0) {
					LinearProgressIndicator(
						progress = { done.toFloat() / total },
						modifier = Modifier.fillMaxWidth(),
					)
				} else {
					LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
				}
				current?.let {
					Text(
						text = "${it.name} · ${phaseText(it)}",
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
				}
				OutlinedButton(onClick = onStop, enabled = !state.stopping, modifier = Modifier.fillMaxWidth()) {
					Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
					Spacer(Modifier.width(8.dp))
					Text(stringResource(if (state.stopping) R.string.status_stopping else R.string.server_rating_stop))
				}
			} else {
				Text(
					text = stringResource(R.string.server_rating_hint),
					style = MaterialTheme.typography.bodySmall,
					color = MaterialTheme.colorScheme.onSurfaceVariant,
				)
				Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					FilledTonalButton(onClick = onPing, modifier = Modifier.weight(1f)) {
						Icon(Icons.Default.NetworkPing, contentDescription = null, modifier = Modifier.size(18.dp))
						Spacer(Modifier.width(8.dp))
						Text(stringResource(R.string.server_rating_ping_only), maxLines = 1)
					}
					Button(onClick = onFull, modifier = Modifier.weight(1.4f)) {
						Icon(Icons.Default.Speed, contentDescription = null, modifier = Modifier.size(18.dp))
						Spacer(Modifier.width(8.dp))
						Text(stringResource(R.string.server_rating_full), maxLines = 1)
					}
				}
			}
		}
	}
}

@Composable
private fun BestServerCard(item: ServerMeasurement, selected: Boolean, onConnect: () -> Unit) {
	Card(
		modifier = Modifier.fillMaxWidth(),
		colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
	) {
		Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				Icon(
					Icons.Default.EmojiEvents,
					contentDescription = null,
					tint = MaterialTheme.colorScheme.onPrimaryContainer,
					modifier = Modifier.size(20.dp),
				)
				Spacer(Modifier.width(8.dp))
				Text(
					text = stringResource(R.string.server_rating_best),
					style = MaterialTheme.typography.labelLarge,
					color = MaterialTheme.colorScheme.onPrimaryContainer,
				)
			}
			Row(verticalAlignment = Alignment.CenterVertically) {
				Column(modifier = Modifier.weight(1f)) {
					Text(
						text = "${flag(item.country)} ${item.name}".trim(),
						style = MaterialTheme.typography.titleLarge,
						fontWeight = FontWeight.Bold,
						color = MaterialTheme.colorScheme.onPrimaryContainer,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
					location(item)?.let {
						Text(
							text = it,
							style = MaterialTheme.typography.bodySmall,
							color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
						)
					}
				}
			}
			MetricsRow(item, contentColor = MaterialTheme.colorScheme.onPrimaryContainer)
			if (selected) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					Icon(
						Icons.Default.CheckCircle,
						contentDescription = null,
						tint = MaterialTheme.colorScheme.onPrimaryContainer,
						modifier = Modifier.size(18.dp),
					)
					Spacer(Modifier.width(6.dp))
					Text(
						stringResource(R.string.server_rating_selected),
						color = MaterialTheme.colorScheme.onPrimaryContainer,
						style = MaterialTheme.typography.labelLarge,
					)
				}
			} else {
				Button(onClick = onConnect, modifier = Modifier.fillMaxWidth()) {
					Text(stringResource(R.string.server_rating_connect))
				}
			}
		}
	}
}

/** Сводка по странам: лучший пинг и число серверов в каждой локации. */
@Composable
private fun LocationsRow(items: List<ServerMeasurement>) {
	val groups = items.groupBy { it.country!! }
		.map { (country, list) -> Triple(country, list.size, list.mapNotNull { it.pingMs }.minOrNull()) }
		.sortedBy { it.third ?: Int.MAX_VALUE }
	Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
		Text(
			text = stringResource(R.string.server_rating_locations),
			style = MaterialTheme.typography.titleSmall,
			color = MaterialTheme.colorScheme.primary,
		)
		Row(
			modifier = Modifier.horizontalScroll(rememberScrollState()),
			horizontalArrangement = Arrangement.spacedBy(8.dp),
		) {
			groups.forEach { (country, count, ping) ->
				Surface(
					shape = RoundedCornerShape(12.dp),
					color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
				) {
					Column(
						modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
						horizontalAlignment = Alignment.CenterHorizontally,
					) {
						Text("${flag(country)} $country ×$count", style = MaterialTheme.typography.labelLarge)
						ping?.let {
							Text(
								stringResource(R.string.server_rating_ms, it),
								style = MaterialTheme.typography.labelSmall,
								color = pingColor(it),
							)
						}
					}
				}
			}
		}
	}
}

@Composable
private fun ServerRow(
	rank: Int?,
	item: ServerMeasurement,
	selected: Boolean,
	enabled: Boolean,
	onClick: () -> Unit,
) {
	val measuring = item.state == MeasureState.Measuring
	Card(
		modifier = Modifier
			.fillMaxWidth()
			.clickable(enabled = enabled && item.available, onClick = onClick),
		colors = CardDefaults.cardColors(
			containerColor = if (selected) {
				MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
			} else {
				MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
			},
		),
	) {
		Row(
			modifier = Modifier
				.padding(horizontal = 12.dp, vertical = 12.dp)
				.animateContentSize(),
			verticalAlignment = Alignment.CenterVertically,
		) {
			RankBadge(rank, measuring)
			Spacer(Modifier.width(12.dp))
			Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					Text(
						text = "${flag(item.country)} ${item.name}".trim(),
						style = MaterialTheme.typography.titleSmall,
						fontWeight = FontWeight.SemiBold,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
						modifier = Modifier.weight(1f, fill = false),
					)
					if (selected) {
						Spacer(Modifier.width(6.dp))
						Icon(
							Icons.Default.CheckCircle,
							contentDescription = stringResource(R.string.server_rating_selected),
							tint = MaterialTheme.colorScheme.primary,
							modifier = Modifier.size(16.dp),
						)
					}
				}
				location(item)?.let {
					Text(
						text = it,
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
						maxLines = 1,
						overflow = TextOverflow.Ellipsis,
					)
				}
				when {
					measuring -> Text(
						text = phaseText(item),
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.primary,
					)

					item.state == MeasureState.Failed -> Text(
						text = "${stringResource(R.string.server_rating_unavailable)}: ${item.error.orEmpty()}",
						style = MaterialTheme.typography.bodySmall,
						color = MaterialTheme.colorScheme.error,
						maxLines = 2,
						overflow = TextOverflow.Ellipsis,
					)
				}
				if (item.pingMs != null && item.state != MeasureState.Failed) {
					MetricsRow(item)
					SpeedNote(item)
				}
			}
		}
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MetricsRow(item: ServerMeasurement, contentColor: Color = MaterialTheme.colorScheme.onSurface) {
	// Метрики переносятся целиком на следующую строку, а не сжимаются в столбик.
	FlowRow(
		horizontalArrangement = Arrangement.spacedBy(14.dp),
		verticalArrangement = Arrangement.spacedBy(2.dp),
	) {
		item.pingMs?.let { ping ->
			Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
				Box(
					Modifier
						.size(8.dp)
						.background(pingColor(ping), CircleShape),
				)
				Spacer(Modifier.width(4.dp))
				Text(
					stringResource(R.string.server_rating_ms, ping),
					style = MaterialTheme.typography.labelLarge,
					color = contentColor,
					maxLines = 1,
					softWrap = false,
				)
			}
		}
		item.downloadMbps?.let {
			Metric(Icons.Default.ArrowDownward, formatMbps(it), contentColor)
		}
		item.uploadMbps?.let {
			Metric(Icons.Default.ArrowUpward, formatMbps(it), contentColor)
		}
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowScope.Metric(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, color: Color) {
	Row(Modifier.align(Alignment.CenterVertically), verticalAlignment = Alignment.CenterVertically) {
		Icon(icon, contentDescription = null, tint = color.copy(alpha = 0.7f), modifier = Modifier.size(14.dp))
		Spacer(Modifier.width(2.dp))
		Text(
			stringResource(R.string.server_rating_mbps, text),
			style = MaterialTheme.typography.labelLarge,
			color = color,
			maxLines = 1,
			softWrap = false,
		)
	}
}

@Composable
private fun SpeedNote(item: ServerMeasurement) {
	val parts = buildList {
		when {
			item.downloadMbps != null -> add(stringResource(R.string.server_rating_method_iperf))
			item.speedError != null -> add("${stringResource(R.string.server_rating_no_speed)}: ${item.speedError}")
		}
	}
	if (parts.isNotEmpty()) {
		Text(
			text = parts.joinToString(" · "),
			style = MaterialTheme.typography.labelSmall,
			color = MaterialTheme.colorScheme.onSurfaceVariant,
			maxLines = 3,
			overflow = TextOverflow.Ellipsis,
		)
	}
}

@Composable
private fun RankBadge(rank: Int?, measuring: Boolean) {
	Box(
		modifier = Modifier
			.size(32.dp)
			.background(
				when (rank) {
					1 -> Color(0xFFE0B04A)
					2 -> Color(0xFFB0B7C0)
					3 -> Color(0xFFC58A5A)
					else -> MaterialTheme.colorScheme.surfaceVariant
				},
				CircleShape,
			),
		contentAlignment = Alignment.Center,
	) {
		when {
			measuring -> CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
			rank != null -> Text(
				text = rank.toString(),
				style = MaterialTheme.typography.labelLarge,
				fontWeight = FontWeight.Bold,
				color = if (rank <= 3) Color(0xFF2B2B2B) else MaterialTheme.colorScheme.onSurfaceVariant,
			)
			else -> Text("–", color = MaterialTheme.colorScheme.onSurfaceVariant)
		}
	}
}

@Composable
internal fun pingColor(ping: Int): Color {
	val status = LocalStatusColors.current
	return when {
		ping < 120 -> status.good
		ping < 300 -> status.medium
		else -> status.bad
	}
}

@Composable
internal fun phaseText(item: ServerMeasurement): String = when (item.phase) {
	MeasurePhase.Prepare, null -> stringResource(R.string.server_rating_phase_prepare)
	MeasurePhase.Ping -> stringResource(R.string.server_rating_phase_ping)
	MeasurePhase.WaitingSpeed -> stringResource(R.string.server_rating_phase_waiting)
	MeasurePhase.Download -> stringResource(
		R.string.server_rating_phase_download,
		item.liveMbps?.let { stringResource(R.string.server_rating_mbps, formatMbps(it)) } ?: "…",
	)
	MeasurePhase.Upload -> stringResource(
		R.string.server_rating_phase_upload,
		item.liveMbps?.let { stringResource(R.string.server_rating_mbps, formatMbps(it)) } ?: "…",
	)
}

private fun location(item: ServerMeasurement): String? =
	listOfNotNull(item.country, item.ip).takeIf { it.isNotEmpty() }?.joinToString(" · ")

internal fun formatMbps(value: Double): String = when {
	value >= 100 -> String.format(Locale.getDefault(), "%.0f", value)
	value >= 10 -> String.format(Locale.getDefault(), "%.1f", value)
	else -> String.format(Locale.getDefault(), "%.2f", value)
}

/** Флаг страны из двухбуквенного ISO-кода (региональные индикаторы Unicode). */
internal fun flag(country: String?): String {
	if (country == null || country.length != 2 || !country.all { it.isLetter() }) return ""
	return country.uppercase(Locale.ROOT).map { Character.toChars(0x1F1E6 + (it - 'A')).concatToString() }.joinToString("")
}
