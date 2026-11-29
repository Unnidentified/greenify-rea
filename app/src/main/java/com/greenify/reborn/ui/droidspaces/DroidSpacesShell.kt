package com.greenify.reborn.ui.droidspaces

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Android
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.PlayCircleOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.greenify.reborn.BuildConfig
import com.greenify.reborn.engine.RecentsSwipeMonitorService
import com.greenify.reborn.model.AppFilterChip
import com.greenify.reborn.model.AppSortOrder
import com.greenify.reborn.model.EngineLogEntry
import com.greenify.reborn.model.HibernationStrategy
import com.greenify.reborn.model.ResolvedBackend
import com.greenify.reborn.ui.MainUiState
import com.greenify.reborn.ui.components.GreenifySwitch
import com.greenify.reborn.ui.components.LiquidBottomTabs
import com.greenify.reborn.ui.components.LiquidTabItem
import com.greenify.reborn.ui.components.UnconventionalBottomBarShape
import com.greenify.reborn.ui.components.progressiveEdgeBlur
import com.greenify.reborn.ui.components.recordLayerBackdrop
import com.greenify.reborn.ui.components.rememberLayerBackdrop
import com.greenify.reborn.ui.home.HibernationScreen
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

private enum class DroidSpacesTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Outlined.Home),
    APPS("Apps", Icons.AutoMirrored.Outlined.FormatListBulleted),
    PANEL("Panel", Icons.Outlined.GridView),
}

private val TOP_BAR_HEIGHT = 56.dp

