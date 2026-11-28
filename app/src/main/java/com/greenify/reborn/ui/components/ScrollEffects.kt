package com.greenify.reborn.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.greenify.reborn.model.EnvironmentStatus
import com.greenify.reborn.model.ResolvedBackend
import com.greenify.reborn.model.StandbyBucket
import com.greenify.reborn.model.WorkingMode

/**
 * Fades horizontally scrollable pill rows cleanly along screen/container borders.
 */
fun Modifier.fadingHorizontalEdges(
    scrollState: ScrollState,
    fadeWidth: Dp = 24.dp,
): Modifier = this
    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    .drawWithContent {
        drawContent()
        val fadePx = fadeWidth.toPx().coerceAtMost(size.width * 0.25f)
        if (fadePx <= 0f || size.width <= 0f) return@drawWithContent

        val leftAlpha = (scrollState.value / fadePx).coerceIn(0f, 1f)
        if (leftAlpha > 0.01f) {
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to Color.Black.copy(alpha = 1f - leftAlpha),
                    1f to Color.Black,
                    startX = 0f,
                    endX = fadePx,
                ),
                size = Size(fadePx, size.height),
                blendMode = BlendMode.DstIn,
            )
        }

        val remaining = (scrollState.maxValue - scrollState.value).toFloat()
        val rightAlpha = (remaining / fadePx).coerceIn(0f, 1f)
        if (rightAlpha > 0.01f) {
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to Color.Black,
                    1f to Color.Black.copy(alpha = 1f - rightAlpha),
                    startX = size.width - fadePx,
                    endX = size.width,
                ),
                topLeft = Offset(size.width - fadePx, 0f),
                size = Size(fadePx, size.height),
                blendMode = BlendMode.DstIn,
            )
        }
    }

/**
 * Observes scroll direction of a [LazyListState] using anchor hysteresis so overscroll
 * bounces at the top/bottom never cause false menu-bar label flicker.
 */
@Composable
fun ObserveScrollCollapse(
    listState: LazyListState,
    onCollapseChange: (Boolean) -> Unit,
) {
    val currentCallback by rememberUpdatedState(onCollapseChange)
    val density = LocalDensity.current
    val downThresholdPx = with(density) { 12.dp.roundToPx() }
    val upThresholdPx = with(density) { 10.dp.roundToPx() }
    val topPinPx = with(density) { 12.dp.roundToPx() }

    LaunchedEffect(listState) {
        var anchorIndex = listState.firstVisibleItemIndex
        var anchorOffset = listState.firstVisibleItemScrollOffset
        var collapsed = false

        snapshotFlow {
            listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset
        }.collect { (idx, off) ->
            if (idx == 0 && off <= topPinPx) {
                anchorIndex = idx
                anchorOffset = off
                if (collapsed) {
                    collapsed = false
                    currentCallback(false)
                }
                return@collect
            }

            if (!collapsed) {
                val movedUp = idx < anchorIndex || (idx == anchorIndex && off < anchorOffset)
                if (movedUp) {
                    anchorIndex = idx
                    anchorOffset = off
                } else {
                    val movedDownEnough = idx > anchorIndex ||
                        (idx == anchorIndex && off - anchorOffset > downThresholdPx)
                    if (movedDownEnough) {
                        collapsed = true
                        anchorIndex = idx
                        anchorOffset = off
                        currentCallback(true)
                    }
                }
            } else {
                val movedDown = idx > anchorIndex || (idx == anchorIndex && off > anchorOffset)
                if (movedDown) {
                    anchorIndex = idx
                    anchorOffset = off
                } else {
                    val movedUpEnough = idx < anchorIndex ||
                        (idx == anchorIndex && anchorOffset - off > upThresholdPx)
                    if (movedUpEnough) {
                        collapsed = false
                        anchorIndex = idx
                        anchorOffset = off
                        currentCallback(false)
                    }
                }
            }
        }
    }
}

