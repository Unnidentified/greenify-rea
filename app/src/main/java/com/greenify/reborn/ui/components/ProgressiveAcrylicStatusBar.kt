package com.greenify.reborn.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.blur.BlurRadiusSpec
import androidx.compose.ui.graphics.blur.BlurStop
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Computes the vertical drop offset along a tangent-continuous superellipse (`drop * (1 - (1 - u^2.2)^(1/2.2))`),
 * shared verbatim between the bottom bar Compose [Shape] and the AGSL progressive edge contour shader.
 */
fun bottomBarCornerOffsetPx(
    x: Float,
    totalWidthPx: Float,
    cornerSweepPx: Float,
    cornerDropPx: Float,
): Float {
    if (cornerSweepPx <= 0.5f || cornerDropPx <= 0.5f || totalWidthPx <= 0f) return 0f
    val edgeDistX = min(x, (totalWidthPx - x).coerceAtLeast(0f))
    val u = ((cornerSweepPx - edgeDistX) / cornerSweepPx).coerceIn(0f, 1f)
    return cornerDropPx * (1f - (1f - u.pow(2.2f)).coerceAtLeast(0f).pow(1f / 2.2f))
}

/**
 * Rounded top-border shape sitting between a tight corner (`18.dp`) and full swoop (`54.dp`),
 * leaning smoothly toward the rounder shoulder (`40.dp x 24.dp`) and paired 1:1 with edge blur.
 */
class UnconventionalBottomBarShape(
    private val cornerSweep: Dp = 40.dp,
    private val cornerDrop: Dp = 24.dp,
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val w = size.width
        val h = size.height
        val sweepPx = with(density) { cornerSweep.toPx() }.coerceAtMost(w * 0.45f)
        val dropPx = with(density) { cornerDrop.toPx() }.coerceAtMost(h * 0.6f)
        val path = buildTopEdgePath(w, sweepPx, dropPx).apply {
            lineTo(w, h)
            lineTo(0f, h)
            close()
        }
        return Outline.Generic(path)
    }

    companion object {
        fun buildTopEdgePath(widthPx: Float, sweepPx: Float, dropPx: Float): Path {
            val path = Path()
            val samples = 24
            val halfPi = (PI / 2.0).toFloat()
            path.moveTo(0f, dropPx)
            for (i in 1..samples) {
                val theta = halfPi * (i.toFloat() / samples)
                // Cosine-spaced x sample keeps high curvature precision near the vertical edge
                val x = sweepPx * (1f - cos(theta))
                val y = bottomBarCornerOffsetPx(x, widthPx, sweepPx, dropPx)
                path.lineTo(x, y)
            }
            val rightStart = (widthPx - sweepPx).coerceAtLeast(sweepPx)
            path.lineTo(rightStart, 0f)
            for (i in 1..samples) {
                val theta = halfPi * (i.toFloat() / samples)
                val x = rightStart + sweepPx * sin(theta)
                val y = bottomBarCornerOffsetPx(x, widthPx, sweepPx, dropPx)
                path.lineTo(x, y)
            }
            return path
        }
    }
}

/**
 * Dual-edge progressive blur ported from `sameerasw/essentials` (`ProgressiveBlurModifier.kt`),
 * using Jetpack Compose UI `1.13.0-alpha03`'s native `Modifier.blur { BlurRadiusSpec.verticalGradient(...) }`
 * in ONE single RenderEffect pass (top + curved, multi-step bottom border edge), paired with an
 * API 33+ floating-point C2 scrim, fine organic grain on bright & medium tones, and TPDF dithering.
 */