@Composable
fun DroidSpacesShell(
    state: MainUiState,
    logs: List<EngineLogEntry>,
    darkTheme: Boolean,
    useDroidSpacesBar: Boolean,
    isSheetOpen: Boolean,
    onRefresh: (userTriggered: Boolean) -> Unit,
    onRefreshAwakeIndicators: () -> Unit = {},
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
    onOpenLogsSheet: () -> Unit,
    onHardenedNapChange: (Boolean) -> Unit,
    onPlayStorePresetChange: (Boolean) -> Unit,
    onWakePlayStore: () -> Unit,
    onOnePlusCameraPresetChange: (Boolean) -> Unit,
    onEmitMessage: (String) -> Unit,
    settingsContent: @Composable (topContentPadding: Dp, bottomContentPadding: Dp) -> Unit,
    modifier: Modifier = Modifier,
) {
    var currentTab by remember { mutableStateOf(DroidSpacesTab.APPS) }
    var showSettingsPage by remember { mutableStateOf(false) }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val screenBackdrop = rememberLayerBackdrop()
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    val clearSearchFocus: () -> Unit = remember(focusManager, keyboardController) {
        {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }
    val openSettingsCallback: () -> Unit = remember(clearSearchFocus) {
        {
            clearSearchFocus()
            showSettingsPage = true
        }
    }

    // Clear search bar focus & dismiss IME whenever entering another menu, Settings, or any sheet
    LaunchedEffect(currentTab, showSettingsPage, isSheetOpen, state.isBatchMode) {
        clearSearchFocus()
    }

    // Back gesture closes Settings first; otherwise exits multi-select mode without closing the app
    BackHandler(enabled = showSettingsPage) {
        clearSearchFocus()
        showSettingsPage = false
    }
    BackHandler(enabled = !showSettingsPage && state.isBatchMode) {
        clearSearchFocus()
        onExitBatchMode()
    }

    val density = LocalDensity.current
    val bottomCornerSweepDp = 40.dp
    val bottomCornerDropDp = 24.dp
    val defaultBottomBarHeightPx = with(density) { (navBarBottom + 72.dp).toPx() }
    var measuredBottomBarHeightPx by remember { mutableFloatStateOf(defaultBottomBarHeightPx) }
    val effectiveBottomBarHeightPx = if (useDroidSpacesBar && !showSettingsPage) {
        measuredBottomBarHeightPx.coerceAtLeast(1f)
    } else {
        0f
    }

    val topContentPadding = statusBarTop + TOP_BAR_HEIGHT + 8.dp
    val bottomContentPadding = if (useDroidSpacesBar && !showSettingsPage) {
        with(density) { effectiveBottomBarHeightPx.toDp() } + 18.dp
    } else {
        navBarBottom + 96.dp
    }
    val statusBarBlurHeightPx = with(density) { ((statusBarTop + TOP_BAR_HEIGHT) * 1.24f).toPx() }
    val bottomEdgeBlurHeightPx = with(density) { 52.dp.toPx() }
    val bottomCornerSweepPx = with(density) { bottomCornerSweepDp.toPx() }
    val bottomCornerDropPx = with(density) { bottomCornerDropDp.toPx() }

    val napTargets = remember(state.allApps, state.activeFilters, state.homeQuery, state.sortOrder) {
        MainUiState
            .filterApps(state.allApps, state.activeFilters, state.homeQuery, state.sortOrder)
            .filter { !it.isStopped && it.policy.strategy != HibernationStrategy.EXEMPT }
            .map { it.packageName }
    }

    val liquidTabs = remember {
        DroidSpacesTab.entries.map { LiquidTabItem(label = it.label, icon = it.icon) }
    }

    // Main viewport overlays the docked curved DroidSpaces bottom bar at BottomCenter so scrolling cards
    // slide seamlessly beneath its curved shoulders while sharing one progressive blur pass.
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .progressiveEdgeBlur(
                    topHeightPx = statusBarBlurHeightPx,
                    bottomHeightPx = if (useDroidSpacesBar && !showSettingsPage) bottomEdgeBlurHeightPx else 0f,
                    bottomInsetPx = effectiveBottomBarHeightPx,
                    bottomCornerSweepPx = if (useDroidSpacesBar && !showSettingsPage) bottomCornerSweepPx else 0f,
                    bottomCornerDropPx = if (useDroidSpacesBar && !showSettingsPage) bottomCornerDropPx else 0f,
                    isDark = darkTheme,
                    enableBlur = state.settings.liquidGlassBottomBar,
                    blurRadiusPx = 30f,
                    bottomFadeAlpha = if (darkTheme) 0.84f else 0.78f,
                )
                .then(
                    if (!useDroidSpacesBar) Modifier.recordLayerBackdrop(screenBackdrop) else Modifier,
                )
                .background(MaterialTheme.colorScheme.background),
        ) {
            if (showSettingsPage) {
                settingsContent(topContentPadding, bottomContentPadding)
            } else {
                // Instant tab switch with zero transition animation between pages
                when (currentTab) {
                    DroidSpacesTab.HOME -> DroidSpacesHomeDashboard(
                        state = state,
                        topContentPadding = topContentPadding,
                        bottomContentPadding = bottomContentPadding,
                        onOpenApps = remember(clearSearchFocus) {
                            {
                                clearSearchFocus()
                                currentTab = DroidSpacesTab.APPS
                            }
                        },
                        onOpenSettings = openSettingsCallback,
                    )

                    DroidSpacesTab.APPS -> HibernationScreen(
                        state = state,
                        onRefresh = onRefresh,
                        onRefreshAwakeIndicators = onRefreshAwakeIndicators,
                        onQueryChange = onQueryChange,
                        onToggleFilter = onToggleFilter,
                        onSelectSortOrder = onSelectSortOrder,
                        onEnterBatchMode = onEnterBatchMode,
                        onExitBatchMode = onExitBatchMode,
                        onToggleBatchSelection = onToggleBatchSelection,
                        onToggleSelectAllFiltered = onToggleSelectAllFiltered,
                        onHibernatePackages = onHibernatePackages,
                        onInspectPackage = onInspectPackage,
                        onOpenBatchSheet = onOpenBatchSheet,
                        onRequestShizuku = onRequestShizuku,
                        onOpenShizukuApp = onOpenShizukuApp,
                        onOpenSettings = openSettingsCallback,
                        onBottomBarCollapsedChange = {},
                        onEmitMessage = onEmitMessage,
                        topContentPadding = topContentPadding,
                        bottomContentPadding = bottomContentPadding,
                        modifier = Modifier.fillMaxSize(),
                    )

                    DroidSpacesTab.PANEL -> DroidSpacesControlPanel(
                        state = state,
                        logsCount = logs.size,
                        topContentPadding = topContentPadding,
                        bottomContentPadding = bottomContentPadding,
                        onNapAllAwake = {
                            if (napTargets.isNotEmpty()) {
                                onHibernatePackages(napTargets, false)
                            } else {
                                onEmitMessage("All matching non-exempt apps are already napping.")
                            }
                        },
                        onHardenedNapChange = onHardenedNapChange,
                        onPlayStorePresetChange = onPlayStorePresetChange,
                        onWakePlayStore = onWakePlayStore,
                        onOnePlusCameraPresetChange = onOnePlusCameraPresetChange,
                        onOpenLogsSheet = {
                            clearSearchFocus()
                            onOpenLogsSheet()
                        },
                        onOpenSettings = {
                            clearSearchFocus()
                            showSettingsPage = true
                        },
                    )
                }
            }
        }

        // Floating transparent top bar over the progressively blurred viewport
        Row(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .height(TOP_BAR_HEIGHT)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (showSettingsPage) {
                    IconButton(
                        onClick = {
                            clearSearchFocus()
                            showSettingsPage = false
                        },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = "Back",
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                } else {
                    Icon(
                        imageVector = currentTab.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(24.dp),
                    )
                }
                Text(
                    text = if (showSettingsPage) "Settings" else currentTab.label,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            // On Apps tab: Batch Select, Moon Nap (centered between both, matching size), and Refresh
            if (!showSettingsPage && currentTab == DroidSpacesTab.APPS) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    IconButton(
                        onClick = {
                            clearSearchFocus()
                            if (state.isBatchMode) {
                                onExitBatchMode()
                            } else {
                                onEnterBatchMode(null)
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Checklist,
                            contentDescription = if (state.isBatchMode) "Exit batch select" else "Batch select apps",
                            tint = if (state.isBatchMode) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    IconButton(
                        enabled = !state.isHibernating,
                        onClick = {
                            clearSearchFocus()
                            if (napTargets.isNotEmpty()) {
                                onHibernatePackages(napTargets, false)
                            } else {
                                onEmitMessage("All matching non-exempt apps are already napping.")
                            }
                        },
                    ) {
                        if (state.isHibernating) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.Bedtime,
                                contentDescription = "Nap awake apps (${napTargets.size})",
                                tint = if (napTargets.isNotEmpty()) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(24.dp),
                            )
                        }
                    }
                    TopBarRefreshButton(
                        isRefreshing = state.isRefreshing,
                        onClick = { onRefresh(true) },
                    )
                }
            }
        }

        // Glassy mode: always-collapsed floating Liquid Glass 3-tab pill
        if (!useDroidSpacesBar && !showSettingsPage) {
            LiquidBottomTabs(
                selectedIndex = currentTab.ordinal,
                onSelectIndex = { idx ->
                    clearSearchFocus()
                    currentTab = DroidSpacesTab.entries[idx]
                },
                backdrop = screenBackdrop,
                tabs = liquidTabs,
                isDark = darkTheme,
                enableBlur = state.settings.liquidGlassBottomBar,
                menuBarTint = state.settings.menuBarTint,
                collapsed = true,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp),
            )
        }

        // DroidSpaces mode: curved-shoulder bottom bar docked cleanly at BottomCenter
        if (useDroidSpacesBar && !showSettingsPage) {
            DroidSpacesSlidingBottomBar(
                currentTab = currentTab,
                darkTheme = darkTheme,
                cornerSweep = bottomCornerSweepDp,
                cornerDrop = bottomCornerDropDp,
                onSelectTab = { tab ->
                    clearSearchFocus()
                    currentTab = tab
                },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .onSizeChanged { measuredBottomBarHeightPx = it.height.toFloat() },
            )
        }
    }
}

