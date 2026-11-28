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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.blur.BlurRadiusSpec
import androidx.compose.ui.graphics.blur.BlurStop
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp

/**
 * Dual-edge progressive blur ported from `sameerasw/essentials` (`ProgressiveBlurModifier.kt`),
 * using Jetpack Compose UI `1.13.0-alpha03`'s native `Modifier.blur { BlurRadiusSpec.verticalGradient(...) }`
 * in ONE single RenderEffect pass (top + optional tiny bottom border edge), paired with an API 33+
 * floating-point C2 scrim, fine organic grain on bright & medium tones, and TPDF dithering.
 */
fun Modifier.progressiveEdgeBlur(
    topHeightPx: Float,
    bottomHeightPx: Float = 0f,
    isDark: Boolean,
    enableBlur: Boolean,
    blurRadiusPx: Float = 40f,
    topFadeAlpha: Float = if (isDark) 0.56f else 0.62f,
    bottomFadeAlpha: Float = if (isDark) 0.88f else 0.82f,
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
    var viewportHeightPx by remember { mutableStateOf(0f) }

    val sizeTracker = Modifier.onSizeChanged { intSize ->
        val h = intSize.height.toFloat()
        if (h != viewportHeightPx) viewportHeightPx = h
    }

    val blurModifier = if (activeBlur) {
        val blurSpecCache = remember(topHeightPx, bottomHeightPx, blurRadiusDp) {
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
                    val bottomFrac = (bottomHeightPx / sizeHeightPx).coerceIn(0f, (0.98f - topFrac).coerceAtLeast(0f))
                    // Keep stop count compact (max 10 stops) so Compose variable blur evaluates fast
                    val topSteps = 4
                    val bottomSteps = 3
                    val stops = ArrayList<BlurStop>(10)
                    if (topFrac > 0.001f) {
                        for (i in 0..topSteps) {
                            val t = i.toFloat() / topSteps
                            val s = t * t * t * (t * (t * 6f - 15f) + 10f)
                            stops.add(BlurStop(topFrac * t, blurRadiusDp * (1f - s)))
                        }
                    } else {
                        stops.add(BlurStop(0.0f, 0.dp))
                    }
                    if (bottomFrac > 0.001f) {
                        val bottomStartFrac = (1f - bottomFrac).coerceAtLeast(topFrac)
                        for (i in 0..bottomSteps) {
                            val t = i.toFloat() / bottomSteps
                            val s = t * t * t * (t * (t * 6f - 15f) + 10f)
                            val frac = (bottomStartFrac + bottomFrac * t).coerceIn(0f, 1f)
                            if (stops.lastOrNull()?.fraction?.let { frac > it + 0.0005f } != false) {
                                stops.add(BlurStop(frac, blurRadiusDp * s))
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
                val startY = (size.height - bottomHeightPx).coerceAtLeast(0f)
                val bottomBrush = Brush.verticalGradient(
                    0.0f to Color.Transparent,
                    0.5f to bgColor.copy(alpha = effectiveBottomAlpha * 0.45f),
                    1.0f to bgColor.copy(alpha = effectiveBottomAlpha),
                    startY = startY,
                    endY = size.height,
                )
                drawRect(brush = bottomBrush)
            }
        }
    } else {
        Modifier
    }

    val shaderModifier = if (useShaderPass && viewportHeightPx > 0f) {
        rememberEdgeGrainModifier(
            viewHeightPx = viewportHeightPx,
            topHeightPx = topHeightPx,
            bottomHeightPx = bottomHeightPx,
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
    viewHeightPx: Float,
    topHeightPx: Float,
    bottomHeightPx: Float,
    bgColor: Color,
    topAlpha: Float,
    bottomAlpha: Float,
    isDark: Boolean,
): Modifier = composed {
    val renderEffect = remember(viewHeightPx, topHeightPx, bottomHeightPx, bgColor, topAlpha, bottomAlpha, isDark) {
        val shader = RuntimeShader(PROGRESSIVE_EDGE_GRAIN_SHADER).apply {
            setFloatUniform("viewHeight", viewHeightPx.coerceAtLeast(1f))
            setFloatUniform("topHeight", topHeightPx.coerceAtLeast(0f))
            setFloatUniform("bottomHeight", bottomHeightPx.coerceAtLeast(0f))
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
    uniform float viewHeight;
    uniform float topHeight;
    uniform float bottomHeight;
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

        float bottomStart = viewHeight - bottomHeight;
        bool inTop = topHeight > 0.5 && fragCoord.y < topHeight;
        bool inBottom = bottomHeight > 0.5 && fragCoord.y > bottomStart;
        if (!inTop && !inBottom) {
            return src;
        }

        float blurFactor = 0.0;
        float targetAlpha = 0.0;
        if (inTop) {
            float progress = clamp(fragCoord.y / max(topHeight, 1.0), 0.0, 1.0);
            blurFactor = 1.0 - smootherstep(progress);
            targetAlpha = topAlpha;
        }
        if (inBottom) {
            float progress = clamp((fragCoord.y - bottomStart) / max(bottomHeight, 1.0), 0.0, 1.0);
            float bf = smootherstep(progress);
            if (bf > blurFactor) {
                blurFactor = bf;
                targetAlpha = bottomAlpha;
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

        if (surfaceMask > 0.001) {
            float coarse = valueNoise(fragCoord / 1.45) - 0.5;
            float fine = valueNoise(fragCoord / 0.92 + float2(17.3, 41.9)) - 0.5;
            float organicGrain = coarse * 0.50 + fine * 0.50;
            float toneScale = mix(0.48, 1.0, smoothstep(0.10, 0.48, contrast));
            float grainAmp = (isDark > 0.5 ? 0.115 : 0.095) * toneScale;
            float gate = surfaceMask * pow(blurFactor, 0.75);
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
