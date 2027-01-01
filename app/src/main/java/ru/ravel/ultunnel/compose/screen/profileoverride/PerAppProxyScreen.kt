package ru.ravel.ultunnel.compose.screen.profileoverride

import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.BadParcelableException
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import ru.ravel.ultunnel.Application
import ru.ravel.ultunnel.R
import ru.ravel.ultunnel.compose.base.UiEvent
import ru.ravel.ultunnel.compose.base.rememberApplyServiceChangeNotifier
import ru.ravel.ultunnel.compose.shared.AppSelectionCard
import ru.ravel.ultunnel.compose.shared.PackageCache
import ru.ravel.ultunnel.compose.shared.SortMode
import ru.ravel.ultunnel.compose.shared.buildDisplayPackages
import ru.ravel.ultunnel.compose.shared.loadPackageCaches
import ru.ravel.ultunnel.compose.shared.rememberAppIconCache
import ru.ravel.ultunnel.compose.topbar.LocalScaffoldPadding
import ru.ravel.ultunnel.compose.topbar.OverrideTopBar
import ru.ravel.ultunnel.constant.Status
import ru.ravel.ultunnel.database.Settings
import ru.ravel.ultunnel.ktx.clipboardText
import ru.ravel.ultunnel.vendor.PackageQueryManager
import ru.ravel.ultunnel.vendor.PrivilegedAccessRequiredException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