@Composable
private fun TopBarRefreshButton(
    isRefreshing: Boolean,
    onClick: () -> Unit,
) {
    val rotation = if (isRefreshing) {
        val transition = rememberInfiniteTransition(label = "topBarRefresh")
        val angle by transition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 750, easing = LinearEasing),
                repeatMode = RepeatMode.Restart,
            ),
            label = "refreshSpin",
        )
        angle
    } else {
        0f
    }
    IconButton(onClick = onClick) {
        Icon(
            imageVector = Icons.Outlined.Refresh,
            contentDescription = "Refresh apps",
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .size(24.dp)
                .graphicsLayer { rotationZ = rotation },
        )
    }
}

private data class AdaptiveTabPillShape(
    val leftWeight: Float,
    val rightWeight: Float,
    val baseRadius: Dp = 18.dp,
    val sideSweep: Dp = 30.dp,
    val sideDrop: Dp = 22.dp,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val w = size.width
        val h = size.height
        val basePx = with(density) { baseRadius.toPx() }.coerceAtMost(minOf(w, h) * 0.48f)
        val sideSweepPx = with(density) { sideSweep.toPx() }.coerceAtMost(w * 0.48f)
        val sideDropPx = with(density) { sideDrop.toPx() }.coerceAtMost(h * 0.52f)

        val tlSweep = basePx + (sideSweepPx - basePx) * leftWeight
        val tlDrop = basePx + (sideDropPx - basePx) * leftWeight
        val trSweep = basePx + (sideSweepPx - basePx) * rightWeight
        val trDrop = basePx + (sideDropPx - basePx) * rightWeight
        // Smoothly morphs exponent from circular 2.0 at center to container-matched 2.2 at sides (vertical tangent everywhere)
        val tlExp = 2.0f + 0.2f * leftWeight
        val trExp = 2.0f + 0.2f * rightWeight

        val samples = 24
        val halfPi = (PI / 2.0).toFloat()
        val path = Path().apply {
            moveTo(0f, tlDrop)
            for (i in 1..samples) {
                val theta = halfPi * (i.toFloat() / samples)
                val u = cos(theta).coerceIn(0f, 1f)
                val x = tlSweep * (1f - u)
                val y = tlDrop * (1f - (1f - u.pow(tlExp)).coerceAtLeast(0f).pow(1f / tlExp))
                lineTo(x, y)
            }
            val rightCornerStart = (w - trSweep).coerceAtLeast(tlSweep)
            lineTo(rightCornerStart, 0f)
            for (i in 1..samples) {
                val theta = halfPi * (i.toFloat() / samples)
                val u = sin(theta).coerceIn(0f, 1f)
                val x = rightCornerStart + trSweep * u
                val y = trDrop * (1f - (1f - u.pow(trExp)).coerceAtLeast(0f).pow(1f / trExp))
                lineTo(x, y)
            }
            lineTo(w, (h - basePx).coerceAtLeast(trDrop))
            arcTo(
                rect = Rect(w - 2f * basePx, h - 2f * basePx, w, h),
                startAngleDegrees = 0f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false,
            )
            lineTo(basePx, h)
            arcTo(
                rect = Rect(0f, h - 2f * basePx, 2f * basePx, h),
                startAngleDegrees = 90f,
                sweepAngleDegrees = 90f,
                forceMoveTo = false,
            )
            close()
        }
        return Outline.Generic(path)
    }
}

