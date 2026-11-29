package com.greenify.reborn

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.greenify.reborn.model.ResolvedBackend
import com.greenify.reborn.ui.GreenifyViewModel
import com.greenify.reborn.ui.components.AnimatedLogoSplashOverlay
import com.greenify.reborn.ui.components.AppIconCache
import com.greenify.reborn.ui.components.FlowyBottomSheet
import com.greenify.reborn.ui.droidspaces.DroidSpacesShell
import com.greenify.reborn.ui.home.AppDetailSheet
import com.greenify.reborn.ui.home.BatchAdjustmentsSheet
import com.greenify.reborn.ui.settings.RawLogsSheet
import com.greenify.reborn.ui.settings.SettingsScreen
import com.greenify.reborn.ui.theme.GreenifyRebornTheme
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

class MainActivity : ComponentActivity() {

    private val viewModel: GreenifyViewModel by viewModels()

    private val shizukuBinderReceivedListener = Shizuku.OnBinderReceivedListener {
        viewModel.refreshAll()
    }

    private val shizukuBinderDeadListener = Shizuku.OnBinderDeadListener {
        viewModel.refreshAll()
    }

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == GreenifyViewModel.SHIZUKU_REQUEST_CODE) {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                viewModel.emitMessage("Shizuku permission granted.")
            } else {
                viewModel.emitMessage("Shizuku permission denied.")
            }
            viewModel.refreshAll()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        window.isStatusBarContrastEnforced = false
        window.isNavigationBarContrastEnforced = false
        runCatching { Shizuku.addBinderReceivedListenerSticky(shizukuBinderReceivedListener) }
        runCatching { Shizuku.addBinderDeadListener(shizukuBinderDeadListener) }
        runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermissionListener) }

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val darkTheme = state.settings.themeMode.resolveDarkTheme(isSystemInDarkTheme())
            LaunchedEffect(state.settings.forceMaxRefreshRate) {
                applyDisplayRefreshRate(state.settings.forceMaxRefreshRate)
            }
            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT,
                        )
                    },
                )
                window.isStatusBarContrastEnforced = false
                window.isNavigationBarContrastEnforced = false
                onDispose {}
            }
            GreenifyRebornTheme(
                themeMode = state.settings.themeMode,
                dynamicColor = state.settings.dynamicColor,
            ) {
                var showSplash by rememberSaveable { mutableStateOf(true) }
                Box(modifier = Modifier.fillMaxSize()) {
                    GreenifyReaShell(
                        viewModel = viewModel,
                        darkTheme = darkTheme,
                        onOpenAppInfo = { pkg -> openSystemAppInfo(pkg) },
                        onOpenUsageAccess = { openUsageAccessSettings() },
                        onOpenShizukuApp = { openShizukuApp() },
                    )
                    if (showSplash) {
                        AnimatedLogoSplashOverlay(
                            onFinished = { showSplash = false },
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyDisplayRefreshRate(viewModel.uiState.value.settings.forceMaxRefreshRate)
        viewModel.refreshAll(force = false)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        AppIconCache.trim(level)
    }

    private fun applyDisplayRefreshRate(forceMax: Boolean) {
        runCatching {
            val currentDisplay = display ?: return
            val currentMode = currentDisplay.mode
            val attrs = window.attributes
            if (forceMax) {
                val bestMode = currentDisplay.supportedModes
                    .filter {
                        it.physicalWidth == currentMode.physicalWidth &&
                            it.physicalHeight == currentMode.physicalHeight
                    }
                    .maxByOrNull { it.refreshRate }
                    ?: currentDisplay.supportedModes.maxByOrNull { it.refreshRate }
                if (bestMode != null) {
                    attrs.preferredDisplayModeId = bestMode.modeId
                    attrs.preferredRefreshRate = bestMode.refreshRate
                }
            } else {
                attrs.preferredDisplayModeId = 0
                attrs.preferredRefreshRate = 0f
            }
            window.attributes = attrs
        }
    }

    override fun onDestroy() {
        runCatching { Shizuku.removeBinderReceivedListener(shizukuBinderReceivedListener) }
        runCatching { Shizuku.removeBinderDeadListener(shizukuBinderDeadListener) }
        runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener) }
        super.onDestroy()
    }

    private fun openSystemAppInfo(packageName: String) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", packageName, null)
        }
        startActivity(intent)
    }

    private fun openUsageAccessSettings() {
        runCatching {
            startActivity(
                Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).apply {
                    data = Uri.fromParts("package", packageName, null)
                },
            )
        }.recoverCatching {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        }.onFailure {
            viewModel.emitMessage("Unable to open Usage Access settings.")
        }
    }

    private fun openShizukuApp() {
        val launchIntent = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
        if (launchIntent != null) {
            startActivity(launchIntent)
        } else {
            viewModel.emitMessage("Shizuku app is not installed.")
        }
    }
}

