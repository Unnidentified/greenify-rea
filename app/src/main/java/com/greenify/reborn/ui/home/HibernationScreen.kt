package com.greenify.reborn.ui.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalOverscrollFactory
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.greenify.reborn.model.AppEntry
import com.greenify.reborn.model.AppFilterChip
import com.greenify.reborn.model.AppSortOrder
import com.greenify.reborn.model.HibernationStrategy
import com.greenify.reborn.ui.MainUiState
import com.greenify.reborn.ui.components.AllSetBackendCard
import com.greenify.reborn.ui.components.AppIconImage
import com.greenify.reborn.ui.components.DegradedBackendCard
import com.greenify.reborn.ui.components.MiuixSearchBar
import com.greenify.reborn.ui.components.StandbyBucketChip
import com.greenify.reborn.ui.components.fadingHorizontalEdges
import com.greenify.reborn.ui.components.rememberBoundaryBounceOffset
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HibernationScreen(
    state: MainUiState,
    onRefresh: (userTriggered: Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onToggleFilter: (AppFilterChip) -> Unit,
    onSelectSortOrder: (AppSortOrder) -> Unit,
    onEnterBatchMode: (initialPackage: String?) -> Unit,
    onExitBatchMode: () -> Unit,
    onToggleBatchSelection: (String) -> Unit,
    onToggleSelectAllFiltered: () -> Unit,
    onHibernatePackages: (List<String>, ignoreProtection: Boolean) -> Unit,
    onInspectPackage: (String) -> Unit,
    onOpenBatchSheet: () -> Unit,
    onRequestShizuku: () -> Unit,
    onOpenShizukuApp: () -> Unit,
    onOpenSettings: () -> Unit,
    onBottomBarCollapsedChange: (Boolean) -> Unit,
    onEmitMessage: (String) -> Unit,
    onRefreshAwakeIndicators: () -> Unit = {},
    topContentPadding: Dp? = null,
    bottomContentPadding: Dp = 128.dp,
    modifier: Modifier = Modifier,
) {
    BackHandler(enabled = state.isBatchMode) {
        onExitBatchMode()
    }

    val listState = rememberLazyListState()
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentRefreshAwakeIndicators by rememberUpdatedState(onRefreshAwakeIndicators)
    LaunchedEffect(lifecycleOwner, listState) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                delay(3_500L)
                // Wait until any active finger drag or fling settles so polling never hitches scrolling
                if (listState.isScrollInProgress) {
                    snapshotFlow { listState.isScrollInProgress }.first { !it }
                }
                currentRefreshAwakeIndicators()
            }
        }
    }

    val isDegraded = state.environment.isBackendDegraded(state.settings.workingMode)
    val filteredApps = remember(state.allApps, state.activeFilters, state.homeQuery, state.sortOrder) {
        MainUiState.filterApps(state.allApps, state.activeFilters, state.homeQuery, state.sortOrder)
    }
    val filterCounts = remember(state.allApps, state.activeFilters, state.homeQuery) {
        MainUiState.computeFilterCounts(state.allApps, state.activeFilters, state.homeQuery)
    }
    val selectedApps = remember(state.allApps, state.selectedPackages) {
        state.allApps.filter { it.packageName in state.selectedPackages }
    }

    val pullToRefreshState = remember {
        val anim = Animatable(0f, visibilityThreshold = 0.0005f)
        val settleSpec = spring<Float>(
            dampingRatio = 0.78f,
            stiffness = 300f,
            visibilityThreshold = 0.0005f,
        )
        object : PullToRefreshState {
            override val distanceFraction: Float get() = anim.value
            override val isAnimating: Boolean get() = anim.isRunning
            override suspend fun animateToThreshold() {
                anim.animateTo(1f, settleSpec)
            }
            override suspend fun animateToHidden() {
                anim.animateTo(0f, settleSpec)
            }
            override suspend fun snapTo(targetValue: Float) {
                anim.snapTo(targetValue)
            }
        }
    }
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val density = LocalDensity.current
    val pullMaxPx = with(density) { 48.dp.toPx() }
    val bounceEnabled = !state.settings.disableScrollBounce
    val (bounceNestedScroll, bounceOffsetPx) = rememberBoundaryBounceOffset(
        listState = listState,
        allowTopDragBounce = false,
        enabled = bounceEnabled,
        isPullToRefreshActive = { pullToRefreshState.distanceFraction > 0.35f || state.isRefreshing },
    )

    val baseTopPadding = topContentPadding ?: (statusBarTop + 22.dp)
    var batchBarHeightPx by remember { mutableIntStateOf(0) }
    val batchBarHeightDp = with(density) { batchBarHeightPx.toDp() }
    val listTopPadding = if (state.isBatchMode) {
        baseTopPadding + (if (batchBarHeightPx > 0) batchBarHeightDp else 112.dp) + 12.dp
    } else {
        baseTopPadding
    }

    Box(modifier = modifier.fillMaxSize()) {
        PullToRefreshBox(
            isRefreshing = state.isRefreshing,
            onRefresh = { onRefresh(true) },
            state = pullToRefreshState,
            modifier = Modifier.fillMaxSize(),
            indicator = {},
        ) {
            CompositionLocalProvider(LocalOverscrollFactory provides null) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .then(if (bounceEnabled) Modifier.nestedScroll(bounceNestedScroll) else Modifier)
                        .graphicsLayer {
                            val d = pullToRefreshState.distanceFraction.coerceIn(0f, 1.5f)
                            val pullPx = (d / (1f + d * 0.35f)) * pullMaxPx
                            translationY = if (bounceEnabled) pullPx + bounceOffsetPx() else pullPx
                        },
                    contentPadding = PaddingValues(
                        top = listTopPadding,
                        bottom = bottomContentPadding,
                    ),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (!state.isBatchMode) {
                        item {
                            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                                when {
                                    !isDegraded -> AllSetBackendCard(
                                        environment = state.environment,
                                        onClick = onOpenSettings,
                                    )
                                    state.hasInspectedEnvironment -> DegradedBackendCard(
                                        environment = state.environment,
                                        preferredMode = state.settings.workingMode,
                                        onRequestShizuku = onRequestShizuku,
                                        onOpenShizukuApp = onOpenShizukuApp,
                                        onOpenSettings = onOpenSettings,
                                    )
                                }
                            }
                        }
                    }

                    item {
                        MiuixSearchBar(
                            query = state.homeQuery,
                            onQueryChange = onQueryChange,
                            placeholder = "Search apps or packages...",
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                        )
                    }

                    // Stackable composable filter chips + quick sort picker fading cleanly on screen borders
                    item {
                        val filterScrollState = rememberScrollState()
                        var showSortMenu by remember { mutableStateOf(false) }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .fadingHorizontalEdges(filterScrollState, fadeWidth = 26.dp)
                                .horizontalScroll(filterScrollState),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Spacer(Modifier.width(8.dp))
                            Box {
                                MiuixFilterPill(
                                    label = "Sort: ${state.sortOrder.label}",
                                    selected = state.sortOrder != AppSortOrder.AWAKE_FIRST,
                                    onClick = { showSortMenu = true },
                                )
                                DropdownMenu(
                                    expanded = showSortMenu,
                                    onDismissRequest = { showSortMenu = false },
                                ) {
                                    AppSortOrder.entries.forEach { order ->
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    text = order.label,
                                                    fontWeight = if (order == state.sortOrder) FontWeight.SemiBold else FontWeight.Normal,
                                                    color = if (order == state.sortOrder) {
                                                        MaterialTheme.colorScheme.primary
                                                    } else {
                                                        MaterialTheme.colorScheme.onSurface
                                                    },
                                                )
                                            },
                                            onClick = {
                                                showSortMenu = false
                                                onSelectSortOrder(order)
                                            },
                                        )
                                    }
                                }
                            }
                            AppFilterChip.entries.forEach { chip ->
                                MiuixFilterPill(
                                    label = chip.label,
                                    count = filterCounts[chip] ?: 0,
                                    selected = chip in state.activeFilters,
                                    onClick = { onToggleFilter(chip) },
                                )
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                    }

                    if (state.isLoadingApps) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 40.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator()
                            }
                        }
                    } else if (filteredApps.isEmpty()) {
                        item {
                            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                                EmptyStateCard(
                                    hasQuery = state.homeQuery.isNotBlank(),
                                    onShowUserAndAwake = {
                                        if (AppFilterChip.USER !in state.activeFilters) {
                                            onToggleFilter(AppFilterChip.USER)
                                        }
                                    },
                                )
                            }
                        }
                    } else {
                        items(
                            items = filteredApps,
                            key = { it.packageName },
                            contentType = { "app_row" },
                        ) { app ->
                            val isSelected = app.packageName in state.selectedPackages
                            val onTap = remember(app.packageName, state.isBatchMode) {
                                {
                                    if (state.isBatchMode) {
                                        onToggleBatchSelection(app.packageName)
                                    } else {
                                        onInspectPackage(app.packageName)
                                    }
                                }
                            }
                            val onLongTap = remember(app.packageName, state.isBatchMode) {
                                {
                                    if (!state.isBatchMode) {
                                        onEnterBatchMode(app.packageName)
                                    } else {
                                        onToggleBatchSelection(app.packageName)
                                    }
                                }
                            }
                            Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                                AppListRow(
                                    app = app,
                                    isBatchMode = state.isBatchMode,
                                    isSelected = isSelected,
                                    geekExtrasEnabled = state.settings.geekExtrasEnabled,
                                    onSingleTap = onTap,
                                    onLongPress = onLongTap,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Fixed multi-select bar pinned below the top header at all times while scrolling
        if (state.isBatchMode) {
            val scrimBg = MaterialTheme.colorScheme.background
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0.0f to scrimBg.copy(alpha = 0.94f),
                            0.78f to scrimBg.copy(alpha = 0.88f),
                            1.0f to Color.Transparent,
                        ),
                    )
                    .padding(top = baseTopPadding - 4.dp, bottom = 10.dp, start = 16.dp, end = 16.dp)
                    .onSizeChanged { batchBarHeightPx = it.height },
            ) {
                BatchHeaderBar(
                    selectedCount = state.selectedPackages.size,
                    totalFilteredCount = filteredApps.size,
                    allFilteredSelected = filteredApps.isNotEmpty() &&
                        filteredApps.all { it.packageName in state.selectedPackages },
                    isHibernating = state.isHibernating,
                    onToggleSelectAll = onToggleSelectAllFiltered,
                    onOpenBatchAdjustments = {
                        if (selectedApps.isEmpty()) {
                            onEmitMessage("Select at least one app first.")
                        } else {
                            onOpenBatchSheet()
                        }
                    },
                    onHibernateSelected = {
                        if (selectedApps.isEmpty()) {
                            onEmitMessage("Select at least one app first.")
                        } else {
                            onHibernatePackages(selectedApps.map { it.packageName }, false)
                        }
                    },
                    onExitBatchMode = onExitBatchMode,
                )
            }
        }
    }
}