/**
 * Provides smooth single-spring boundary bounce for [LazyColumn] lists, including a tiny
 * top fling cushion when scrolling back up from bottom to top without triggering pull-to-refresh.
 */
@Composable
fun rememberBoundaryBounceOffset(
    listState: LazyListState,
    allowTopDragBounce: Boolean,
    enabled: Boolean = true,
    isPullToRefreshActive: () -> Boolean = { false },
): Pair<NestedScrollConnection, () -> Float> {
    if (!enabled) {
        val noOpConnection = remember { object : NestedScrollConnection {} }
        return noOpConnection to { 0f }
    }

    val density = LocalDensity.current
    val maxBouncePx = with(density) { 56.dp.toPx() }
    val minFlingVelPx = with(density) { 260.dp.toPx() }
    val maxFlingVelPx = with(density) { 860.dp.toPx() }
    val bounceAnim = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var settleJob by remember { mutableStateOf<Job?>(null) }

    val connection = remember(listState, maxBouncePx, minFlingVelPx, maxFlingVelPx, allowTopDragBounce) {
        val settleSpec = spring<Float>(
            dampingRatio = 0.60f,
            stiffness = 240f,
        )
        val flingCushionSpec = spring<Float>(
            dampingRatio = 0.50f,
            stiffness = 220f,
        )
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                val current = bounceAnim.value
                if (current < 0f && available.y > 0f) {
                    settleJob?.cancel()
                    val consumed = available.y.coerceAtMost(-current)
                    val next = (current + consumed).coerceAtMost(0f)
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { bounceAnim.snapTo(next) }
                    return Offset(0f, consumed)
                }
                if (allowTopDragBounce && current > 0f && available.y < 0f) {
                    settleJob?.cancel()
                    val consumed = available.y.coerceAtLeast(-current)
                    val next = (current + consumed).coerceAtLeast(0f)
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { bounceAnim.snapTo(next) }
                    return Offset(0f, consumed)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                if (!listState.canScrollForward && available.y < 0f) {
                    settleJob?.cancel()
                    val next = (bounceAnim.value + available.y * 0.42f).coerceIn(-maxBouncePx, 0f)
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { bounceAnim.snapTo(next) }
                    return Offset(0f, available.y)
                }
                if (allowTopDragBounce && !listState.canScrollBackward && available.y > 0f) {
                    settleJob?.cancel()
                    val next = (bounceAnim.value + available.y * 0.42f).coerceIn(0f, maxBouncePx)
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { bounceAnim.snapTo(next) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                if (bounceAnim.value != 0f) {
                    settleJob?.cancel()
                    val carryVel = available.y.coerceIn(-maxFlingVelPx, maxFlingVelPx)
                    settleJob = scope.launch {
                        bounceAnim.animateTo(0f, settleSpec, initialVelocity = carryVel)
                    }
                    return Velocity.Zero
                }
                // Lively elastic top cushion bounce when flinging upward from bottom -> top (separate from PullToRefresh)
                if (available.y > 15f && !listState.canScrollBackward && !isPullToRefreshActive()) {
                    settleJob?.cancel()
                    val initVel = (available.y * 0.55f).coerceIn(minFlingVelPx, maxFlingVelPx)
                    settleJob = scope.launch {
                        bounceAnim.snapTo(0f)
                        bounceAnim.animateTo(0f, flingCushionSpec, initialVelocity = initVel)
                    }
                    return Velocity(0f, available.y)
                }
                if (available.y < -15f && !listState.canScrollForward) {
                    settleJob?.cancel()
                    val initVel = (available.y * 0.55f).coerceIn(-maxFlingVelPx, -minFlingVelPx)
                    settleJob = scope.launch {
                        bounceAnim.snapTo(0f)
                        bounceAnim.animateTo(0f, flingCushionSpec, initialVelocity = initVel)
                    }
                    return Velocity(0f, available.y)
                }
                return Velocity.Zero
            }
        }
    }

    return connection to { bounceAnim.value }
}

