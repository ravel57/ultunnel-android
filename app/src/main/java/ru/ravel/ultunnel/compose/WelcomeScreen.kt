package ru.ravel.ultunnel.compose

import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.ravel.ultunnel.BuildConfig
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.compose.shared.AppSelectionCard
import ru.ravel.ultunnel.compose.shared.PackageCache
import ru.ravel.ultunnel.compose.shared.SortMode
import ru.ravel.ultunnel.compose.shared.buildDisplayPackages
import ru.ravel.ultunnel.compose.shared.loadPackageCaches
import ru.ravel.ultunnel.compose.shared.rememberAppIconCache
import ru.ravel.ultunnel.database.Settings
import ru.ravel.ultunnel.vendor.PackageQueryManager

private data class WelcomeApps(
    val installed: List<PackageCache>,
    val display: List<PackageCache>,
)

@Composable
internal fun WelcomeScreen(onFinished: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pickingApps by rememberSaveable { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val searchFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var selectedUids by rememberSaveable { mutableStateOf(IntArray(0)) }
    var packages by remember { mutableStateOf<WelcomeApps?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }

    fun closeSearch() {
        searchOpen = false
        query = ""
    }

    fun returnToConsent() {
        closeSearch()
        pickingApps = false
    }

    if (!pickingApps) {
        WelcomeConsentScreen(onContinue = { pickingApps = true })
        return
    }

    BackHandler {
        if (!saving) {
            if (searchOpen) closeSearch() else returnToConsent()
        }
    }
    LaunchedEffect(searchOpen) {
        if (searchOpen) searchFocus.requestFocus()
    }
    LaunchedEffect(query) {
        listState.scrollToItem(0)
    }

    LaunchedEffect(Unit) {
        if (packages != null) return@LaunchedEffect
        loadFailed = false
        try {
            packages = withContext(Dispatchers.IO) {
                val visible = PackageQueryManager.getVisiblePackages(PackageManager.GET_PERMISSIONS)
                    .filter { it.packageName != context.packageName }
                val installed = loadPackageCaches(context.packageManager, visible)
                val launchable = listOf(Intent.CATEGORY_LAUNCHER, Intent.CATEGORY_LEANBACK_LAUNCHER)
                    .flatMap { category ->
                        context.packageManager.queryIntentActivities(
                            Intent(Intent.ACTION_MAIN).addCategory(category),
                            0,
                        )
                    }.map { it.activityInfo.packageName }.toSet()
                val display = buildDisplayPackages(
                    packages = installed.filter { it.packageName in launchable && it.appInfo.enabled },
                    hideSystemApps = false,
                    hideOfflineApps = true,
                    hideDisabledApps = true,
                    sortMode = SortMode.NAME,
                    sortReverse = false,
                )
                WelcomeApps(installed, display)
            }
            loadFailed = false
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            loadFailed = true
        }
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val installed = packages?.installed.orEmpty()
            val display = packages?.display.orEmpty()
            val iconCache = rememberAppIconCache()
            val selectedCount = display.count { it.uid in selectedUids }
            val searchQuery = query.trim()
            val filtered = remember(display, searchQuery) {
                if (searchQuery.isEmpty()) display else display.filter {
                    it.applicationLabel.contains(searchQuery, ignoreCase = true) ||
                        it.packageName.contains(searchQuery, ignoreCase = true)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.profile_override),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    enabled = !saving,
                    onClick = { if (searchOpen) closeSearch() else searchOpen = true },
                ) {
                    Icon(
                        imageVector = if (searchOpen) Icons.Default.Close else Icons.Default.Search,
                        contentDescription = stringResource(if (searchOpen) R.string.cancel else R.string.search),
                    )
                }
            }
            if (searchOpen) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.search)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(searchFocus),
                )
            }
            Text(stringResource(R.string.per_app_proxy_mode_include_description))

            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                when {
                    loadFailed -> item { Text(stringResource(R.string.welcome_apps_load_failed)) }
                    packages == null -> item { CircularProgressIndicator() }
                    display.isEmpty() -> item { Text(stringResource(R.string.welcome_no_apps)) }
                    filtered.isEmpty() -> item { Text(stringResource(R.string.nothing_found)) }
                    else -> items(filtered, key = { it.packageName }) { app ->
                        AppSelectionCard(
                            packageCache = app,
                            iconCache = iconCache,
                            selected = app.uid in selectedUids,
                            onToggle = { enabled ->
                                if (!saving) {
                                    selectedUids = if (enabled) {
                                        (selectedUids + app.uid).distinct().toIntArray()
                                    } else {
                                        selectedUids.filterNot { it == app.uid }.toIntArray()
                                    }
                                }
                            },
                            enableCopyActions = false,
                        )
                    }
                }
            }
            Button(
                modifier = Modifier.fillMaxWidth(),
                enabled = !saving,
                onClick = {
                    saving = true
                    val allowedPackages = if (selectedCount == 0) emptySet() else {
                        installed.filter { it.uid in selectedUids }.map { it.packageName }.toSet()
                    }
                    scope.launch {
                        withContext(Dispatchers.IO + NonCancellable) {
                            if (allowedPackages.isNotEmpty()) {
                                if (BuildConfig.FLAVOR == "play") {
                                    Settings.perAppProxyPackageQueryMode = Settings.PACKAGE_QUERY_MODE_VISIBLE
                                    PackageQueryManager.setQueryMode(Settings.PACKAGE_QUERY_MODE_VISIBLE)
                                }
                                Settings.perAppProxyMode = Settings.PER_APP_PROXY_INCLUDE
                                Settings.perAppProxyList = allowedPackages
                                Settings.perAppProxyEnabled = true
                            }
                            Settings.welcomeCompleted = true
                            Settings.dataStore.flush()
                        }
                        onFinished()
                    }
                },
            ) {
                Text(
                    if (selectedCount == 0) stringResource(R.string.welcome_skip)
                    else stringResource(R.string.welcome_continue_with_apps, selectedCount),
                )
            }
            TextButton(
                onClick = ::returnToConsent,
                enabled = !saving,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.welcome_back))
            }
        }
    }
}


@Composable
private fun WelcomeConsentScreen(onContinue: () -> Unit) {
    var consent by remember { mutableStateOf(Settings.anonymousDataConsent) }

    Scaffold { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.headlineMedium)
                ListItem(
                    headlineContent = { Text(stringResource(R.string.anonymous_data_consent_title)) },
                    supportingContent = { Text(stringResource(R.string.anonymous_data_consent_description)) },
                    trailingContent = { Switch(checked = consent, onCheckedChange = null) },
                    modifier = Modifier.toggleable(
                        value = consent,
                        role = Role.Switch,
                        onValueChange = { checked ->
                            consent = checked
                            Settings.anonymousDataConsent = checked
                        },
                    ),
                )
            }
            Button(onClick = onContinue, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.welcome_continue))
            }
        }
    }
}