fun Modifier.progressiveEdgeBlur(
    topHeightPx: Float,
    bottomHeightPx: Float = 0f,
    bottomInsetPx: Float = 0f,
    bottomCornerSweepPx: Float = 0f,
    bottomCornerDropPx: Float = 0f,
    isDark: Boolean,
    enableBlur: Boolean,
    blurRadiusPx: Float = 40f,
    topFadeAlpha: Float = if (isDark) 0.56f else 0.62f,
    bottomFadeAlpha: Float = if (isDark) 0.84f else 0.78f,
    edgeTreatment: BlurredEdgeTreatment = BlurredEdgeTreatment.Rectangle,
): Modifier = composed {
    if (topHeightPx <= 0f && bottomHeightPx <= 0f) return@composed this

    val context = LocalContext.current
    val density = LocalDensity.current
    val isPowerSave = remember(context) {
        context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
    }

    val bgColor = MaterialTheme.colorScheme.background
    val activeBlur = enableBlur && !isPowerSave && blurRadiusPx > 0f
    val useShaderPass = activeBlur && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    val effectiveTopAlpha = if (activeBlur) topFadeAlpha else 0.94f
    val effectiveBottomAlpha = if (activeBlur) bottomFadeAlpha else 0.94f
    val blurRadiusDp = with(density) { blurRadiusPx.toDp() }
    var viewportWidthPx by remember { mutableStateOf(0f) }
    var viewportHeightPx by remember { mutableStateOf(0f) }

    val sizeTracker = Modifier.onSizeChanged { intSize ->
        val w = intSize.width.toFloat()
        val h = intSize.height.toFloat()
        if (w != viewportWidthPx) viewportWidthPx = w
        if (h != viewportHeightPx) viewportHeightPx = h
    }

    val blurModifier = if (activeBlur) {
        val blurSpecCache = remember(topHeightPx, bottomHeightPx, bottomInsetPx, bottomCornerDropPx, blurRadiusDp) {
            object {
                var lastSizeHeightPx: Float = -1f
                var lastSpec: BlurRadiusSpec? = null
            }
        }
        Modifier.blur {
            this.edgeTreatment = edgeTreatment
            val sizeHeightPx = size.height.toPx()
            val cached = blurSpecCache.lastSpec
            if (cached != null && blurSpecCache.lastSizeHeightPx == sizeHeightPx) {
                radius = cached
            } else {
                val spec = if (sizeHeightPx > 0f) {
                    val topFrac = (topHeightPx / sizeHeightPx).coerceIn(0f, 0.98f)
                    val bottomVisibleReachPx = (bottomHeightPx + bottomInsetPx).coerceAtLeast(0f)
                    // 5 top stops + 11 bottom stops = 16 stops (Compose max) for gradual multi-level bottom fade
                    val topSteps = 4
                    val bottomSteps = 10
                    val stops = ArrayList<BlurStop>(16)
                    if (topFrac > 0.001f) {
                        for (i in 0..topSteps) {
                            val t = i.toFloat() / topSteps
                            val s = t * t * t * (t * (t * 6f - 15f) + 10f)
                            stops.add(BlurStop(topFrac * t, blurRadiusDp * (1f - s)))
                        }
                    } else {
                        stops.add(BlurStop(0.0f, 0.dp))
                    }
                    if (bottomHeightPx > 0.5f && bottomVisibleReachPx > 0.5f) {
                        val bottomStartPx = (sizeHeightPx - bottomVisibleReachPx).coerceAtLeast(topHeightPx)
                        val bottomEndPx = (sizeHeightPx - bottomInsetPx + bottomCornerDropPx).coerceIn(bottomStartPx + 1f, sizeHeightPx)
                        val spanPx = (bottomEndPx - bottomStartPx).coerceAtLeast(1f)
                        for (i in 0..bottomSteps) {
                            val t = i.toFloat() / bottomSteps
                            val smooth = t * t * t * (t * (t * 6f - 15f) + 10f)
                            // Concave power ramp guarantees multi-level faint blur entry before deepening
                            val ramp = smooth.pow(1.65f)
                            val frac = ((bottomStartPx + spanPx * t) / sizeHeightPx).coerceIn(0f, 1f)
                            if (stops.lastOrNull()?.fraction?.let { frac > it + 0.0005f } != false) {
                                stops.add(BlurStop(frac, blurRadiusDp * ramp))
                            }
                        }
                        if ((stops.lastOrNull()?.fraction ?: 0f) < 0.999f) {
                            stops.add(BlurStop(1.0f, blurRadiusDp))
                        }
                    } else if ((stops.lastOrNull()?.fraction ?: 0f) < 0.999f) {
                        stops.add(BlurStop(1.0f, 0.dp))
                    }
                    BlurRadiusSpec.verticalGradient(stops.take(16))
                } else {
                    BlurRadiusSpec.verticalGradient(startRadius = blurRadiusDp, endRadius = 0.dp)
                }
                blurSpecCache.lastSizeHeightPx = sizeHeightPx
                blurSpecCache.lastSpec = spec
                radius = spec
            }
        }
    } else {
        Modifier
    }

    val fallbackGradientModifier = if (!useShaderPass) {
        Modifier.drawWithContent {
            drawContent()
            if (topHeightPx > 0f) {
                val topBrush = if (activeBlur) {
                    Brush.verticalGradient(
                        colors = listOf(bgColor.copy(alpha = effectiveTopAlpha), Color.Transparent),
                        endY = topHeightPx.coerceAtMost(size.height),
                    )
                } else {
                    Brush.verticalGradient(
                        0.0f to bgColor.copy(alpha = 0.94f),
                        0.55f to bgColor.copy(alpha = 0.72f),
                        1.0f to Color.Transparent,
                        endY = topHeightPx.coerceAtMost(size.height),
                    )
                }
                drawRect(brush = topBrush)
            }
            if (bottomHeightPx > 0f) {
                val barTop = (size.height - bottomInsetPx).coerceAtLeast(0f)
                val startY = (barTop - bottomHeightPx).coerceAtLeast(0f)
                val bottomBrush = Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.5f to bgColor.copy(alpha = effectiveBottomAlpha * 0.36f),
                    1.0f to bgColor.copy(alpha = effectiveBottomAlpha),
                    startY = startY,
                    endY = (barTop + bottomCornerDropPx).coerceAtMost(size.height),
                )
                drawRect(brush = bottomBrush)
            }
        }
    } else {
        Modifier
    }

    val shaderModifier = if (useShaderPass && viewportHeightPx > 0f && viewportWidthPx > 0f) {
        rememberEdgeGrainModifier(
            viewWidthPx = viewportWidthPx,
            viewHeightPx = viewportHeightPx,
            topHeightPx = topHeightPx,
            bottomHeightPx = bottomHeightPx,
            bottomInsetPx = bottomInsetPx,
            bottomCornerSweepPx = bottomCornerSweepPx,
            bottomCornerDropPx = bottomCornerDropPx,
            bgColor = bgColor,
            topAlpha = effectiveTopAlpha,
            bottomAlpha = effectiveBottomAlpha,
            isDark = isDark,
        )
    } else {
        Modifier
    }

    this
        .then(sizeTracker)
        .then(shaderModifier)
        .then(blurModifier)
        .then(fallbackGradientModifier)
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun Modifier.rememberEdgeGrainModifier(
    viewWidthPx: Float,
    viewHeightPx: Float,
    topHeightPx: Float,
    bottomHeightPx: Float,
    bottomInsetPx: Float,
    bottomCornerSweepPx: Float,
    bottomCornerDropPx: Float,
    bgColor: Color,
    topAlpha: Float,
    bottomAlpha: Float,
    isDark: Boolean,
): Modifier = composed {
    val renderEffect = remember(
        viewWidthPx,
        viewHeightPx,
        topHeightPx,
        bottomHeightPx,
        bottomInsetPx,
        bottomCornerSweepPx,
        bottomCornerDropPx,
        bgColor,
        topAlpha,
        bottomAlpha,
        isDark,
    ) {
        val shader = RuntimeShader(PROGRESSIVE_EDGE_GRAIN_SHADER).apply {
            setFloatUniform("viewWidth", viewWidthPx.coerceAtLeast(1f))
            setFloatUniform("viewHeight", viewHeightPx.coerceAtLeast(1f))
            setFloatUniform("topHeight", topHeightPx.coerceAtLeast(0f))
            setFloatUniform("bottomHeight", bottomHeightPx.coerceAtLeast(0f))
            setFloatUniform("bottomInset", bottomInsetPx.coerceAtLeast(0f))
            setFloatUniform("bottomCornerSweep", bottomCornerSweepPx.coerceAtLeast(0f))
            setFloatUniform("bottomCornerDrop", bottomCornerDropPx.coerceAtLeast(0f))
            setFloatUniform("bgColor", bgColor.red, bgColor.green, bgColor.blue)
            setFloatUniform("topAlpha", topAlpha)
            setFloatUniform("bottomAlpha", bottomAlpha)
            setFloatUniform("isDark", if (isDark) 1f else 0f)
        }
        RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }

    Modifier.graphicsLayer {
        this.renderEffect = renderEffect
    }
}