@Composable
private fun BatchHeaderBar(
    selectedCount: Int,
    totalFilteredCount: Int,
    allFilteredSelected: Boolean,
    isHibernating: Boolean,
    onToggleSelectAll: () -> Unit,
    onOpenBatchAdjustments: () -> Unit,
    onHibernateSelected: () -> Unit,
    onExitBatchMode: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    IconButton(onClick = onExitBatchMode, modifier = Modifier.size(32.dp)) {
                        Icon(Icons.Outlined.Close, contentDescription = "Exit batch selection")
                    }
                    Column {
                        Text(
                            text = "$selectedCount selected",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "$totalFilteredCount visible in filter",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // Select All ONLY exists inside batch selector mode
                OutlinedButton(
                    onClick = onToggleSelectAll,
                    shape = RoundedCornerShape(12.dp),
                ) {
                    Icon(Icons.Outlined.SelectAll, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (allFilteredSelected) "Deselect All" else "Select All")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(
                    onClick = onOpenBatchAdjustments,
                    enabled = selectedCount > 0,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Adjust ($selectedCount)")
                }
                Button(
                    onClick = onHibernateSelected,
                    enabled = selectedCount > 0 && !isHibernating,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    if (isHibernating) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Icon(Icons.Outlined.Bedtime, contentDescription = null, modifier = Modifier.size(17.dp))
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Hibernate")
                }
            }
        }
    }
}