private data class LoadResult(val proxyMode: Int, val packages: List<PackageCache>, val selectedUids: Set<Int>)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PerAppProxyScreen(
    onBack: () -> Unit,
    serviceStatus: Status = Status.Stopped,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val coroutineScope = rememberCoroutineScope()
    val notifyApplyChange = rememberApplyServiceChangeNotifier(serviceStatus)

    var proxyMode by remember { mutableStateOf(Settings.perAppProxyMode) }
    var packages by remember { mutableStateOf<List<PackageCache>>(emptyList()) }
    var displayPackages by remember { mutableStateOf<List<PackageCache>>(emptyList()) }
    var currentPackages by remember { mutableStateOf<List<PackageCache>>(emptyList()) }
    var selectedUids by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var isLoading by remember { mutableStateOf(true) }

    var isSearchActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }

    // VpnService фильтрует по UID, поэтому сохраняем все пакеты с выбранными UID (shared UID),
    // а не только первый найденный.
    fun buildPackageList(newUids: Set<Int>): Set<String> = packages
        .filter { it.uid in newUids }
        .map { it.packageName }
        .toSet()

    fun updateCurrentPackages(filterQuery: String) {
        currentPackages =
            if (filterQuery.isEmpty()) {
                displayPackages
            } else {
                displayPackages.filter {
                    it.applicationLabel.contains(filterQuery, ignoreCase = true) ||
                        it.packageName.contains(filterQuery, ignoreCase = true) ||
                        it.uid.toString().contains(filterQuery)
                }
            }
    }

    fun applyFilter() {
        displayPackages =
            buildDisplayPackages(
                packages = packages,
                selectedUids = selectedUids,
                selectedFirst = true,
                hideSystemApps = false,
                hideOfflineApps = true,
                hideDisabledApps = true,
                sortMode = SortMode.NAME,
                sortReverse = false,
            )
        updateCurrentPackages(searchQuery)
    }

    fun saveSelectedApplications(newUids: Set<Int>) {
        coroutineScope.launch {
            withContext(Dispatchers.IO) {
                // Record the mode before saving a list so the legacy fallback is used only for old data.
                Settings.perAppProxyMode = proxyMode
                Settings.perAppProxyList = buildPackageList(newUids)
            }
            notifyApplyChange(UiEvent.ApplyServiceChange.Mode.Reload)
        }
    }

    fun toggleSelection(packageCache: PackageCache, selected: Boolean) {
        val newSelected =
            if (selected) {
                selectedUids + packageCache.uid
            } else {
                selectedUids - packageCache.uid
            }
        if (newSelected == selectedUids) return
        selectedUids = newSelected
        saveSelectedApplications(newSelected)
    }

    LaunchedEffect(Unit) {
        isLoading = true
        val packageManagerFlags =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                PackageManager.GET_PERMISSIONS or PackageManager.MATCH_UNINSTALLED_PACKAGES
            } else {
                @Suppress("DEPRECATION")
                PackageManager.GET_PERMISSIONS or PackageManager.GET_UNINSTALLED_PACKAGES
            }
        var loadError: String? = null
        val loadResult =
            withContext(Dispatchers.IO) {
                try {
                    val installedPackages =
                        PackageQueryManager.getInstalledPackages(packageManagerFlags)
                            .filter { it.packageName != context.packageName }
                    val packageCaches = loadPackageCaches(context.packageManager, installedPackages)
                    val selectedPackageNames = Settings.perAppProxyList.toMutableSet()
                    val selectedUidSet =
                        packageCaches.mapNotNull { packageCache ->
                            if (selectedPackageNames.contains(packageCache.packageName)) {
                                packageCache.uid
                            } else {
                                null
                            }
                        }.toSet()
                    LoadResult(Settings.perAppProxyMode, packageCaches, selectedUidSet)
                } catch (_: PrivilegedAccessRequiredException) {
                    loadError = context.getString(R.string.privileged_access_required)
                    null
                } catch (e: BadParcelableException) {
                    loadError = e.message
                    null
                }
            }
        if (loadResult == null) {
            Toast.makeText(
                context,
                loadError,
                Toast.LENGTH_LONG,
            ).show()
            onBack()
            return@LaunchedEffect
        }
        proxyMode = loadResult.proxyMode
        packages = loadResult.packages
        selectedUids = loadResult.selectedUids
        applyFilter()
        isLoading = false
    }

    OverrideTopBar {
        TopAppBar(
            title = { Text(stringResource(R.string.per_app_proxy)) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.content_description_back),
                    )
                }
            },
            actions = {
                IconButton(
                    onClick = {
                        isSearchActive = !isSearchActive
                        if (!isSearchActive) {
                            searchQuery = ""
                            updateCurrentPackages("")
                            focusManager.clearFocus()
                        }
                    },
                ) {
                    Icon(
                        imageVector = if (isSearchActive) Icons.Default.Close else Icons.Default.Search,
                        contentDescription = stringResource(R.string.search),
                    )
                }
            },
            colors =
            TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.surface,
                titleContentColor = MaterialTheme.colorScheme.onSurface,
            ),
        )
    }

    val scaffoldPadding = LocalScaffoldPadding.current
    val iconCache = rememberAppIconCache()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.surface)
            .padding(scaffoldPadding),
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
        ) {
            Text(
                text =
                if (proxyMode == Settings.PER_APP_PROXY_INCLUDE) {
                    stringResource(R.string.per_app_proxy_mode_include_description)
                } else {
                    stringResource(R.string.per_app_proxy_mode_exclude_description)
                },
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        AnimatedVisibility(
            visible = isSearchActive,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
        ) {
            val focusRequester = remember { FocusRequester() }

            LaunchedEffect(isSearchActive) {
                if (isSearchActive) {
                    focusRequester.requestFocus()
                }
            }

            OutlinedTextField(
                value = searchQuery,
                onValueChange = {
                    searchQuery = it
                    updateCurrentPackages(it)
                },
                modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .focusRequester(focusRequester),
                placeholder = { Text(stringResource(R.string.search)) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = stringResource(R.string.search),
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = {
                            searchQuery = ""
                            updateCurrentPackages("")
                            focusManager.clearFocus()
                        }) {
                            Icon(
                                imageVector = Icons.Default.Clear,
                                contentDescription = stringResource(R.string.content_description_clear_search),
                            )
                        }
                    }
                },
                singleLine = true,
            )
        }

        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding =
                androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 16.dp,
                    vertical = 12.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(currentPackages, key = { it.packageName }) { packageCache ->
                    AppSelectionCard(
                        packageCache = packageCache,
                        iconCache = iconCache,
                        selected = selectedUids.contains(packageCache.uid),
                        onToggle = { selected -> toggleSelection(packageCache, selected) },
                        onCopyLabel = { clipboardText = packageCache.applicationLabel },
                        onCopyPackage = { clipboardText = packageCache.packageName },
                        onCopyUid = { clipboardText = packageCache.uid.toString() },
                    )
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = isLoading,
                enter = fadeIn(),
                exit = fadeOut(),
            ) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

object PerAppProxyScanner {
    private val skipPrefixList =
        listOf(
            "com.google",
            "com.android.chrome",
            "com.android.vending",
            "com.microsoft",
            "com.apple",
            "com.zhiliaoapp.musically", // Banned by China
            "com.android.providers.downloads",
        )

    private val chinaAppPrefixList =
        listOf(
            "com.tencent",
            "com.alibaba",
            "com.umeng",
            "com.qihoo",
            "com.ali",
            "com.alipay",
            "com.amap",
            "com.sina",
            "com.weibo",
            "com.vivo",
            "com.xiaomi",
            "com.huawei",
            "com.taobao",
            "com.secneo",
            "s.h.e.l.l",
            "com.stub",
            "com.kiwisec",
            "com.secshell",
            "com.wrapper",
            "cn.securitystack",
            "com.mogosec",
            "com.secoen",
            "com.netease",
            "com.mx",
            "com.qq.e",
            "com.baidu",
            "com.bytedance",
            "com.bugly",
            "com.miui",
            "com.oppo",
            "com.coloros",
            "com.iqoo",
            "com.meizu",
            "com.gionee",
            "cn.nubia",
            "com.oplus",
            "andes.oplus",
            "com.unionpay",
            "cn.wps",
        )

