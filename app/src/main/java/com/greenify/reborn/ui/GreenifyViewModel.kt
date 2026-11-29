package com.greenify.reborn.ui

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.greenify.reborn.data.AppLogStore
import com.greenify.reborn.data.AppPreferences
import com.greenify.reborn.data.DeviceAppRepository
import com.greenify.reborn.data.UserSettingsState
import com.greenify.reborn.engine.AutoHibernationScheduler
import com.greenify.reborn.engine.HibernationEngine
import com.greenify.reborn.engine.RecentsSwipeMonitorService
import com.greenify.reborn.ui.components.AppIconCache
import com.greenify.reborn.model.AppComponentInfo
import com.greenify.reborn.model.AppEntry
import com.greenify.reborn.model.AppFilterChip
import com.greenify.reborn.model.AppOpRestriction
import com.greenify.reborn.model.AppSortOrder
import com.greenify.reborn.model.AppWakeupSummary
import com.greenify.reborn.model.DevicePresets
import com.greenify.reborn.model.EngineLogEntry
import com.greenify.reborn.model.EnvironmentStatus
import com.greenify.reborn.model.HibernationStrategy
import com.greenify.reborn.model.LiveRuntimeSignals
import com.greenify.reborn.model.PerAppPolicy
import com.greenify.reborn.model.RecentsProtection
import com.greenify.reborn.model.ResolvedBackend
import com.greenify.reborn.model.StandbyBlocker
import com.greenify.reborn.model.StandbyBucket
import com.greenify.reborn.model.SwipeCloseMode
import com.greenify.reborn.model.ThemeMode
import com.greenify.reborn.model.WakeupCategory
import com.greenify.reborn.model.WorkingMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

@Immutable
data class MainUiState(
    val settings: UserSettingsState = UserSettingsState(),
    val environment: EnvironmentStatus = EnvironmentStatus(
        shizukuInstalled = false,
        shizukuRunning = false,
        shizukuPermissionGranted = false,
        rootAvailable = false,
        rootBinaryDetected = false,
        usageAccessGranted = false,
        notificationsGranted = true,
        resolvedBackend = ResolvedBackend.NON_ROOT,
    ),
    val allApps: List<AppEntry> = emptyList(),
    val isLoadingApps: Boolean = true,
    val hasInspectedEnvironment: Boolean = false,
    val isRefreshing: Boolean = false,
    val isHibernating: Boolean = false,
    val homeQuery: String = "",
    val activeFilters: Set<AppFilterChip> = setOf(AppFilterChip.USER, AppFilterChip.AWAKE),
    val sortOrder: AppSortOrder = AppSortOrder.AWAKE_FIRST,
    val isBatchMode: Boolean = false,
    val selectedPackages: Set<String> = emptySet(),
) {
    val awakeCount: Int
        get() = filteredApps.count { !it.isStopped }

    val nappingCount: Int
        get() = filteredApps.count { it.isStopped }

    val filteredApps: List<AppEntry>
        get() = filterApps(allApps, activeFilters, homeQuery, sortOrder)

    companion object {
        fun filterApps(
            apps: List<AppEntry>,
            activeFilters: Set<AppFilterChip>,
            query: String,
            sortOrder: AppSortOrder = AppSortOrder.AWAKE_FIRST,
        ): List<AppEntry> {
            val q = query.trim()
            val requireCollected = AppFilterChip.COLLECTED in activeFilters
            val hasUser = AppFilterChip.USER in activeFilters
            val hasSystem = AppFilterChip.SYSTEM in activeFilters
            val hasAwake = AppFilterChip.AWAKE in activeFilters
            val hasNapping = AppFilterChip.NAPPING in activeFilters
            val requireRecents = AppFilterChip.IN_RECENTS in activeFilters
            val requireWakeups = AppFilterChip.WAKEUPS in activeFilters
            val requireConfigured = AppFilterChip.CONFIGURED in activeFilters

            val filtered = apps.filter { app ->
                val matchesCollected = !requireCollected || app.policy.isCollected
                val matchesOrigin = if (hasUser || hasSystem) {
                    (hasUser && !app.isSystemApp) || (hasSystem && app.isSystemApp)
                } else {
                    true
                }
                val matchesState = if (hasAwake || hasNapping) {
                    (hasAwake && !app.isStopped) || (hasNapping && app.isStopped)
                } else {
                    true
                }
                val matchesRecents = !requireRecents || (app.inRecents || app.isPlayingAudio)
                val matchesWakeups = !requireWakeups || app.wakeupSummary.totalCount > 0
                val matchesConfigured = !requireConfigured || !app.policy.isDefault
                val matchesQuery = q.isEmpty() ||
                    app.label.contains(q, ignoreCase = true) ||
                    app.packageName.contains(q, ignoreCase = true)

                matchesCollected &&
                    matchesOrigin &&
                    matchesState &&
                    matchesRecents &&
                    matchesWakeups &&
                    matchesConfigured &&
                    matchesQuery
            }

            return when (sortOrder) {
                AppSortOrder.AWAKE_FIRST -> filtered.sortedWith(
                    compareByDescending<AppEntry> { it.inRecents }
                        .thenBy { it.isStopped }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label },
                )
                AppSortOrder.NAME_ASC -> filtered.sortedWith(
                    compareBy(String.CASE_INSENSITIVE_ORDER) { it.label },
                )
                AppSortOrder.MOST_WAKEUPS -> filtered.sortedWith(
                    compareByDescending<AppEntry> { it.wakeupSummary.totalCount }
                        .thenByDescending { it.wakeupSummary.lastWakeupAt ?: 0L }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label },
                )
                AppSortOrder.RECENTLY_NAPPED -> filtered.sortedWith(
                    compareByDescending<AppEntry> { it.lastNappedAt ?: 0L }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.label },
                )
            }
        }

        fun computeFilterCounts(
            apps: List<AppEntry>,
            activeFilters: Set<AppFilterChip>,
            query: String,
        ): Map<AppFilterChip, Int> {
            val q = query.trim()
            val requireCollected = AppFilterChip.COLLECTED in activeFilters
            val hasUser = AppFilterChip.USER in activeFilters
            val hasSystem = AppFilterChip.SYSTEM in activeFilters

            var collected = 0
            var user = 0
            var system = 0
            var awake = 0
            var napping = 0
            var inRecents = 0
            var wakeups = 0
            var configured = 0

            for (app in apps) {
                if (q.isNotEmpty() &&
                    !app.label.contains(q, ignoreCase = true) &&
                    !app.packageName.contains(q, ignoreCase = true)
                ) {
                    continue
                }
                if (app.policy.isCollected) collected++
                if (!requireCollected || app.policy.isCollected) {
                    if (!app.isSystemApp) user++ else system++
                }
                val matchesCollected = !requireCollected || app.policy.isCollected
                val matchesOrigin = if (hasUser || hasSystem) {
                    (hasUser && !app.isSystemApp) || (hasSystem && app.isSystemApp)
                } else {
                    true
                }
                if (matchesCollected && matchesOrigin) {
                    if (!app.isStopped) awake++ else napping++
                    if (app.inRecents || app.isPlayingAudio) inRecents++
                    if (app.wakeupSummary.totalCount > 0) wakeups++
                    if (!app.policy.isDefault) configured++
                }
            }

            return mapOf(
                AppFilterChip.COLLECTED to collected,
                AppFilterChip.USER to user,
                AppFilterChip.SYSTEM to system,
                AppFilterChip.AWAKE to awake,
                AppFilterChip.NAPPING to napping,
                AppFilterChip.IN_RECENTS to inRecents,
                AppFilterChip.WAKEUPS to wakeups,
                AppFilterChip.CONFIGURED to configured,
            )
        }
    }
}