@Composable
private fun DroidSpacesSlidingBottomBar(
    currentTab: DroidSpacesTab,
    darkTheme: Boolean,
    cornerSweep: Dp,
    cornerDrop: Dp,
    onSelectTab: (DroidSpacesTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabs = DroidSpacesTab.entries
    val tabCount = tabs.size
    val density = LocalDensity.current
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    var rowWidthPx by remember { mutableIntStateOf(0) }
    var isDragging by remember { mutableStateOf(false) }
    val indicatorPos = remember { Animatable(currentTab.ordinal.toFloat()) }
    val currentTabState by rememberUpdatedState(currentTab)
    val onSelectTabState by rememberUpdatedState(onSelectTab)

    LaunchedEffect(currentTab, isDragging) {
        if (!isDragging) {
            indicatorPos.animateTo(
                targetValue = currentTab.ordinal.toFloat(),
                animationSpec = spring(dampingRatio = 0.84f, stiffness = 500f),
            )
        }
    }

    val containerShape = remember(cornerSweep, cornerDrop) {
        UnconventionalBottomBarShape(cornerSweep = cornerSweep, cornerDrop = cornerDrop)
    }
    // Shift the green surface slightly toward warm moss-olive green without losing its green hue
    val warmGreenSurface = lerp(
        MaterialTheme.colorScheme.surfaceContainerLow,
        if (darkTheme) Color(0xFF232817) else Color(0xFFF3F6E8),
        0.36f,
    )
    val curvedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.48f)

    Surface(
        shape = containerShape,
        color = warmGreenSurface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    val strokePx = 0.85.dp.toPx()
                    val sweepPx = cornerSweep.toPx().coerceAtMost(size.width * 0.45f)
                    val dropPx = cornerDrop.toPx().coerceAtMost(size.height * 0.6f)
                    val edgePath = UnconventionalBottomBarShape.buildTopEdgePath(size.width, sweepPx, dropPx)
                    drawPath(
                        path = edgePath,
                        color = curvedBorderColor,
                        style = Stroke(width = strokePx),
                    )
                }
                .navigationBarsPadding(),
        ) {
            Spacer(Modifier.height(6.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .height(54.dp)
                    .onSizeChanged { rowWidthPx = it.width }
                    .pointerInput(tabCount) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            if (rowWidthPx <= 0) return@awaitEachGesture
                            val slotW = rowWidthPx.toFloat() / tabCount
                            isDragging = true

                            val initialIdx = (down.position.x / slotW).toInt().coerceIn(0, tabCount - 1)
                            val initialTab = tabs[initialIdx]
                            if (initialTab != currentTabState) {
                                onSelectTabState(initialTab)
                            }
                            scope.launch {
                                indicatorPos.animateTo(
                                    targetValue = initialIdx.toFloat(),
                                    animationSpec = spring(dampingRatio = 0.84f, stiffness = 520f),
                                )
                            }

                            var moved = false
                            val touchSlop = viewConfiguration.touchSlop
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                if (!moved && abs(change.position.x - down.position.x) > touchSlop) {
                                    moved = true
                                }
                                if (moved) {
                                    change.consume()
                                    val frac = ((change.position.x - slotW * 0.5f) / slotW)
                                        .coerceIn(0f, (tabCount - 1).toFloat())
                                    val targetIdx = (change.position.x / slotW).toInt().coerceIn(0, tabCount - 1)
                                    val targetTab = tabs[targetIdx]
                                    if (targetTab != currentTabState) {
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onSelectTabState(targetTab)
                                    }
                                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                                        indicatorPos.snapTo(frac)
                                    }
                                }
                            }

                            isDragging = false
                            scope.launch {
                                indicatorPos.animateTo(
                                    targetValue = currentTabState.ordinal.toFloat(),
                                    animationSpec = spring(dampingRatio = 0.84f, stiffness = 520f),
                                )
                            }
                        }
                    },
            ) {
                // Single moving pill whose top-left / top-right corners adapt smoothly to match the container corners at either side
                if (rowWidthPx > 0) {
                    val slotWidthPx = rowWidthPx.toFloat() / tabCount
                    val slotWidthDp = with(density) { slotWidthPx.toDp() }
                    val sideSweepDp = (cornerSweep - 10.dp).coerceAtLeast(18.dp)
                    val sideDropDp = (cornerDrop - 3.dp).coerceAtLeast(18.dp)
                    val pillColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.46f)
                    Box(
                        modifier = Modifier
                            .width(slotWidthDp)
                            .height(54.dp)
                            .graphicsLayer {
                                translationX = indicatorPos.value * slotWidthPx
                            }
                            .padding(horizontal = 4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val pos = indicatorPos.value
                                    val leftWeight = (1f - pos).coerceIn(0f, 1f)
                                    val rightWeight = (pos - 1f).coerceIn(0f, 1f)
                                    shape = AdaptiveTabPillShape(
                                        leftWeight = leftWeight,
                                        rightWeight = rightWeight,
                                        baseRadius = 18.dp,
                                        sideSweep = sideSweepDp,
                                        sideDrop = sideDropDp,
                                    )
                                    clip = true
                                }
                                .background(pillColor),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxSize(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    tabs.forEach { tab ->
                        val selected = tab == currentTab
                        val tint = if (selected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .height(54.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = tab.label,
                                tint = tint,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                color = tint,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DroidSpacesHomeDashboard(
    state: MainUiState,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    onOpenApps: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val backend = state.environment.resolvedBackend
    val backendReady = backend != ResolvedBackend.NON_ROOT
    val monitorActive = RecentsSwipeMonitorService.shouldMonitor(state.settings)
    val userApps = remember(state.allApps) { state.allApps.filter { !it.isSystemApp } }
    val awakeCount = remember(userApps) { userApps.count { !it.isStopped } }
    val nappingCount = userApps.size - awakeCount

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = topContentPadding,
                bottom = bottomContentPadding,
            ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Hero Backend Status Card
        DroidSpacesCard(onClick = onOpenSettings) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(
                                if (backendReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                            ),
                    )
                    Text(
                        text = "BACKEND: ${backend.displayName.uppercase()}",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp,
                        color = if (backendReady) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    )
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.75f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                        Text(
                            text = when {
                                monitorActive -> "MONITOR"
                                backendReady -> "READY"
                                else -> "LIMITED"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.7.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
            HorizontalDivider(
                thickness = 0.75.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = "GREENIFY-REA",
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.4.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "VERSION: v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.labelMedium,
                    letterSpacing = 0.6.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // Two-Column Metric Cards
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            DroidSpacesMetricCard(
                icon = Icons.Outlined.Layers,
                value = nappingCount.toString(),
                label = "NAPPING",
                onClick = onOpenApps,
                modifier = Modifier.weight(1f),
            )
            DroidSpacesMetricCard(
                icon = Icons.Outlined.PlayCircleOutline,
                value = awakeCount.toString(),
                label = "AWAKE",
                onClick = onOpenApps,
                modifier = Modifier.weight(1f),
            )
        }

        // Device & Engine Info Card
        DroidSpacesCard {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                DroidSpacesInfoRow(
                    icon = Icons.Outlined.Memory,
                    title = "Working Mode",
                    value = "${state.settings.workingMode.displayName} (${backend.displayName})",
                )
                DroidSpacesInfoRow(
                    icon = Icons.Outlined.Shield,
                    title = "Nap Protection",
                    value = buildString {
                        append(if (state.settings.hardenedNapEnabled) "Hardened" else "Standard")
                        if (state.settings.excludeRecentsApps) append(" • Recents Guard")
                        if (state.settings.protectActiveAudioApps) append(" • Audio Guard")
                    },
                )
                DroidSpacesInfoRow(
                    icon = Icons.Outlined.Android,
                    title = "Android Version",
                    value = "${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT})",
                )
                DroidSpacesInfoRow(
                    icon = Icons.Outlined.Build,
                    title = "Architecture",
                    value = Build.SUPPORTED_ABIS.firstOrNull() ?: "aarch64",
                )
            }
        }
    }
}

@Composable
private fun DroidSpacesControlPanel(
    state: MainUiState,
    logsCount: Int,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    onNapAllAwake: () -> Unit,
    onHardenedNapChange: (Boolean) -> Unit,
    onPlayStorePresetChange: (Boolean) -> Unit,
    onWakePlayStore: () -> Unit,
    onOnePlusCameraPresetChange: (Boolean) -> Unit,
    onOpenLogsSheet: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(
                start = 16.dp,
                end = 16.dp,
                top = topContentPadding,
                bottom = bottomContentPadding,
            ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        DroidSpacesCard {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "QUICK ACTIONS",
                    style = MaterialTheme.typography.labelMedium,
                    letterSpacing = 0.8.sp,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
                Button(
                    onClick = onNapAllAwake,
                    enabled = !state.isHibernating,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Icon(Icons.Outlined.Bedtime, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Nap Awake Apps")
                }
                if (state.settings.playStoreFreezePreset) {
                    FilledTonalButton(
                        onClick = onWakePlayStore,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Enable & Open Play Store")
                    }
                }
            }
        }

        DroidSpacesCard {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Text(
                    text = "HARDENING & DEVICE PRESETS",
                    style = MaterialTheme.typography.labelMedium,
                    letterSpacing = 0.8.sp,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
                DroidSpacesToggleRow(
                    title = "Hardened Nap (One-Shot)",
                    subtitle = "Add background & job AppOps restrictions on nap (zero watcher)",
                    checked = state.settings.hardenedNapEnabled,
                    onCheckedChange = onHardenedNapChange,
                )
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                DroidSpacesToggleRow(
                    title = "Play Store Hard Freeze",
                    subtitle = "Disable com.android.vending when napped; wake on demand",
                    checked = state.settings.playStoreFreezePreset,
                    onCheckedChange = onPlayStorePresetChange,
                )
                HorizontalDivider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                DroidSpacesToggleRow(
                    title = "OnePlus Camera Preset",
                    subtitle = "Background AppOps + stop ApsService with 4s photo grace",
                    checked = state.settings.onePlusCameraPreset,
                    onCheckedChange = onOnePlusCameraPresetChange,
                )
            }
        }

        DroidSpacesCard(onClick = onOpenLogsSheet) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Terminal,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Raw Engine Logs",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "$logsCount recorded event(s)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        DroidSpacesCard(onClick = onOpenSettings) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    imageVector = Icons.Outlined.Settings,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "All Settings",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = "Privileges, themes, schedules, backup, and UI mode toggle",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun DroidSpacesCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (onClick != null) {
                    Modifier
                        .clip(RoundedCornerShape(22.dp))
                        .clickable(onClick = onClick)
                } else {
                    Modifier
                },
            ),
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            content()
        }
    }
}

@Composable
private fun DroidSpacesMetricCard(
    icon: ImageVector,
    value: String,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DroidSpacesCard(modifier = modifier, onClick = onClick) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .height(152.dp)
                .padding(20.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(28.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = value,
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    letterSpacing = 0.8.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DroidSpacesInfoRow(
    icon: ImageVector,
    title: String,
    value: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(24.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DroidSpacesToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        GreenifySwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
