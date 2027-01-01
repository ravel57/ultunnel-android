package ru.ravel.ultunnel.compose.screen.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import kotlinx.coroutines.launch
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.compose.topbar.LocalScaffoldPadding
import ru.ravel.ultunnel.compose.topbar.OverrideTopBar
import ru.ravel.ultunnel.database.Settings
import ru.ravel.ultunnel.utils.DeviceLicense

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicenseScreen(navController: NavController) {
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	val accessKey = remember { Settings.accessKey.trim() }
	var status by remember { mutableStateOf<DeviceLicense.Status?>(null) }
	var error by remember { mutableStateOf<String?>(null) }
	var busy by remember { mutableStateOf(false) }
	var revokeTarget by remember { mutableStateOf<DeviceLicense.Device?>(null) }

	fun load(revokeId: String? = null) {
		if (accessKey.isEmpty() || busy) return
		busy = true
		error = null
		scope.launch {
			runCatching { DeviceLicense.status(context, accessKey, revokeId) }
				.onSuccess { status = it }
				.onFailure { error = it.message ?: it.javaClass.simpleName }
			busy = false
		}
	}

	LaunchedEffect(accessKey) {
		if (accessKey.isNotEmpty()) load()
	}

	OverrideTopBar {
		TopAppBar(
			title = { Text(stringResource(R.string.license_title)) },
			navigationIcon = {
				IconButton(onClick = { navController.navigateUp() }) {
					Icon(
						imageVector = Icons.AutoMirrored.Filled.ArrowBack,
						contentDescription = stringResource(R.string.content_description_back),
					)
				}
			},
			actions = {
				if (accessKey.isNotEmpty()) {
					IconButton(enabled = !busy, onClick = { load() }) {
						Icon(
							imageVector = Icons.Outlined.Refresh,
							contentDescription = stringResource(R.string.license_refresh),
						)
					}
				}
			},
		)
	}

	revokeTarget?.let { device ->
		AlertDialog(
			onDismissRequest = { revokeTarget = null },
			title = { Text(stringResource(R.string.license_revoke_confirm)) },
			text = {
				Text(
					"${formatPlatformName(device.platform)} · ${device.activatedAt.take(10)}" +
						if (device.current) " (${stringResource(R.string.license_current)})" else "",
				)
			},
			confirmButton = {
				TextButton(
					onClick = {
						val id = device.id
						revokeTarget = null
						load(id)
					},
					colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
				) {
					Text(stringResource(R.string.license_revoke))
				}
			},
			dismissButton = {
				TextButton(onClick = { revokeTarget = null }) {
					Text(stringResource(R.string.cancel))
				}
			},
		)
	}

	val scaffoldPadding = LocalScaffoldPadding.current
	Column(
		modifier = Modifier
			.fillMaxSize()
			.background(MaterialTheme.colorScheme.surface)
			.verticalScroll(rememberScrollState())
			.padding(
				top = scaffoldPadding.calculateTopPadding() + 8.dp,
				bottom = scaffoldPadding.calculateBottomPadding() + 16.dp,
				start = 16.dp,
				end = 16.dp,
			),
		verticalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Card(
			modifier = Modifier.fillMaxWidth(),
			shape = RoundedCornerShape(16.dp),
			colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
		) {
			Column(
				modifier = Modifier.padding(16.dp),
				verticalArrangement = Arrangement.spacedBy(10.dp),
			) {
				val currentStatus = status
				Row(
					modifier = Modifier.fillMaxWidth(),
					horizontalArrangement = Arrangement.SpaceBetween,
					verticalAlignment = Alignment.CenterVertically,
				) {
					Text(
						text = stringResource(R.string.license_activations),
						style = MaterialTheme.typography.titleMedium,
						fontWeight = FontWeight.SemiBold,
					)
					if (currentStatus != null) {
						val full = currentStatus.used >= currentStatus.limit
						Surface(
							shape = RoundedCornerShape(999.dp),
							color = if (full) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
						) {
							Text(
								text = "${currentStatus.used} / ${currentStatus.limit}",
								style = MaterialTheme.typography.labelMedium,
								fontWeight = FontWeight.Bold,
								color = if (full) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
								modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
							)
						}
					}
				}

				when {
					busy -> LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
					currentStatus != null && currentStatus.limit > 0 -> {
						val progress = (currentStatus.used.toFloat() / currentStatus.limit.toFloat()).coerceIn(0f, 1f)
						LinearProgressIndicator(
							progress = { progress },
							modifier = Modifier.fillMaxWidth(),
							color = if (currentStatus.used >= currentStatus.limit) {
								MaterialTheme.colorScheme.error
							} else {
								MaterialTheme.colorScheme.primary
							},
						)
					}
				}

				if (accessKey.isEmpty()) {
					Text(
						text = stringResource(R.string.profiles_updater_enter_key),
						style = MaterialTheme.typography.bodyMedium,
						color = MaterialTheme.colorScheme.onSurfaceVariant,
					)
				}
			}
		}

		error?.let { message ->
			Surface(
				modifier = Modifier.fillMaxWidth(),
				shape = RoundedCornerShape(12.dp),
				color = MaterialTheme.colorScheme.errorContainer,
			) {
				Text(
					text = message,
					style = MaterialTheme.typography.bodyMedium,
					color = MaterialTheme.colorScheme.onErrorContainer,
					modifier = Modifier.padding(14.dp),
				)
			}
		}

		val currentStatus = status
		if (currentStatus != null) {
			val canRevoke = currentStatus.devices.any { it.current }
			Card(
				modifier = Modifier.fillMaxWidth(),
				shape = RoundedCornerShape(16.dp),
				border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
				colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
			) {
				Column(modifier = Modifier.fillMaxWidth()) {
					// Table header
					Row(
						modifier = Modifier
							.fillMaxWidth()
							.background(MaterialTheme.colorScheme.surfaceContainerHighest)
							.padding(horizontal = 14.dp, vertical = 10.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						Text(
							text = stringResource(R.string.license_col_device),
							style = MaterialTheme.typography.labelMedium,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
							modifier = Modifier.weight(1.4f),
						)
						Text(
							text = stringResource(R.string.license_col_activated),
							style = MaterialTheme.typography.labelMedium,
							fontWeight = FontWeight.SemiBold,
							color = MaterialTheme.colorScheme.onSurfaceVariant,
							modifier = Modifier.weight(0.95f),
						)
						if (canRevoke) {
							Text(
								text = stringResource(R.string.license_col_action),
								style = MaterialTheme.typography.labelMedium,
								fontWeight = FontWeight.SemiBold,
								color = MaterialTheme.colorScheme.onSurfaceVariant,
								textAlign = TextAlign.End,
								modifier = Modifier.weight(1.05f),
							)
						}
					}

					HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

					if (currentStatus.devices.isEmpty()) {
						Box(
							modifier = Modifier
								.fillMaxWidth()
								.padding(24.dp),
							contentAlignment = Alignment.Center,
						) {
							Text(
								text = stringResource(R.string.license_empty),
								style = MaterialTheme.typography.bodyMedium,
								color = MaterialTheme.colorScheme.onSurfaceVariant,
							)
						}
					} else {
						currentStatus.devices.forEachIndexed { index, device ->
							val rowBg = if (device.current) {
								MaterialTheme.colorScheme.primary.copy(alpha = 0.06f)
							} else {
								MaterialTheme.colorScheme.surfaceContainer
							}
							Row(
								modifier = Modifier
									.fillMaxWidth()
									.background(rowBg)
									.padding(horizontal = 14.dp, vertical = 12.dp),
								verticalAlignment = Alignment.CenterVertically,
							) {
								Column(
									modifier = Modifier.weight(1.4f),
									verticalArrangement = Arrangement.spacedBy(4.dp),
								) {
									Text(
										text = formatPlatformName(device.platform),
										style = MaterialTheme.typography.bodyMedium,
										fontWeight = FontWeight.SemiBold,
										maxLines = 1,
										overflow = TextOverflow.Ellipsis,
									)
									if (device.current) {
										Surface(
											shape = RoundedCornerShape(999.dp),
											color = MaterialTheme.colorScheme.primaryContainer,
										) {
											Text(
												text = stringResource(R.string.license_current),
												style = MaterialTheme.typography.labelSmall,
												color = MaterialTheme.colorScheme.onPrimaryContainer,
												modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
											)
										}
									}
									if (device.revocationPending) {
										Surface(
											shape = RoundedCornerShape(999.dp),
											color = MaterialTheme.colorScheme.errorContainer,
										) {
											Text(
												text = stringResource(R.string.license_status_pending),
												style = MaterialTheme.typography.labelSmall,
												color = MaterialTheme.colorScheme.onErrorContainer,
												modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
											)
										}
									}
								}

								Text(
									text = device.activatedAt.take(10).ifBlank { "—" },
									style = MaterialTheme.typography.bodySmall,
									color = MaterialTheme.colorScheme.onSurfaceVariant,
									maxLines = 1,
									modifier = Modifier.weight(0.95f),
								)

								if (canRevoke) {
									Box(
										modifier = Modifier.weight(1.05f),
										contentAlignment = Alignment.CenterEnd,
									) {
										OutlinedButton(
											enabled = !busy,
											onClick = { revokeTarget = device },
											shape = RoundedCornerShape(10.dp),
											border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.45f)),
											colors = ButtonDefaults.outlinedButtonColors(
												contentColor = MaterialTheme.colorScheme.error,
											),
											contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
											modifier = Modifier.height(34.dp),
										) {
											Text(
												text = stringResource(
													if (device.revocationPending) R.string.license_pending else R.string.license_revoke,
												),
												style = MaterialTheme.typography.labelMedium,
												maxLines = 1,
												overflow = TextOverflow.Ellipsis,
											)
										}
									}
								}
							}
							if (index < currentStatus.devices.lastIndex) {
								HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
							}
						}
					}
				}
			}
		}

		Spacer(modifier = Modifier.height(8.dp))
	}
}

private fun formatPlatformName(platform: String): String = when (platform.lowercase()) {
	"android" -> "Android"
	"ios" -> "iOS"
	"tvos" -> "tvOS"
	"macos" -> "macOS"
	"windows" -> "Windows"
	"linux" -> "Linux"
	"desktop" -> "Desktop"
	else -> platform
}