data class AppDetailsUiState(
    val components: List<AppComponentInfo> = emptyList(),
    val appOps: Map<AppOpRestriction, Boolean> = emptyMap(),
    val standbyBlockers: List<StandbyBlocker> = emptyList(),
    val isLoading: Boolean = false,
)

class GreenifyViewModel(application: Application) : AndroidViewModel(application) {

    private val preferences = AppPreferences(application)
    private val repository = DeviceAppRepository(application)
    private val engine = HibernationEngine(application, preferences, repository)
    private val logStore = AppLogStore.getInstance(application)

    private val initialSettings = preferences.state.value
    private val _uiState = MutableStateFlow(
        MainUiState(
            settings = initialSettings,
            activeFilters = initialSettings.activeFilters,
            sortOrder = initialSettings.sortOrder,
        ),
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _appDetailsState = MutableStateFlow(AppDetailsUiState())
    val appDetailsState: StateFlow<AppDetailsUiState> = _appDetailsState.asStateFlow()

    val logs: StateFlow<List<EngineLogEntry>> = logStore.logs

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 12)
    val events: SharedFlow<String> = _events.asSharedFlow()

    private data class RefreshTrigger(
        val workingMode: WorkingMode,
        val includeSystemApps: Boolean,
        val excludeRecentsApps: Boolean,
        val protectActiveAudioApps: Boolean,
        val finerMediaPlaybackDetection: Boolean,
        val excludeForegroundApp: Boolean,
        val wakeupTrackerEnabled: Boolean,
        val enhancedWakeupSources: Boolean,
        val lastNappedTimestamps: Map<String, Long>,
        val rootVerifiedPreviously: Boolean,
    )

    private var refreshJob: Job? = null
    private var awakeRefreshJob: Job? = null
    private var lastRefreshRequestAtMs: Long = 0L