    private val chinaAppRegex by lazy {
        ("(" + chinaAppPrefixList.joinToString("|").replace(".", "\\.") + ").*").toRegex()
    }

    suspend fun scanAllChinaApps(): Set<String> = withContext(Dispatchers.Default) {
        val packageManagerFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            PackageManager.MATCH_UNINSTALLED_PACKAGES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_UNINSTALLED_PACKAGES
        }
        val installedPackages = PackageQueryManager.getInstalledPackages(packageManagerFlags)
        val chinaApps = mutableSetOf<String>()
        installedPackages.map { packageInfo ->
            async {
                if (scanChinaPackage(packageInfo)) {
                    synchronized(chinaApps) {
                        chinaApps.add(packageInfo.packageName)
                    }
                }
            }
        }.awaitAll()
        chinaApps.toSet()
    }

    fun scanChinaPackage(packageInfo: PackageInfo): Boolean {
        val packageName = packageInfo.packageName
        if (packageName == Application.application.packageName) return false
        skipPrefixList.forEach {
            if (packageName == it || packageName.startsWith("$it.")) return false
        }

        if (packageName.matches(chinaAppRegex)) {
            Log.d("PerAppProxyScanner", "Match package name: $packageName")
            return true
        }
        try {
            val appInfo = packageInfo.applicationInfo ?: return false
            val componentFlags = PackageManager.GET_ACTIVITIES or PackageManager.GET_SERVICES or
                PackageManager.GET_RECEIVERS or PackageManager.GET_PROVIDERS
            val archivePath = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                !appInfo.splitPublicSourceDirs.isNullOrEmpty()
            ) {
                File(appInfo.publicSourceDir).parent
            } else {
                appInfo.publicSourceDir
            }
            val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Application.packageManager.getPackageArchiveInfo(
                    archivePath,
                    PackageManager.PackageInfoFlags.of(componentFlags.toLong()),
                )
            } else {
                @Suppress("DEPRECATION")
                Application.packageManager.getPackageArchiveInfo(archivePath, componentFlags)
            }
            archiveInfo?.services?.forEach {
                if (it.name.matches(chinaAppRegex)) {
                    Log.d("PerAppProxyScanner", "Match service ${it.name} in $packageName")
                    return true
                }
            }
            archiveInfo?.activities?.forEach {
                if (it.name.matches(chinaAppRegex)) {
                    Log.d("PerAppProxyScanner", "Match activity ${it.name} in $packageName")
                    return true
                }
            }
            archiveInfo?.receivers?.forEach {
                if (it.name.matches(chinaAppRegex)) {
                    Log.d("PerAppProxyScanner", "Match receiver ${it.name} in $packageName")
                    return true
                }
            }
            archiveInfo?.providers?.forEach {
                if (it.name.matches(chinaAppRegex)) {
                    Log.d("PerAppProxyScanner", "Match provider ${it.name} in $packageName")
                    return true
                }
            }
            ZipFile(File(appInfo.publicSourceDir)).use {
                for (packageEntry in it.entries()) {
                    if (packageEntry.name.startsWith("firebase-")) return false
                }
                for (packageEntry in it.entries()) {
                    if (!(
                            packageEntry.name.startsWith("classes") &&
                                packageEntry.name.endsWith(".dex")
                            )
                    ) {
                        continue
                    }
                    if (packageEntry.size > 15000000) {
                        Log.d(
                            "PerAppProxyScanner",
                            "Confirm $packageName due to large dex file",
                        )
                        return true
                    }
                    val input = it.getInputStream(packageEntry).buffered()
                    val dexFile =
                        try {
                            DexBackedDexFile.fromInputStream(null, input)
                        } catch (e: Exception) {
                            Log.e("PerAppProxyScanner", "Error reading dex file", e)
                            return false
                        }
                    for (clazz in dexFile.classes) {
                        val clazzName =
                            clazz.type.substring(1, clazz.type.length - 1).replace("/", ".")
                                .replace("$", ".")
                        if (clazzName.matches(chinaAppRegex)) {
                            Log.d("PerAppProxyScanner", "Match $clazzName in $packageName")
                            return true
                        }
                    }
                }
            }
        } catch (e: Exception) {
            Log.e("PerAppProxyScanner", "Error scanning package $packageName", e)
        }
        return false
    }
}
