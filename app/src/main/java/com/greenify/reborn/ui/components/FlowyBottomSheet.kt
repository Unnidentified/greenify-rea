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
 * In-window flowy bottom sheet overlay that runs inside MainActivity's edge-to-edge surface,
 * eliminating Dialog window startup/close hitches and guaranteeing transparent system bars.
 */
@Composable
fun <T : Any> FlowyBottomSheet(
    targetState: T?,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.(T) -> Unit,
) {
    var retainedState by remember { mutableStateOf(targetState) }
    if (targetState != null) {
        retainedState = targetState
    }
    val activeState = retainedState ?: return

    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f, visibilityThreshold = 0.0005f) }
    var sheetHeightPx by remember { mutableFloatStateOf(0f) }
    var pendingDismissVelocity by remember { mutableFloatStateOf(0f) }

    val openSpring = remember {
        spring<Float>(
            dampingRatio = 0.90f,
            stiffness = 420f,
            visibilityThreshold = 0.0005f,
        )
    }
    val closeSpring = remember {
        spring<Float>(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = 340f,
            visibilityThreshold = 0.0005f,
        )
    }

    val isShowing = targetState != null
    LaunchedEffect(isShowing) {
        if (isShowing) {
            pendingDismissVelocity = 0f
            // Let first composition + layout measure finish offscreen before starting the open spring clock.
            if (sheetHeightPx <= 0f) {
                snapshotFlow { sheetHeightPx }.first { it > 0f }
            }
            withFrameNanos { }
            progress.animateTo(1f, openSpring)
        } else {
            val initVel = pendingDismissVelocity
            pendingDismissVelocity = 0f
            progress.animateTo(0f, closeSpring, initialVelocity = initVel)
            retainedState = null
        }
    }

    BackHandler(enabled = isShowing) {
        onDismissRequest()
    }

    val nestedScrollConnection = remember(onDismissRequest) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput) return Offset.Zero
                val h = sheetHeightPx.coerceAtLeast(1f)
                // Only intercept if sheet is already pulled partway down
                if (progress.value < 0.999f) {
                    val delta = -available.y / h
                    val next = (progress.value + delta).coerceIn(0f, 1f)
                    val consumedY = (progress.value - next) * h
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.snapTo(next) }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                if (source == NestedScrollSource.UserInput && available.y > 0f) {
                    val h = sheetHeightPx.coerceAtLeast(1f)
                    val next = (progress.value - available.y / h).coerceIn(0f, 1f)
                    scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.snapTo(next) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (progress.value < 0.999f) {
                    val h = sheetHeightPx.coerceAtLeast(1f)
                    if (available.y > 750f || progress.value < 0.72f) {
                        pendingDismissVelocity = (-available.y / h).coerceAtMost(0f)
                        onDismissRequest()
                    } else {
                        progress.animateTo(1f, openSpring)
                    }
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        // Soft dim scrim that tracks exact sheet progress
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = progress.value.coerceIn(0f, 1f) }
                .background(Color.Black.copy(alpha = 0.46f))
                .pointerInput(isShowing) {
                    if (isShowing) {
                        detectTapGestures { onDismissRequest() }
                    }
                },
        )

        Surface(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(top = 10.dp)
                .onSizeChanged { sheetHeightPx = it.height.toFloat() }
                .graphicsLayer {
                    val h = size.height
                    translationY = if (h > 0f) {
                        (1f - progress.value.coerceIn(0f, 1f)) * h
                    } else {
                        4000f
                    }
                }
                .nestedScroll(nestedScrollConnection)
                // Handle vertical swipe-to-dismiss from handle, header, or any non-scrollable surface area
                .pointerInput(isShowing) {
                    if (!isShowing) return@pointerInput
                    val tracker = VelocityTracker()
                    detectVerticalDragGestures(
                        onDragStart = { tracker.resetTracking() },
                        onVerticalDrag = { change, dragAmount ->
                            change.consume()
                            tracker.addPosition(change.uptimeMillis, change.position)
                            val h = sheetHeightPx.coerceAtLeast(1f)
                            val next = (progress.value - dragAmount / h).coerceIn(0f, 1f)
                            scope.launch(start = CoroutineStart.UNDISPATCHED) { progress.snapTo(next) }
                        },
                        onDragEnd = {
                            val h = sheetHeightPx.coerceAtLeast(1f)
                            val vy = tracker.calculateVelocity().y
                            if (vy > 750f || progress.value < 0.72f) {
                                pendingDismissVelocity = (-vy / h).coerceAtMost(0f)
                                onDismissRequest()
                            } else {
                                scope.launch { progress.animateTo(1f, openSpring) }
                            }
                        },
                        onDragCancel = {
                            scope.launch { progress.animateTo(1f, openSpring) }
                        },
                    )
                }
                // Consume taps on empty sheet surface so they do not pass to scrim behind
                .pointerInput(Unit) { detectTapGestures { } },
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Visual drag handle
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp, bottom = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(38.dp)
                            .height(4.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.36f)),
                    )
                }

                content(activeState)
            }
        }
    }
}