    init {
        logStore.info("SYSTEM", "Greenify session initialized (mode=${preferences.state.value.workingMode.name}).")
        viewModelScope.launch {
            preferences.state.collect { settings ->
                _uiState.update { current ->
                    // Update per-app policies in memory instantaneously without triggering a full package/dumpsys rescan.
                    val syncedApps = if (current.allApps.isEmpty()) {
                        current.allApps
                    } else {
                        current.allApps.map { app ->
                            val latestPolicy = settings.perAppPolicies[app.packageName] ?: PerAppPolicy()
                            if (latestPolicy == app.policy) {
                                app
                            } else {
                                app.copy(
                                    policy = latestPolicy,
                                    wakeupSummary = if (latestPolicy.trackWakeups) app.wakeupSummary else AppWakeupSummary(),
                                )
                            }
                        }
                    }
                    current.copy(settings = settings, allApps = syncedApps)
                }
            }
        }
        viewModelScope.launch {
            preferences.state
                .map { s ->
                    RefreshTrigger(
                        workingMode = s.workingMode,
                        includeSystemApps = s.includeSystemApps,
                        excludeRecentsApps = s.excludeRecentsApps,
                        protectActiveAudioApps = s.protectActiveAudioApps,
                        finerMediaPlaybackDetection = s.finerMediaPlaybackDetection,
                        excludeForegroundApp = s.excludeForegroundApp,
                        wakeupTrackerEnabled = s.wakeupTrackerEnabled,
                        enhancedWakeupSources = s.enhancedWakeupSources,
                        lastNappedTimestamps = s.lastNappedTimestamps,
                        rootVerifiedPreviously = s.rootVerifiedPreviously,
                    )
                }
                .distinctUntilChanged()
                .collect {
                    refreshAll(force = true)
                }
        }
    }