private const val PROGRESSIVE_EDGE_GRAIN_SHADER = """
    uniform shader content;
    uniform float viewWidth;
    uniform float viewHeight;
    uniform float topHeight;
    uniform float bottomHeight;
    uniform float bottomInset;
    uniform float bottomCornerSweep;
    uniform float bottomCornerDrop;
    uniform float3 bgColor;
    uniform float topAlpha;
    uniform float bottomAlpha;
    uniform float isDark;

    float smootherstep(float x) {
        float t = clamp(x, 0.0, 1.0);
        return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);
    }

    float hash21(float2 p) {
        float3 p3 = fract(float3(p.xyx) * float3(0.1031, 0.1030, 0.0973));
        p3 += dot(p3, p3.yzx + 33.33);
        return fract((p3.x + p3.y) * p3.z);
    }

    float valueNoise(float2 p) {
        float2 i = floor(p);
        float2 f = fract(p);
        float2 u = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);

        float a = hash21(i);
        float b = hash21(i + float2(1.0, 0.0));
        float c = hash21(i + float2(0.0, 1.0));
        float d = hash21(i + float2(1.0, 1.0));

        return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
    }

    float ign(float2 p) {
        float3 magic = float3(0.06711056, 0.00583715, 52.9829189);
        return fract(magic.z * fract(dot(p, magic.xy)));
    }

    half4 main(float2 fragCoord) {
        half4 src = content.eval(fragCoord);

        bool inTop = topHeight > 0.5 && fragCoord.y < topHeight;

        float edgeDistX = min(fragCoord.x, max(viewWidth - fragCoord.x, 0.0));
        float cornerU = bottomCornerSweep > 0.5
            ? clamp((bottomCornerSweep - edgeDistX) / bottomCornerSweep, 0.0, 1.0)
            : 0.0;
        float cornerOffset = bottomCornerDrop * (1.0 - pow(max(1.0 - pow(cornerU, 2.2), 0.0), 1.0 / 2.2));
        float barTopY = (viewHeight - bottomInset) + cornerOffset;
        float bottomBlurStartY = barTopY - bottomHeight;
        bool inBottom = bottomHeight > 0.5 && fragCoord.y > bottomBlurStartY;

        if (!inTop && !inBottom) {
            return src;
        }

        float blurFactor = 0.0;
        float targetAlpha = 0.0;
        float grainFactor = 0.0;
        if (inTop) {
            float progress = clamp(fragCoord.y / max(topHeight, 1.0), 0.0, 1.0);
            blurFactor = 1.0 - smootherstep(progress);
            targetAlpha = topAlpha;
            grainFactor = pow(blurFactor, 0.85);
        }
        if (inBottom) {
            float progress = clamp((fragCoord.y - bottomBlurStartY) / max(bottomHeight, 1.0), 0.0, 1.0);
            float bf = pow(smootherstep(progress), 1.45);
            if (bf > blurFactor) {
                blurFactor = bf;
                targetAlpha = bottomAlpha;
                // Keep bottom grain progressive: invisible at onset, gradually blooming into deeper blur levels
                grainFactor = smoothstep(0.04, 0.92, bf) * pow(bf, 1.45);
            }
        }
        if (blurFactor <= 0.0005) {
            return src;
        }

        float alpha = clamp(float(src.a), 0.0, 1.0);
        float3 unpremul = alpha > 0.001 ? clamp(float3(src.rgb) / alpha, 0.0, 1.0) : bgColor;

        float luma = dot(unpremul, float3(0.2126, 0.7152, 0.0722));
        float bgLuma = dot(bgColor, float3(0.2126, 0.7152, 0.0722));
        float colorDelta = length(unpremul - bgColor);
        float contrast = max(abs(luma - bgLuma), colorDelta * 0.85);

        float surfaceMask = isDark > 0.5
            ? smoothstep(0.022, 0.13, contrast)
            : smoothstep(0.020, 0.14, contrast);

        float scrimAlpha = targetAlpha * blurFactor;
        float3 col = mix(unpremul, bgColor, scrimAlpha);

        if (surfaceMask > 0.001 && grainFactor > 0.001) {
            float coarse = valueNoise(fragCoord / 1.45) - 0.5;
            float fine = valueNoise(fragCoord / 0.92 + float2(17.3, 41.9)) - 0.5;
            float organicGrain = coarse * 0.50 + fine * 0.50;
            float toneScale = mix(0.48, 1.0, smoothstep(0.10, 0.48, contrast));
            float grainAmp = (isDark > 0.5 ? 0.115 : 0.095) * toneScale;
            float gate = surfaceMask * grainFactor;
            col = clamp(col + organicGrain * grainAmp * gate, 0.0, 1.0);
        }

        float n1 = ign(fragCoord);
        float n2 = ign(fragCoord + float2(13.37, 29.71));
        float tpdf = n1 - n2;
        float ditherEnvelope = smoothstep(0.0, 0.04, blurFactor);
        col = clamp(col + tpdf * (1.75 / 255.0) * ditherEnvelope, 0.0, 1.0);

        return half4(half3(col) * alpha, alpha);
    }
"""
