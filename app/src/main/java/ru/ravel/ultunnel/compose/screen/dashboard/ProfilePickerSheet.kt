package ru.ravel.ultunnel.compose.screen.dashboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.compose.screen.rating.ServerMeasurementControls
import ru.ravel.ultunnel.compose.screen.rating.ServerMeasurementSummary
import ru.ravel.ultunnel.compose.screen.rating.ratingRanks
import ru.ravel.ultunnel.utils.speedtest.MeasureState
import ru.ravel.ultunnel.utils.speedtest.ServerMeasurement
import ru.ravel.ultunnel.utils.speedtest.ServerRatingManager
import ru.ravel.ultunnel.compose.util.RelativeTimeFormatter
import ru.ravel.ultunnel.database.Profile
import ru.ravel.ultunnel.database.TypedProfile
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun ProfilePickerSheet(
    profiles: List<Profile>,
    selectedProfileId: Long,
    autoBestServer: Boolean,
    onBestProfileSelected: () -> Unit,
    onProfileSelected: (Profile) -> Unit,
    onProfileMove: (Int, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)


    // Замеры доступны прямо в списке профилей.
    val rating by ServerRatingManager.state.collectAsState()
    LaunchedEffect(profiles, rating.running) { ServerRatingManager.refresh() }
    val measurements = remember(rating.results) { rating.results.associateBy { it.profileId } }
    val ranks = remember(rating.results) { ratingRanks(rating.results) }

    // Есть результаты замера — показываем профили по рейтингу: сначала по месту,
    // затем неизмеренные (в исходном порядке), в конце недоступные.
    // Перетаскивание в таком порядке не имеет смысла и отключается.
    val sortByRating = ranks.isNotEmpty()
    val displayedProfiles = remember(profiles, ranks, measurements) {
        if (!sortByRating) {
            profiles
        } else {
            profiles.sortedWith(
                compareBy<Profile>(
                    { profile ->
                        when {
                            ranks[profile.id] != null -> 0
                            measurements[profile.id]?.state == MeasureState.Failed -> 2
                            else -> 1
                        }
                    },
                    { profile -> ranks[profile.id] ?: Int.MAX_VALUE },
                ),
            )
        }
    }

    var searchVisible by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    val searchFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val normalizedQuery = if (searchVisible) searchQuery.trim() else ""

    LaunchedEffect(searchVisible) {
        if (searchVisible) {
            searchFocusRequester.requestFocus()
            keyboardController?.show()
        } else {
            keyboardController?.hide()
        }
    }
    val filteredProfiles = remember(displayedProfiles, normalizedQuery, measurements) {
        if (normalizedQuery.isEmpty()) {
            displayedProfiles
        } else {
            displayedProfiles.filter { profile ->
                if (profile.name.contains(normalizedQuery, ignoreCase = true)) {
                    true
                } else {
                    val m = measurements[profile.id]
                    m?.country?.contains(normalizedQuery, ignoreCase = true) == true ||
                        m?.city?.contains(normalizedQuery, ignoreCase = true) == true ||
                        m?.ip?.contains(normalizedQuery, ignoreCase = true) == true
                }
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 32.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.title_configuration),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (profiles.isNotEmpty()) {
                    IconButton(
                        onClick = {
                            if (searchVisible) {
                                searchVisible = false
                                searchQuery = ""
                            } else {
                                searchVisible = true
                            }
                        },
                    ) {
                        Icon(
                            imageVector = if (searchVisible) Icons.Default.Close else Icons.Default.Search,
                            contentDescription = stringResource(R.string.search_profiles),
                            tint = if (searchVisible) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            ServerMeasurementControls(
                state = rating,
                profiles = profiles,
                modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 12.dp),
            )

            AnimatedVisibility(visible = profiles.isNotEmpty() && searchVisible) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    singleLine = true,
                    placeholder = { Text(stringResource(R.string.search_profiles)) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                        )
                    },
                    trailingIcon = {
                        IconButton(
                            onClick = {
                                if (searchQuery.isNotEmpty()) {
                                    searchQuery = ""
                                } else {
                                    searchVisible = false
                                }
                            },
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.clear),
                            )
                        }
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 12.dp)
                        .focusRequester(searchFocusRequester),
                )
            }

            val lazyListState = rememberLazyListState()
            val reorderableLazyListState =
                rememberReorderableLazyListState(lazyListState) { from, to ->
                    // The first list item is the automatic selection action.
                    if (from.index > 0 && to.index > 0) {
                        onProfileMove(from.index - 1, to.index - 1)
                    }
                }
            val listScrollBoundary = remember {
                object : NestedScrollConnection {
                    // Keep gestures that start in the list from dragging the sheet at its edges.
                    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
                        Offset(0f, available.y)

                    override suspend fun onPostFling(consumed: Velocity, available: Velocity) =
                        Velocity(0f, available.y)
                }
            }

            LazyColumn(
                state = lazyListState,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 100.dp, max = 400.dp)
                    .padding(horizontal = 16.dp)
                    .nestedScroll(listScrollBoundary),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item(key = "best-profile") {
                    Surface(
                        onClick = {
                            onBestProfileSelected()
                            onDismiss()
                        },
                        enabled = profiles.isNotEmpty() && !rating.running,
                        shape = RoundedCornerShape(8.dp),
                        color = profileRowColor(autoBestServer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                Text(
                                    text = stringResource(R.string.best_profile),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (autoBestServer) FontWeight.SemiBold else FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = stringResource(R.string.best_profile_description),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                )
                            }
                            ProfileSelectionMark(autoBestServer)
                        }
                    }
                }

                if (filteredProfiles.isEmpty() && normalizedQuery.isNotEmpty()) {
                    item(key = "nothing-found") {
                        Text(
                            text = stringResource(R.string.nothing_found),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.fillMaxWidth().padding(8.dp, 24.dp),
                        )
                    }
                } else {
                    items(filteredProfiles, key = { profile -> profile.id }) { profile ->
                        ReorderableItem(
                            reorderableLazyListState,
                            key = profile.id,
                        ) { isDragging ->
                            ProfilePickerRow(
                                profile = profile,
                                isSelected = !autoBestServer && profile.id == selectedProfileId,
                                isDragging = isDragging,
                                enabled = !rating.running,
                                measurement = measurements[profile.id],
                                onSelect = {
                                    onProfileSelected(profile)
                                    onDismiss()
                                },
                                modifier = if (sortByRating || rating.running || normalizedQuery.isNotEmpty()) {
                                    Modifier
                                } else {
                                    Modifier.longPressDraggableHandle()
                                },
                            )
                        }
                    }
                }
            }
        }
    }

}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfilePickerRow(
    profile: Profile,
    isSelected: Boolean,
    isDragging: Boolean,
    enabled: Boolean,
    measurement: ServerMeasurement?,
    onSelect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current

    val animatedElevation by animateFloatAsState(
        targetValue = when {
            isDragging -> 8.dp.value
            isSelected -> 2.dp.value
            else -> 0.dp.value
        },
        animationSpec = tween(300),
        label = "Elevation",
    )

    Surface(
        onClick = onSelect,
        enabled = enabled,
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = profileRowColor(isSelected, isDragging),
        tonalElevation = animatedElevation.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = profile.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                if (profile.typed.type == TypedProfile.Type.Remote) {
                    Text(
                        text = stringResource(
                            R.string.profile_type_remote_updated,
                            RelativeTimeFormatter.format(context, profile.typed.lastUpdated),
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    )
                }

                ServerMeasurementSummary(measurement)

            }

            ProfileSelectionMark(isSelected)
        }
    }
}

@Composable
private fun ProfileSelectionMark(isSelected: Boolean) {
    if (isSelected) {
        Icon(
            imageVector = Icons.Default.Check,
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.primary,
        )
    } else {
        Spacer(modifier = Modifier.size(24.dp))
    }
}

@Composable
private fun profileRowColor(isSelected: Boolean, isDragging: Boolean = false) =
    when {
        isDragging -> MaterialTheme.colorScheme.tertiaryContainer
        isSelected -> if (isSystemInDarkTheme()) {
            lerp(
                MaterialTheme.colorScheme.surfaceContainerLow,
                MaterialTheme.colorScheme.surfaceContainerHigh,
                0.5f,
            )
        } else {
            MaterialTheme.colorScheme.surfaceDim
        }
        else -> if (isSystemInDarkTheme()) {
            lerp(
                MaterialTheme.colorScheme.surfaceContainerLow,
                MaterialTheme.colorScheme.surfaceContainerHigh,
                0.35f,
            )
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f)
        }
    }