    fun refreshAll(probeRoot: Boolean = false, userTriggered: Boolean = false, force: Boolean = true) {
        val now = System.currentTimeMillis()
        if (!force && !probeRoot && !userTriggered &&
            (refreshJob?.isActive == true || now - lastRefreshRequestAtMs < 1_000L)
        ) {
            return
        }
        lastRefreshRequestAtMs = now
        awakeRefreshJob?.cancel()
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val startedAt = System.currentTimeMillis()
            _uiState.update {
                it.copy(
                    isLoadingApps = it.allApps.isEmpty(),
                    isRefreshing = userTriggered || it.isRefreshing,
                )
            }
            val settings = preferences.state.value
            var env = repository.inspectEnvironment(
                preferredMode = settings.workingMode,
                probeRoot = probeRoot,
                previousRootVerified = settings.rootVerifiedPreviously,
            )
            // On cold startup, allow brief grace for Shizuku's sticky binder to deliver before marking degraded
            if (!_uiState.value.hasInspectedEnvironment &&
                env.resolvedBackend == ResolvedBackend.NON_ROOT &&
                env.shizukuInstalled &&
                !env.shizukuRunning &&
                (settings.workingMode == WorkingMode.AUTO || settings.workingMode == WorkingMode.SHIZUKU)
            ) {
                for (i in 0 until 6) {
                    delay(50L)
                    if (runCatching { Shizuku.pingBinder() }.getOrDefault(false)) {
                        env = repository.inspectEnvironment(
                            preferredMode = settings.workingMode,
                            probeRoot = probeRoot,
                            previousRootVerified = settings.rootVerifiedPreviously,
                        )
                        break
                    }
                }
            }
            if (env.rootAvailable && !settings.rootVerifiedPreviously) {
                preferences.setRootVerifiedPreviously(true)
            }
            // Publish resolved backend immediately so UI never flashes degraded card during package scan
            _uiState.update { current ->
                current.copy(
                    environment = env,
                    hasInspectedEnvironment = true,
                )
            }
            val includeSystem = settings.includeSystemApps ||
                AppFilterChip.SYSTEM in _uiState.value.activeFilters
            val isColdLoad = _uiState.value.allApps.isEmpty()

            if (isColdLoad) {
                // Phase 1: load installed apps immediately in parallel with dumpsys signals so cold launch never stalls.
                val signalsDeferred = async { engine.queryLiveRuntimeSignals(env.resolvedBackend) }
                val initialSnapshot = repository.loadInstalledApps(
                    perAppPolicies = settings.perAppPolicies,
                    lastNappedTimestamps = settings.lastNappedTimestamps,
                    wakeupRecords = settings.wakeupRecords,
                    includeSystemApps = includeSystem,
                    wakeupTrackerEnabled = settings.wakeupTrackerEnabled,
                    runtimeSignals = LiveRuntimeSignals(),
                )
                preferences.updateWakeupRecords(initialSnapshot.updatedWakeupRecords)

                _uiState.update { current ->
                    current.copy(
                        environment = env,
                        allApps = initialSnapshot.apps,
                        isLoadingApps = false,
                        isRefreshing = false,
                    )
                }
                prewarmVisibleIcons(initialSnapshot.apps)

                // Phase 2: merge live Recents/Audio/Foreground badges in memory once dumpsys returns.
                val liveSignals = signalsDeferred.await()
                if (liveSignals.recentsPackages.isNotEmpty() ||
                    liveSignals.activeAudioPackages.isNotEmpty() ||
                    liveSignals.foregroundPackage != null
                ) {
                    _uiState.update { current ->
                        val merged = current.allApps.map { app ->
                            val inRecents = app.packageName in liveSignals.recentsPackages
                            val isPlayingAudio = app.packageName in liveSignals.activeAudioPackages ||
                                (app.isPlayingAudio && inRecents)
                            val isFg = liveSignals.foregroundPackage?.let { it == app.packageName } ?: app.isForeground
                            if (inRecents == app.inRecents && isPlayingAudio == app.isPlayingAudio && isFg == app.isForeground) {
                                app
                            } else {
                                app.copy(
                                    inRecents = inRecents,
                                    isPlayingAudio = isPlayingAudio,
                                    isForeground = isFg,
                                )
                            }
                        }
                        current.copy(allApps = merged)
                    }
                }
            } else {
                val runtimeSignals = engine.queryLiveRuntimeSignals(env.resolvedBackend)
                val snapshot = repository.loadInstalledApps(
                    perAppPolicies = settings.perAppPolicies,
                    lastNappedTimestamps = settings.lastNappedTimestamps,
                    wakeupRecords = settings.wakeupRecords,
                    includeSystemApps = includeSystem,
                    wakeupTrackerEnabled = settings.wakeupTrackerEnabled,
                    runtimeSignals = runtimeSignals,
                )
                preferences.updateWakeupRecords(snapshot.updatedWakeupRecords)

                if (userTriggered) {
                    val elapsed = System.currentTimeMillis() - startedAt
                    if (elapsed < 380L) delay(380L - elapsed)
                }

                _uiState.update { current ->
                    val validSelected = current.selectedPackages.intersect(snapshot.apps.map { it.packageName }.toSet())
                    current.copy(
                        environment = env,
                        allApps = snapshot.apps,
                        isLoadingApps = false,
                        isRefreshing = false,
                        selectedPackages = validSelected,
                    )
                }
                prewarmVisibleIcons(snapshot.apps)
            }
        }
    }

    /** Quietly refreshes stopped/awake flags and live runtime signals without triggering the pull-to-refresh spinner. */
    fun refreshAwakeIndicators() {
        val current = _uiState.value
        if (current.isRefreshing || current.isHibernating || current.isLoadingApps || current.allApps.isEmpty()) {
            return
        }
        if (refreshJob?.isActive == true || awakeRefreshJob?.isActive == true) {
            return
        }
        awakeRefreshJob = viewModelScope.launch {
            val env = current.environment
            val (liveSignals, stoppedByPackage, anyAudioPlayingSystemWide) = coroutineScope {
                val signalsDeferred = async { engine.queryLiveRuntimeSignals(env.resolvedBackend) }
                val stoppedDeferred = async { repository.queryStoppedStates() }
                val audioActiveDeferred = async { repository.isAnyAudioPlayingSystemWide() }
                Triple(signalsDeferred.await(), stoppedDeferred.await(), audioActiveDeferred.await())
            }
            _uiState.update { latest ->
                if (latest.isRefreshing || latest.isHibernating || latest.isLoadingApps || latest.allApps.isEmpty()) {
                    return@update latest
                }
                var changed = false
                val updatedApps = latest.allApps.map { app ->
                    val isStopped = stoppedByPackage[app.packageName] ?: app.isStopped
                    val inRecents = app.packageName in liveSignals.recentsPackages
                    val isPlayingAudio = app.packageName in liveSignals.activeAudioPackages ||
                        (anyAudioPlayingSystemWide && app.isAudioApp && inRecents && !isStopped)
                    val isFg = liveSignals.foregroundPackage?.let { it == app.packageName } ?: app.isForeground
                    if (isStopped == app.isStopped &&
                        inRecents == app.inRecents &&
                        isPlayingAudio == app.isPlayingAudio &&
                        isFg == app.isForeground
                    ) {
                        app
                    } else {
                        changed = true
                        app.copy(
                            isStopped = isStopped,
                            inRecents = inRecents,
                            isPlayingAudio = isPlayingAudio,
                            isForeground = isFg,
                        )
                    }
                }
                if (!changed) latest else latest.copy(allApps = updatedApps)
            }
        }
    }

    private fun prewarmVisibleIcons(apps: List<AppEntry>) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val app = getApplication<Application>()
            val density = app.resources.displayMetrics.density
            val targetPx = (44f * density).toInt().coerceIn(72, 160)
            val initialPackages = (
                MainUiState
                    .filterApps(apps, _uiState.value.activeFilters, _uiState.value.homeQuery, _uiState.value.sortOrder)
                    .map { it.packageName } +
                    apps.asSequence().filter { !it.isSystemApp }.map { it.packageName }
                ).distinct().take(120)
            AppIconCache.prewarm(app, initialPackages, targetPx)
        }
    }

    fun updateHomeQuery(query: String) {
        _uiState.update { it.copy(homeQuery = query) }
    }

    fun toggleFilter(chip: AppFilterChip) {
        var shouldReloadSystem = false
        var preventedLast = false
        var savedNext: Set<AppFilterChip>? = null
        _uiState.update { current ->
            val next = current.activeFilters.toMutableSet()
            if (chip in next) {
                if (next.size <= 1) {
                    preventedLast = true
                    return@update current
                }
                next.remove(chip)
            } else {
                next.add(chip)
                if (chip == AppFilterChip.SYSTEM) {
                    shouldReloadSystem = true
                }
            }
            val frozen = next.toSet()
            savedNext = frozen
            current.copy(activeFilters = frozen)
        }
        savedNext?.let { preferences.setActiveFilters(it) }
        if (preventedLast) {
            _events.tryEmit("At least one filter must stay active.")
        } else if (shouldReloadSystem) {
            refreshAll()
        }
    }

    // --- Batch selector mode ---

    fun enterBatchMode(initialPackage: String? = null) {
        _uiState.update { current ->
            val selected = if (initialPackage != null) {
                current.selectedPackages + initialPackage
            } else {
                current.selectedPackages
            }
            current.copy(isBatchMode = true, selectedPackages = selected)
        }
    }

    fun exitBatchMode() {
        _uiState.update { it.copy(isBatchMode = false, selectedPackages = emptySet()) }
    }

    fun toggleBatchSelection(packageName: String) {
        _uiState.update { current ->
            val next = current.selectedPackages.toMutableSet()
            if (!next.add(packageName)) next.remove(packageName)
            current.copy(selectedPackages = next)
        }
    }

    fun toggleSelectAllFiltered() {
        _uiState.update { current ->
            if (!current.isBatchMode) return@update current
            val filteredPkgs = current.filteredApps.map { it.packageName }.toSet()
            val allSelected = filteredPkgs.isNotEmpty() && filteredPkgs.all { it in current.selectedPackages }
            val next = if (allSelected) {
                current.selectedPackages - filteredPkgs
            } else {
                current.selectedPackages + filteredPkgs
            }
            current.copy(selectedPackages = next)
        }
    }

    // --- Per-app & batch hibernation + adjustments ---

    private var loadDetailsJob: Job? = null

    fun loadAppDetails(packageName: String) {
        loadDetailsJob?.cancel()
        loadDetailsJob = viewModelScope.launch {
            val startedAtMs = SystemClock.elapsedRealtime()
            _appDetailsState.update { current ->
                if (current.isLoading &&
                    current.components.isEmpty() &&
                    current.appOps.isEmpty()
                ) {
                    current
                } else {
                    AppDetailsUiState(isLoading = true)
                }
            }
            coroutineScope {
                val appEntry = _uiState.value.allApps.find { it.packageName == packageName }
                val shouldCheckBlockers = appEntry != null &&
                    appEntry.policy.targetBucket != null &&
                    appEntry.policy.targetBucket != appEntry.standbyBucket
                val componentsDeferred = async { repository.loadAppComponents(packageName) }
                val appOpsDeferred = async { engine.readAppOps(packageName) }
                val blockersDeferred = if (shouldCheckBlockers) {
                    async { engine.inspectStandbyBlockers(packageName, appEntry.standbyBucket) }
                } else {
                    null
                }
                val components = componentsDeferred.await()
                val appOps = appOpsDeferred.await()
                val standbyBlockers = blockersDeferred?.await().orEmpty()
                // Avoid heavy recomposition mid-way through the drawer open spring.
                val remaining = 320L - (SystemClock.elapsedRealtime() - startedAtMs)
                if (remaining > 0L) kotlinx.coroutines.delay(remaining)
                _appDetailsState.value = AppDetailsUiState(
                    components = components,
                    appOps = appOps,
                    standbyBlockers = standbyBlockers,
                    isLoading = false,
                )
            }
        }
    }

    fun hibernatePackages(packages: List<String>, ignoreProtection: Boolean = false) {
        if (packages.isEmpty() || _uiState.value.isHibernating) return
        viewModelScope.launch {
            _uiState.update { it.copy(isHibernating = true) }
            val result = engine.hibernate(packages, ignoreRecentsAndAudioProtection = ignoreProtection)
            _events.tryEmit(result.message)
            _uiState.update { it.copy(isHibernating = false) }
            refreshAll()
        }
    }

    fun updateAppPolicy(packageName: String, transform: (PerAppPolicy) -> PerAppPolicy) {
        preferences.updateAppPolicy(packageName, transform)
        val updated = preferences.state.value.perAppPolicies[packageName] ?: PerAppPolicy()
        if (!updated.trackWakeups) {
            preferences.clearWakeupRecords(packageName)
        }
        RecentsSwipeMonitorService.sync(getApplication(), preferences.state.value)
    }

    fun resetAppPolicy(packageName: String) {
        preferences.updateAppPolicy(packageName) { PerAppPolicy() }
        RecentsSwipeMonitorService.sync(getApplication(), preferences.state.value)
        _events.tryEmit("Reset rules to defaults.")
    }

    fun setSortOrder(order: AppSortOrder) {
        preferences.setSortOrder(order)
        _uiState.update { it.copy(sortOrder = order) }
    }

    fun updateBatchPolicy(packages: List<String>, transform: (PerAppPolicy) -> PerAppPolicy) {
        preferences.updateBatchAppPolicies(packages, transform)
        RecentsSwipeMonitorService.sync(getApplication(), preferences.state.value)
        _events.tryEmit("Updated policy for ${packages.size} app(s).")
    }

    fun applyStandbyBucket(packages: List<String>, bucket: StandbyBucket) {
        if (packages.isEmpty()) return
        // Persist per-app target bucket rule so scheduled/swipe/post-boot runs re-apply after app re-opens
        preferences.updateBatchAppPolicies(packages) { it.copy(targetBucket = bucket) }
        viewModelScope.launch {
            engine.setStandbyBucket(packages, bucket)
                .onSuccess { applyResult ->
                    val verified = applyResult.verifiedBuckets
                    if (verified.isNotEmpty()) {
                        _uiState.update { current ->
                            val updatedApps = current.allApps.map { app ->
                                val actual = verified[app.packageName]
                                if (actual != null && actual != app.standbyBucket) {
                                    app.copy(standbyBucket = actual)
                                } else {
                                    app
                                }
                            }
                            current.copy(allApps = updatedApps)
                        }
                    }
                    if (packages.size == 1) {
                        val pkg = packages.first()
                        val remaining = applyResult.remainingBlockers[pkg].orEmpty()
                        val refreshedOps = engine.readAppOps(pkg)
                        _appDetailsState.update { it.copy(standbyBlockers = remaining, appOps = refreshedOps) }
                    }
                    val mismatched = packages.mapNotNull { pkg ->
                        val actual = verified[pkg]
                        if (actual != null && actual != bucket) pkg to actual else null
                    }
                    if (mismatched.isEmpty()) {
                        val clearedLabels = applyResult.clearedBlockers.values
                            .flatten()
                            .distinct()
                            .joinToString(", ") { it.shortLabel }
                        val clearedNote = if (clearedLabels.isNotEmpty()) {
                            " (cleared OS lock: $clearedLabels)"
                        } else {
                            ""
                        }
                        _events.tryEmit("Set standby bucket to ${bucket.label} for ${packages.size} app(s)$clearedNote.")
                    } else if (packages.size == 1) {
                        val (pkg, actual) = mismatched.first()
                        val blockers = applyResult.remainingBlockers[pkg].orEmpty()
                        val lockReason = blockers.firstOrNull()?.detailLabel ?: "OS floor"
                        _events.tryEmit(
                            "Saved ${bucket.label} rule, but Android keeps app in ${actual.label}: $lockReason.",
                        )
                    } else {
                        _events.tryEmit(
                            "Applied ${bucket.label} rule (${packages.size - mismatched.size}/${packages.size} reached ${bucket.label}; others locked by OS).",
                        )
                    }
                    refreshAll()
                }
                .onFailure { _events.tryEmit("Failed: ${it.message}") }
        }
    }

    fun applyAppOp(
        packages: List<String>,
        restriction: AppOpRestriction,
        blocked: Boolean,
        inspectedPackage: String? = null,
    ) {
        if (packages.isEmpty()) return
        viewModelScope.launch {
            engine.setAppOp(packages, restriction, blocked)
                .onSuccess {
                    val verb = if (blocked) "Blocked" else "Allowed"
                    _events.tryEmit("$verb ${restriction.label} for ${packages.size} app(s).")
                    if (inspectedPackage != null) {
                        val refreshed = engine.readAppOps(inspectedPackage)
                        _appDetailsState.update { it.copy(appOps = refreshed) }
                    }
                }
                .onFailure { _events.tryEmit("Failed: ${it.message}") }
        }
    }

    fun toggleComponent(packageName: String, className: String, enable: Boolean) {
        viewModelScope.launch {
            engine.setComponentEnabled(packageName, className, enable)
                .onSuccess {
                    val components = repository.loadAppComponents(packageName)
                    _appDetailsState.update { it.copy(components = components) }
                }
                .onFailure { _events.tryEmit("Component cut-off failed: ${it.message}") }
        }
    }

    fun bulkToggleInspectedComponents(
        packageName: String,
        components: List<AppComponentInfo>,
        enable: Boolean,
    ) {
        if (components.isEmpty()) return
        viewModelScope.launch {
            val pairs = components.map { packageName to it.className }
            engine.setComponentsBatchEnabled(pairs, enable)
                .onSuccess { count ->
                    val verb = if (enable) "Restored" else "Cut off"
                    _events.tryEmit("$verb $count wake-up component(s).")
                    val updated = repository.loadAppComponents(packageName)
                    _appDetailsState.update { it.copy(components = updated) }
                }
                .onFailure { _events.tryEmit("Batch cut-off failed: ${it.message}") }
        }
    }

    fun batchCutOffWakeupCategories(
        packages: List<String>,
        categories: Set<WakeupCategory>,
        enable: Boolean,
    ) {
        if (packages.isEmpty() || categories.isEmpty()) return
        viewModelScope.launch {
            val pairs = mutableListOf<Pair<String, String>>()
            for (pkg in packages) {
                val comps = repository.loadAppComponents(pkg)
                comps.filter { it.category in categories && it.isEnabled != enable }
                    .forEach { pairs += pkg to it.className }
            }
            if (pairs.isEmpty()) {
                _events.tryEmit("All matching wake-up services are already ${if (enable) "enabled" else "cut off"}.")
                return@launch
            }
            engine.setComponentsBatchEnabled(pairs, enable)
                .onSuccess { count ->
                    val verb = if (enable) "Restored" else "Cut off"
                    _events.tryEmit("$verb $count wake-up service(s) across ${packages.size} app(s).")
                }
                .onFailure { _events.tryEmit("Batch cut-off failed: ${it.message}") }
        }
    }

    // --- Settings mutators ---

    fun setWorkingMode(mode: WorkingMode) {
        logStore.info("SETTINGS", "Working mode changed to ${mode.displayName}.")
        preferences.setWorkingMode(mode)
        refreshAll(probeRoot = mode == WorkingMode.ROOT)
    }

    fun setShallowHibernation(enabled: Boolean) = preferences.setShallowHibernation(enabled)
    fun setDefaultTargetBucket(bucket: StandbyBucket) = preferences.setDefaultTargetBucket(bucket)
    fun setExcludeRecentsApps(enabled: Boolean) = preferences.setExcludeRecentsApps(enabled)
    fun setProtectActiveAudioApps(enabled: Boolean) = preferences.setProtectActiveAudioApps(enabled)
    fun setFinerMediaPlaybackDetection(enabled: Boolean) = preferences.setFinerMediaPlaybackDetection(enabled)
    fun setExcludeForegroundApp(enabled: Boolean) = preferences.setExcludeForegroundApp(enabled)
    fun setIgnoreBackgroundFree(enabled: Boolean) = preferences.setIgnoreBackgroundFree(enabled)
    fun setWakeupTrackerEnabled(enabled: Boolean) = preferences.setWakeupTrackerEnabled(enabled)
    fun setEnhancedWakeupSources(enabled: Boolean) = preferences.setEnhancedWakeupSources(enabled)

    fun setAutoHibernation(enabled: Boolean) {
        preferences.setAutoHibernation(enabled)
        AutoHibernationScheduler.syncPeriodicSchedule(
            context = getApplication(),
            enabled = enabled,
            intervalMinutes = preferences.state.value.autoHibernationIntervalMinutes,
        )
    }

    fun setAutoHibernationInterval(minutes: Int) {
        preferences.setAutoHibernationIntervalMinutes(minutes)
        if (preferences.state.value.autoHibernationEnabled) {
            AutoHibernationScheduler.syncPeriodicSchedule(
                context = getApplication(),
                enabled = true,
                intervalMinutes = minutes,
            )
        }
    }

    fun setAutoHibernationScreenOffOnly(enabled: Boolean) = preferences.setAutoHibernationScreenOffOnly(enabled)
    fun setAutoHibernateAllUserApps(enabled: Boolean) = preferences.setAutoHibernateAllUserApps(enabled)

    fun setAutoCloseSwipedRecents(enabled: Boolean) {
        preferences.setAutoCloseSwipedRecents(enabled)
        RecentsSwipeMonitorService.sync(getApplication(), preferences.state.value)
        if (enabled) {
            logStore.info("SWIPE_CLOSE", "Recents swipe auto-close monitor enabled.")
        } else {
            logStore.info("SWIPE_CLOSE", "Recents swipe auto-close monitor disabled.")
        }
    }

    fun setAutoCloseSwipedOnlyMarked(enabled: Boolean) = preferences.setAutoCloseSwipedOnlyMarked(enabled)
    fun setQuickActionNotificationEnabled(enabled: Boolean) = preferences.setQuickActionNotificationEnabled(enabled)
    fun setGeekExtrasEnabled(enabled: Boolean) = preferences.setGeekExtrasEnabled(enabled)
    fun setThemeMode(mode: ThemeMode) = preferences.setThemeMode(mode)
    fun setDynamicColor(enabled: Boolean) = preferences.setDynamicColor(enabled)
    fun setForceMaxRefreshRate(enabled: Boolean) = preferences.setForceMaxRefreshRate(enabled)
    fun setDisableScrollBounce(enabled: Boolean) = preferences.setDisableScrollBounce(enabled)
    fun setLiquidGlassBottomBar(enabled: Boolean) = preferences.setLiquidGlassBottomBar(enabled)
    fun setMenuBarTint(enabled: Boolean) = preferences.setMenuBarTint(enabled)
    fun setDroidSpacesUi(enabled: Boolean) = preferences.setDroidSpacesUi(enabled)
    fun setHardenedNapEnabled(enabled: Boolean) = preferences.setHardenedNapEnabled(enabled)

    fun setPlayStoreFreezePreset(enabled: Boolean) {
        preferences.setPlayStoreFreezePreset(enabled)
        viewModelScope.launch {
            engine.applyPlayStorePreset(freeze = enabled)
                .onSuccess {
                    _events.tryEmit(
                        if (enabled) {
                            "Play Store frozen. Tap Open Play Store anytime to launch on demand."
                        } else {
                            "Play Store unfrozen and restored to launcher."
                        },
                    )
                    refreshAll(force = true)
                }
                .onFailure { _events.tryEmit("Play Store preset failed: ${it.message}") }
        }
    }

    fun wakeAndLaunchPlayStore() {
        viewModelScope.launch {
            engine.applyPlayStorePreset(freeze = false)
                .onSuccess {
                    val app = getApplication<Application>()
                    val launchIntent = app.packageManager
                        .getLaunchIntentForPackage(DevicePresets.PLAY_STORE_PACKAGE)
                        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    if (launchIntent != null) {
                        runCatching { app.startActivity(launchIntent) }
                            .onFailure { _events.tryEmit("Enabled Play Store, but could not launch: ${it.message}") }
                    } else {
                        _events.tryEmit("Play Store enabled.")
                    }
                }
                .onFailure { _events.tryEmit("Could not wake Play Store: ${it.message}") }
        }
    }

    fun setOnePlusCameraPreset(enabled: Boolean) {
        preferences.setOnePlusCameraPreset(enabled)
        if (enabled) {
            preferences.updateAppPolicy(DevicePresets.OPLUS_CAMERA_PACKAGE) {
                it.copy(autoCloseOnSwipe = SwipeCloseMode.ALWAYS_CLOSE)
            }
        } else {
            preferences.updateAppPolicy(DevicePresets.OPLUS_CAMERA_PACKAGE) {
                it.copy(autoCloseOnSwipe = SwipeCloseMode.INHERIT)
            }
        }
        RecentsSwipeMonitorService.sync(getApplication(), preferences.state.value)
        viewModelScope.launch {
            engine.applyOnePlusCameraPreset(enable = enabled)
                .onSuccess {
                    _events.tryEmit(
                        if (enabled) {
                            "OnePlus Camera nap preset applied (background appops + ApsService stop)."
                        } else {
                            "OnePlus Camera preset reverted to defaults."
                        },
                    )
                    refreshAll(force = true)
                }
                .onFailure { _events.tryEmit("OnePlus Camera preset failed: ${it.message}") }
        }
    }

    fun setIncludeSystemApps(include: Boolean) = preferences.setIncludeSystemApps(include)

    fun requestShizukuPermission() {
        runCatching {
            when {
                !Shizuku.pingBinder() -> {
                    logStore.warn("SHIZUKU", "Shizuku binder not reachable.")
                    _events.tryEmit("Shizuku service is not running yet.")
                }
                Shizuku.isPreV11() -> {
                    _events.tryEmit("Shizuku v11 or newer is required.")
                }
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> {
                    logStore.info("SHIZUKU", "Shizuku permission confirmed granted.")
                    _events.tryEmit("Shizuku permission already granted.")
                    refreshAll()
                }
                else -> {
                    logStore.info("SHIZUKU", "Requesting Shizuku permission dialog.")
                    Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
                }
            }
        }.onFailure {
            logStore.error("SHIZUKU", "Error requesting Shizuku permission: ${it.message}")
            _events.tryEmit("Unable to request Shizuku permission: ${it.message}")
        }
    }

    fun requestRootPermission() {
        viewModelScope.launch {
            val settings = preferences.state.value
            val env = repository.inspectEnvironment(
                preferredMode = settings.workingMode,
                probeRoot = true,
                previousRootVerified = settings.rootVerifiedPreviously,
            )
            if (env.rootAvailable) {
                preferences.setRootVerifiedPreviously(true)
                _events.tryEmit("Root access verified (uid=0).")
            } else {
                preferences.setRootVerifiedPreviously(false)
                _events.tryEmit("Root access denied or unavailable.")
            }
            _uiState.update { it.copy(environment = env) }
        }
    }

    fun clearLogs() = logStore.clear()

    fun formatAllRawLogs(): String = AppLogStore.formatAllRawLogs(logs.value)

    fun clearWakeupLogsForPackage(packageName: String) {
        preferences.clearWakeupRecords(packageName)
        _events.tryEmit("Cleared wake-up history for $packageName.")
    }

    fun exportBackupJson(): String = preferences.exportBackupJson()

    fun importBackupJson(rawJson: String) {
        preferences.importBackupJson(rawJson)
            .onSuccess { count ->
                RecentsSwipeMonitorService.sync(getApplication(), preferences.state.value)
                logStore.info("BACKUP", "Imported backup snapshot ($count configured app rule(s)).")
                _events.tryEmit("Imported $count app rule(s) & settings.")
            }
            .onFailure { err ->
                logStore.error("BACKUP", "Backup import failed: ${err.message}")
                _events.tryEmit("Backup import failed: ${err.message}")
            }
    }

    fun emitMessage(message: String) {
        _events.tryEmit(message)
    }

    companion object {
        const val SHIZUKU_REQUEST_CODE = 5110
    }
}