@Composable
private fun GreenifyReaShell(
    viewModel: GreenifyViewModel,
    darkTheme: Boolean,
    onOpenAppInfo: (String) -> Unit,
    onOpenUsageAccess: () -> Unit,
    onOpenShizukuApp: () -> Unit,
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val logs by viewModel.logs.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val context = androidx.compose.ui.platform.LocalContext.current

    var inspectedPackage by remember { mutableStateOf<String?>(null) }
    var showBatchSheet by remember { mutableStateOf(false) }
    var showLogsSheet by remember { mutableStateOf(false) }
    val hasPrivilegedBackend = state.environment.resolvedBackend != ResolvedBackend.NON_ROOT
    val selectedApps = remember(state.allApps, state.selectedPackages) {
        state.allApps.filter { it.packageName in state.selectedPackages }
    }

    LaunchedEffect(inspectedPackage) {
        inspectedPackage?.let { viewModel.loadAppDetails(it) }
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        viewModel.emitMessage(
            if (granted) "Notification permission granted." else "Notification permission denied.",
        )
        viewModel.refreshAll()
    }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { stream ->
                    stream.write(viewModel.exportBackupJson().toByteArray(Charsets.UTF_8))
                }
            }.onSuccess {
                viewModel.emitMessage("Backup exported.")
            }.onFailure {
                viewModel.emitMessage("Export failed: ${it.message}")
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    stream.bufferedReader().readText()
                }.orEmpty()
            }.onSuccess { raw ->
                viewModel.importBackupJson(raw)
            }.onFailure {
                viewModel.emitMessage("Unable to read backup: ${it.message}")
            }
        }
    }

    LaunchedEffect(Unit) {
        viewModel.events.collect { message ->
            snackbarHostState.currentSnackbarData?.dismiss()
            launch {
                snackbarHostState.showSnackbar(message)
            }
        }
    }

    // No FloatingActionButton anywhere per UX requirement
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
    ) { innerPadding ->
        val contentModifier = Modifier.padding(bottom = innerPadding.calculateBottomPadding() * 0f)
        Box(modifier = Modifier.fillMaxSize()) {
            DroidSpacesShell(
                state = state,
                logs = logs,
                darkTheme = darkTheme,
                useDroidSpacesBar = state.settings.droidSpacesUi,
                isSheetOpen = inspectedPackage != null || showBatchSheet || showLogsSheet,
                onRefresh = { userTriggered -> viewModel.refreshAll(userTriggered = userTriggered) },
                onRefreshAwakeIndicators = viewModel::refreshAwakeIndicators,
                onQueryChange = viewModel::updateHomeQuery,
                onToggleFilter = viewModel::toggleFilter,
                onSelectSortOrder = viewModel::setSortOrder,
                onEnterBatchMode = viewModel::enterBatchMode,
                onExitBatchMode = viewModel::exitBatchMode,
                onToggleBatchSelection = viewModel::toggleBatchSelection,
                onToggleSelectAllFiltered = viewModel::toggleSelectAllFiltered,
                onHibernatePackages = viewModel::hibernatePackages,
                onInspectPackage = { pkg -> inspectedPackage = pkg },
                onOpenBatchSheet = { showBatchSheet = true },
                onRequestShizuku = viewModel::requestShizukuPermission,
                onOpenShizukuApp = onOpenShizukuApp,
                onOpenLogsSheet = { showLogsSheet = true },
                onHardenedNapChange = viewModel::setHardenedNapEnabled,
                onPlayStorePresetChange = viewModel::setPlayStoreFreezePreset,
                onWakePlayStore = viewModel::wakeAndLaunchPlayStore,
                onOnePlusCameraPresetChange = viewModel::setOnePlusCameraPreset,
                onEmitMessage = viewModel::emitMessage,
                settingsContent = { topPad, bottomPad ->
                    SettingsScreen(
                        state = state,
                        logs = logs,
                        onOpenLogsSheet = { showLogsSheet = true },
                        onSelectWorkingMode = viewModel::setWorkingMode,
                        onShallowChange = viewModel::setShallowHibernation,
                        onHardenedNapChange = viewModel::setHardenedNapEnabled,
                        onPlayStorePresetChange = viewModel::setPlayStoreFreezePreset,
                        onWakePlayStore = viewModel::wakeAndLaunchPlayStore,
                        onOnePlusCameraPresetChange = viewModel::setOnePlusCameraPreset,
                        onTargetBucketChange = viewModel::setDefaultTargetBucket,
                        onExcludeRecentsChange = viewModel::setExcludeRecentsApps,
                        onProtectAudioChange = viewModel::setProtectActiveAudioApps,
                        onFinerMediaChange = viewModel::setFinerMediaPlaybackDetection,
                        onExcludeForegroundChange = viewModel::setExcludeForegroundApp,
                        onIgnoreBackgroundFreeChange = viewModel::setIgnoreBackgroundFree,
                        onIncludeSystemAppsChange = viewModel::setIncludeSystemApps,
                        onWakeupTrackerChange = viewModel::setWakeupTrackerEnabled,
                        onEnhancedWakeupSourcesChange = viewModel::setEnhancedWakeupSources,
                        onAutoHibernationChange = viewModel::setAutoHibernation,
                        onAutoIntervalChange = viewModel::setAutoHibernationInterval,
                        onAutoScreenOffOnlyChange = viewModel::setAutoHibernationScreenOffOnly,
                        onAutoHibernateAllUserAppsChange = viewModel::setAutoHibernateAllUserApps,
                        onAutoCloseSwipedRecentsChange = viewModel::setAutoCloseSwipedRecents,
                        onAutoCloseSwipedOnlyMarkedChange = viewModel::setAutoCloseSwipedOnlyMarked,
                        onQuickActionNotifChange = viewModel::setQuickActionNotificationEnabled,
                        onGeekExtrasChange = viewModel::setGeekExtrasEnabled,
                        onSelectThemeMode = viewModel::setThemeMode,
                        onDynamicColorChange = viewModel::setDynamicColor,
                        onMenuBarTintChange = viewModel::setMenuBarTint,
                        onDroidSpacesUiChange = viewModel::setDroidSpacesUi,
                        onForceMaxRefreshRateChange = viewModel::setForceMaxRefreshRate,
                        onDisableScrollBounceChange = viewModel::setDisableScrollBounce,
                        onLiquidGlassBottomBarChange = viewModel::setLiquidGlassBottomBar,
                        onRequestShizuku = viewModel::requestShizukuPermission,
                        onOpenShizukuApp = onOpenShizukuApp,
                        onRequestRoot = viewModel::requestRootPermission,
                        onOpenUsageAccessSettings = onOpenUsageAccess,
                        onRequestNotifications = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                        onExportJson = { exportLauncher.launch("greenify-rea-backup.json") },
                        onImportJson = { importLauncher.launch(arrayOf("application/json", "*/*")) },
                        onBottomBarCollapsedChange = {},
                        topContentPadding = topPad,
                        bottomContentPadding = bottomPad,
                        showTitleHeader = false,
                        modifier = contentModifier,
                    )
                },
                modifier = Modifier.fillMaxSize(),
            )

            // In-window flowy bottom sheets running at native refresh rate with transparent nav bar
            val inspectedAppTarget = remember(inspectedPackage, state.allApps) {
                inspectedPackage?.let { pkg -> state.allApps.find { it.packageName == pkg } }
            }
            FlowyBottomSheet(
                targetState = inspectedAppTarget,
                onDismissRequest = { inspectedPackage = null },
            ) { currentApp ->
                val appDetails by viewModel.appDetailsState.collectAsStateWithLifecycle()
                AppDetailSheet(
                    app = currentApp,
                    components = appDetails.components,
                    appOpsState = appDetails.appOps,
                    standbyBlockers = appDetails.standbyBlockers,
                    isLoadingDetails = appDetails.isLoading,
                    hasPrivilegedBackend = hasPrivilegedBackend,
                    geekExtrasEnabled = state.settings.geekExtrasEnabled,
                    playStorePresetEnabled = state.settings.playStoreFreezePreset,
                    onePlusCameraPresetEnabled = state.settings.onePlusCameraPreset,
                    onTogglePlayStorePreset = viewModel::setPlayStoreFreezePreset,
                    onWakePlayStore = viewModel::wakeAndLaunchPlayStore,
                    onToggleOnePlusCameraPreset = viewModel::setOnePlusCameraPreset,
                    onResetPolicy = { viewModel.resetAppPolicy(currentApp.packageName) },
                    onHibernate = { ignoreProtection ->
                        viewModel.hibernatePackages(listOf(currentApp.packageName), ignoreProtection)
                        inspectedPackage = null
                    },
                    onUpdatePolicy = { transform -> viewModel.updateAppPolicy(currentApp.packageName, transform) },
                    onSetStandbyBucket = { bucket ->
                        viewModel.applyStandbyBucket(listOf(currentApp.packageName), bucket)
                    },
                    onSetAppOp = { op, blocked ->
                        viewModel.applyAppOp(listOf(currentApp.packageName), op, blocked, currentApp.packageName)
                    },
                    onToggleComponent = { comp, enable ->
                        viewModel.toggleComponent(currentApp.packageName, comp.className, enable)
                    },
                    onBulkToggleComponents = { comps, enable ->
                        viewModel.bulkToggleInspectedComponents(currentApp.packageName, comps, enable)
                    },
                    onClearWakeupLogs = { viewModel.clearWakeupLogsForPackage(currentApp.packageName) },
                    onOpenAppInfo = { onOpenAppInfo(currentApp.packageName) },
                    onEmitMessage = viewModel::emitMessage,
                )
            }

            FlowyBottomSheet(
                targetState = if (showBatchSheet) selectedApps.takeIf { it.isNotEmpty() } else null,
                onDismissRequest = { showBatchSheet = false },
            ) { batchApps ->
                val selectedPkgList = batchApps.map { it.packageName }
                BatchAdjustmentsSheet(
                    selectedApps = batchApps,
                    hasPrivilegedBackend = hasPrivilegedBackend,
                    onHibernateSelected = { ignoreProtection ->
                        viewModel.hibernatePackages(selectedPkgList, ignoreProtection)
                        showBatchSheet = false
                    },
                    onUpdateBatchPolicy = { transform -> viewModel.updateBatchPolicy(selectedPkgList, transform) },
                    onSetBatchStandbyBucket = { bucket -> viewModel.applyStandbyBucket(selectedPkgList, bucket) },
                    onSetBatchAppOp = { op, blocked -> viewModel.applyAppOp(selectedPkgList, op, blocked, null) },
                    onBatchCutOffCategories = { categories, enable ->
                        viewModel.batchCutOffWakeupCategories(selectedPkgList, categories, enable)
                    },
                    onEmitMessage = viewModel::emitMessage,
                )
            }

            FlowyBottomSheet(
                targetState = if (showLogsSheet) Unit else null,
                onDismissRequest = { showLogsSheet = false },
            ) {
                RawLogsSheet(
                    logs = logs,
                    formatRawDump = viewModel::formatAllRawLogs,
                    onClearLogs = viewModel::clearLogs,
                    onCopied = viewModel::emitMessage,
                )
            }

            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .padding(bottom = 80.dp),
            ) { data ->
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f),
                    ),
                    shadowElevation = 6.dp,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                        Text(
                            text = data.visuals.message,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}