@Composable
private fun MiuixFilterPill(
    label: String,
    count: Int? = null,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(50),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 15.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            )
            if (count != null) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f)
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                    },
                )
            }
        }
    }
}

@Composable
private fun EmptyStateCard(
    hasQuery: Boolean,
    onShowUserAndAwake: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        shadowElevation = 6.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Outlined.Bedtime,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(36.dp),
            )
            Text(
                text = if (hasQuery) "No matching apps found" else "No apps match active filters",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = if (hasQuery) {
                    "Try a different app name or package search."
                } else {
                    "Tap filter pills above to adjust which app states are shown. Tap any app once for adjustments & wake logs, or long-press for batch mode."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (!hasQuery) {
                FilledTonalButton(
                    onClick = onShowUserAndAwake,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text("Include User Apps")
                }
            }
        }
    }
}

private val AppCardShape = RoundedCornerShape(18.dp)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppListRow(
    app: AppEntry,
    isBatchMode: Boolean,
    isSelected: Boolean,
    geekExtrasEnabled: Boolean,
    onSingleTap: () -> Unit,
    onLongPress: () -> Unit,
) {
    val haptics = LocalHapticFeedback.current
    val bgColor = if (isSelected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(AppCardShape)
            .background(bgColor)
            .then(
                if (isSelected) {
                    Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, AppCardShape)
                } else {
                    Modifier
                },
            )
            .combinedClickable(
                onClick = onSingleTap,
                onClickLabel = if (isBatchMode) "Select ${app.label}" else "Open ${app.label} settings",
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongPress()
                },
                onLongClickLabel = "Enter batch selection",
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (isBatchMode) {
                Icon(
                    imageVector = if (isSelected) {
                        Icons.Outlined.CheckBox
                    } else {
                        Icons.Outlined.CheckBoxOutlineBlank
                    },
                    contentDescription = null,
                    tint = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier.size(22.dp),
                )
            }

            AppIconImage(packageName = app.packageName, contentDescription = app.label)

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = if (geekExtrasEnabled) {
                        "${app.packageName} • uid ${app.uid} • sdk ${app.targetSdk}"
                    } else {
                        app.packageName
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                SinglePassBadgeWrap(
                    modifier = Modifier.padding(top = 2.dp),
                ) {
                    Text(
                        text = if (app.isStopped) "Napping" else "Awake",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (app.isStopped) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (app.isPlayingAudio) {
                        StatusTagPill(
                            text = "Playing Audio",
                            bg = MaterialTheme.colorScheme.tertiaryContainer,
                            fg = MaterialTheme.colorScheme.onTertiaryContainer,
                        )
                    } else if (app.inRecents) {
                        StatusTagPill(
                            text = "In Recents",
                            bg = MaterialTheme.colorScheme.secondaryContainer,
                            fg = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    if (app.policy.isCollected) {
                        StatusTagPill(
                            text = "Collected",
                            bg = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
                            fg = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    if (app.policy.includeInScheduledNaps) {
                        StatusTagPill(
                            text = "Auto-Nap",
                            bg = MaterialTheme.colorScheme.primaryContainer,
                            fg = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    if (app.policy.strategy == HibernationStrategy.EXEMPT) {
                        StatusTagPill(
                            text = "Exempt",
                            bg = MaterialTheme.colorScheme.surfaceContainerHigh,
                            fg = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    StandbyBucketChip(bucket = app.standbyBucket)
                }

                val wakeup = app.wakeupSummary
                val activityLine = remember(
                    wakeup.lastWakeupAt,
                    wakeup.totalCount,
                    app.lastNappedAt,
                    app.lastExitReason,
                ) {
                    when {
                        wakeup.lastWakeupAt != null -> {
                            val rel = formatRelativeShort(wakeup.lastWakeupAt)
                            val countSuffix = if (wakeup.totalCount > 1) " • ${wakeup.totalCount}×" else ""
                            "Woke up $rel$countSuffix"
                        }
                        app.lastNappedAt != null -> {
                            val rel = formatRelativeShort(app.lastNappedAt)
                            "Last napped $rel"
                        }
                        app.lastExitReason != null -> "Last exit: ${app.lastExitReason}"
                        else -> null
                    }
                }
                if (activityLine != null) {
                    Text(
                        text = activityLine,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Single-pass wrapping row avoiding FlowRow's multi-pass intrinsic measurement during LazyColumn scroll.
 */
@Composable
private fun SinglePassBadgeWrap(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Layout(
        content = content,
        modifier = modifier,
    ) { measurables, constraints ->
        val hGapPx = 6.dp.roundToPx()
        val vGapPx = 4.dp.roundToPx()
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val rows = ArrayList<MutableList<Placeable>>(2)
        val rowHeights = ArrayList<Int>(2)
        var currentRow = ArrayList<Placeable>(measurables.size)
        var currentWidth = 0
        var currentRowHeight = 0

        for (i in measurables.indices) {
            val placeable = measurables[i].measure(childConstraints)
            val neededWidth = if (currentRow.isEmpty()) placeable.width else currentWidth + hGapPx + placeable.width
            if (currentRow.isNotEmpty() && neededWidth > constraints.maxWidth) {
                rows.add(currentRow)
                rowHeights.add(currentRowHeight)
                currentRow = ArrayList(measurables.size - i)
                currentRow.add(placeable)
                currentWidth = placeable.width
                currentRowHeight = placeable.height
            } else {
                currentRow.add(placeable)
                currentWidth = neededWidth
                if (placeable.height > currentRowHeight) currentRowHeight = placeable.height
            }
        }
        if (currentRow.isNotEmpty()) {
            rows.add(currentRow)
            rowHeights.add(currentRowHeight)
        }

        val totalHeight = if (rowHeights.isEmpty()) {
            0
        } else {
            rowHeights.sum() + vGapPx * (rowHeights.size - 1)
        }
        layout(constraints.maxWidth, totalHeight.coerceIn(constraints.minHeight, constraints.maxHeight)) {
            var y = 0
            for (r in rows.indices) {
                val row = rows[r]
                val rowH = rowHeights[r]
                var x = 0
                for (c in row.indices) {
                    val p = row[c]
                    p.placeRelative(x, y + (rowH - p.height) / 2)
                    x += p.width + hGapPx
                }
                y += rowH + vGapPx
            }
        }
    }
}

@Composable
private fun StatusTagPill(
    text: String,
    bg: androidx.compose.ui.graphics.Color,
    fg: androidx.compose.ui.graphics.Color,
) {
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private fun formatRelativeShort(timestampMillis: Long): String {
    val diffSec = ((System.currentTimeMillis() - timestampMillis) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "${diffSec}s ago"
        diffSec < 3600L -> "${diffSec / 60L}m ago"
        diffSec < 86_400L -> "${diffSec / 3600L}h ago"
        else -> "${diffSec / 86_400L}d ago"
    }
}

@Composable
private fun RefreshActionButton(
    isRefreshing: Boolean,
    pullFraction: () -> Float,
    onClick: () -> Unit,
) {
    // Run the 165Hz spin loop strictly while isRefreshing is true; 0 callbacks at idle
    val spinAnim = remember { Animatable(0f) }
    LaunchedEffect(isRefreshing) {
        if (isRefreshing) {
            spinAnim.snapTo(0f)
            spinAnim.animateTo(
                targetValue = 360f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 750, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
            )
        } else {
            spinAnim.snapTo(0f)
        }
    }

    val pull = pullFraction()
    val tintColor = if (isRefreshing || pull > 0.1f) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    IconButton(onClick = onClick) {
        Icon(
            imageVector = Icons.Outlined.Refresh,
            contentDescription = "Refresh app list",
            tint = tintColor,
            modifier = Modifier.graphicsLayer {
                rotationZ = if (isRefreshing) {
                    spinAnim.value
                } else {
                    (pullFraction().coerceIn(0f, 1.5f) * 180f)
                }
            },
        )
    }
}
