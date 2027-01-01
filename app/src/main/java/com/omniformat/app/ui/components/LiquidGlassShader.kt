package com.omniformat.app.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.omniformat.app.domain.model.LiquidGlassLevel

/**
 * Original Android 13+ (API 33+) AGSL [RuntimeShader] optical liquid glass engine for OmniFormat.
 *
 * Unlike heavy milky blur masks, true optical liquid glass combines:
 * - Light crystalline blur so scrolling content remains recognizably refracted
 * - Rounded-rectangle SDF bevel edge refraction (bending light rays inward along the curved rim)
 * - Optical vibrancy boost so colors passing beneath glow cleanly without chromatic fringe
 * - Corner-weighted hairline Fresnel specular catchlight + subtle dark-mode lower-edge depth anchor
 */
internal object OmniLiquidGlassShader {

    const val AGSL_SOURCE: String = """
uniform shader uContent;
uniform float2 uSize;
uniform float uCornerRadius;
uniform float uBevelWidth;
uniform float uRefractionPx;
uniform float uSaturation;
uniform float uRimIntensity;
uniform float uMagnify;
uniform float uFresnelWidth;
uniform float uIsDark;
uniform float4 uTint;

float sdRoundedBox(float2 p, float2 halfSize, float r) {
    float2 q = abs(p) - (halfSize - float2(r));
    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 fragCoord) {
    float2 safeSize = max(uSize, float2(2.0));
    float2 halfSize = safeSize * 0.5;
    float r = clamp(uCornerRadius, 1.0, min(halfSize.x, halfSize.y));
    float2 p = fragCoord - halfSize;

    float d = sdRoundedBox(p, halfSize, r);
    float distIn = max(-d, 0.0);

    // Smooth outward unit normal via small symmetric finite differences on the SDF
    float eps = 0.75;
    float gx = sdRoundedBox(p + float2(eps, 0.0), halfSize, r) - sdRoundedBox(p - float2(eps, 0.0), halfSize, r);
    float gy = sdRoundedBox(p + float2(0.0, eps), halfSize, r) - sdRoundedBox(p - float2(0.0, eps), halfSize, r);
    float2 grad = float2(gx, gy);
    float gLen = max(length(grad), 0.0001);
    float2 n = grad / gLen;

    // Curved optical bevel profile: steep Snell-like inward bending along the perimeter wall
    float bevel = max(uBevelWidth, 1.0);
    float t = clamp(distIn / bevel, 0.0, 1.0);
    float edgeCurve = (1.0 - t) * (1.0 - t);
    float lensWeight = edgeCurve * (1.0 - 0.25 * t);

    // Subtle central convex droplet magnification + inward curved edge refraction
    float mag = max(uMagnify, 1.0);
    float2 magCoord = halfSize + p / mag;
    float2 refractShift = -n * (uRefractionPx * lensWeight);
    float2 minUv = float2(1.0);
    float2 maxUv = safeSize - float2(1.0);

    float2 uv = clamp(magCoord + refractShift, minUv, maxUv);
    float3 rgb = float3(uContent.eval(uv).rgb);

    // Optical vibrancy enhancement so colors passing beneath glow cleanly through the glass
    float luma = dot(rgb, float3(0.2126, 0.7152, 0.0722));
    rgb = clamp(mix(float3(luma), rgb, uSaturation), 0.0, 1.0);

    // Whisper-translucent glass body tint
    rgb = mix(rgb, uTint.rgb, uTint.a);

    // Whisper-fine prism_ui corner-weighted hairline specular rim (0.67-0.9dp, zero thick glass walls)
    float2 lightDir = normalize(float2(-0.62, -0.78));
    float topAlign = max(dot(n, lightDir), 0.0);
    float oppAlign = max(dot(n, -lightDir), 0.0);

    float fWidth = max(uFresnelWidth, 0.75);
    float crispRim = smoothstep(fWidth, 0.0, distIn);
    float cornerPeak = pow(topAlign, 2.4) + pow(oppAlign, 2.8) * 0.42;
    float spec = crispRim * (0.20 + 0.80 * cornerPeak) * uRimIntensity;

    rgb += float3(spec);

    if (uIsDark >= 0.5) {
        // Subtle lower-edge depth anchor in Dark mode without thick bubble shadows
        float bottomDepth = smoothstep(fWidth * 1.6, 0.0, distIn) * max(n.y, 0.0) * 0.04;
        rgb -= float3(bottomDepth);
    }

    return half4(half3(clamp(rgb, 0.0, 1.0)), 1.0);
}
"""

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun createOpticalRenderEffect(
        shader: RuntimeShader,
        widthPx: Float,
        heightPx: Float,
        cornerRadiusPx: Float,
        bevelWidthPx: Float,
        refractionPx: Float,
        saturation: Float,
        rimIntensity: Float,
        magnify: Float,
        fresnelWidthPx: Float,
        isDark: Boolean,
        tint: Color,
        blurRadiusPx: Float
    ): RenderEffect {
        shader.setFloatUniform("uSize", widthPx.coerceAtLeast(2f), heightPx.coerceAtLeast(2f))
        shader.setFloatUniform("uCornerRadius", cornerRadiusPx.coerceAtLeast(1f))
        shader.setFloatUniform("uBevelWidth", bevelWidthPx.coerceAtLeast(2f))
        shader.setFloatUniform("uRefractionPx", refractionPx.coerceAtLeast(0f))
        shader.setFloatUniform("uSaturation", saturation.coerceIn(0.8f, 1.6f))
        shader.setFloatUniform("uRimIntensity", rimIntensity.coerceIn(0f, 1f))
        shader.setFloatUniform("uMagnify", magnify.coerceIn(1f, 1.15f))
        shader.setFloatUniform("uFresnelWidth", fresnelWidthPx.coerceIn(1f, 12f))
        shader.setFloatUniform("uIsDark", if (isDark) 1f else 0f)
        shader.setFloatUniform("uTint", tint.red, tint.green, tint.blue, tint.alpha)

        val opticalEffect = RenderEffect.createRuntimeShaderEffect(shader, "uContent")
        return if (blurRadiusPx >= 0.6f) {
            val blurEffect = RenderEffect.createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP)
            RenderEffect.createChainEffect(opticalEffect, blurEffect)
        } else {
            opticalEffect
        }
    }
}

/**
 * Zero-allocation primitive-field cache for [OpticalLiquidGlassBackdrop].
 * Avoids allocating cache-key wrappers or factory lambdas on 120Hz `graphicsLayer` passes.
 */
internal class OpticalRenderEffectCache<T : Any> {
    var widthInt: Int = 0
        private set
    var heightInt: Int = 0
        private set
    var cornerPx: Float = 0f
        private set
    var bevelPx: Float = 0f
        private set
    var blurPx: Float = 0f
        private set
    var refractPx: Float = 0f
        private set
    var rimIntensity: Float = 0f
        private set
    var magnify: Float = 0f
        private set
    var saturation: Float = 0f
        private set
    var fresnelPx: Float = 0f
        private set
    var isDark: Boolean = false
        private set
    var tintArgb: Int = 0
        private set
    var cachedEffect: T? = null
        private set

    fun matches(
        widthInt: Int,
        heightInt: Int,
        cornerPx: Float,
        bevelPx: Float,
        blurPx: Float,
        refractPx: Float,
        rimIntensity: Float,
        magnify: Float,
        saturation: Float,
        fresnelPx: Float,
        isDark: Boolean,
        tintArgb: Int
    ): Boolean {
        return cachedEffect != null &&
            this.widthInt == widthInt &&
            this.heightInt == heightInt &&
            this.cornerPx == cornerPx &&
            this.bevelPx == bevelPx &&
            this.blurPx == blurPx &&
            this.refractPx == refractPx &&
            this.rimIntensity == rimIntensity &&
            this.magnify == magnify &&
            this.saturation == saturation &&
            this.fresnelPx == fresnelPx &&
            this.isDark == isDark &&
            this.tintArgb == tintArgb
    }

    fun store(
        widthInt: Int,
        heightInt: Int,
        cornerPx: Float,
        bevelPx: Float,
        blurPx: Float,
        refractPx: Float,
        rimIntensity: Float,
        magnify: Float,
        saturation: Float,
        fresnelPx: Float,
        isDark: Boolean,
        tintArgb: Int,
        effect: T
    ): T {
        this.widthInt = widthInt
        this.heightInt = heightInt
        this.cornerPx = cornerPx
        this.bevelPx = bevelPx
        this.blurPx = blurPx
        this.refractPx = refractPx
        this.rimIntensity = rimIntensity
        this.magnify = magnify
        this.saturation = saturation
        this.fresnelPx = fresnelPx
        this.isDark = isDark
        this.tintArgb = tintArgb
        this.cachedEffect = effect
        return effect
    }
}

/**
 * Real-time optical liquid glass backdrop sampled from [backdropLayer]:
 * - Android 13+ (API 33+): Full-resolution AGSL [RuntimeShader] convex magnification + bevel refraction +
 *   light crystalline blur + crisp 45° Fresnel specular rim lighting (cached across unchanged frames).
 * - Android 12 (API 31–32): High-efficiency 4x downsampled hardware Gaussian blur fallback.
 */
@Composable
internal fun OpticalLiquidGlassBackdrop(
    backdropLayer: GraphicsLayer,
    glassLevel: LiquidGlassLevel,
    isDark: Boolean,
    isDuotoneTheme: Boolean,
    tintColor: Color,
    cornerRadius: Dp,
    modifier: Modifier = Modifier,
    isMonochromeStyle: Boolean = false,
    bevelWidth: Dp = 18.dp,
    refraction: Dp = 14.dp,
    magnification: Float = 1.0f,
    blurOverride: Dp? = null,
    dispersionScale: Float = 1.0f,
    originProvider: () -> Offset = { Offset.Zero }
) {
    if (glassLevel == LiquidGlassLevel.NONE) return

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        val density = LocalDensity.current
        val runtimeShader = remember {
            runCatching { RuntimeShader(OmniLiquidGlassShader.AGSL_SOURCE) }.getOrNull()
        }
        if (runtimeShader != null) {
            val isUltra = glassLevel == LiquidGlassLevel.ULTRA

            // Restrained prism_ui frosted glass: smooth calm frost, zero chromatic rainbow edges,
            // and whisper-subtle bevel refraction only at the extreme perimeter.
            val blurPx = with(density) {
                when {
                    blurOverride != null -> blurOverride.toPx()
                    isDuotoneTheme -> 11.dp.toPx()
                    isUltra -> 9.dp.toPx()
                    else -> 12.dp.toPx()
                }
            }
            val cornerPx = with(density) { cornerRadius.toPx() }
            val bevelPx = with(density) { (if (isUltra) bevelWidth * 0.75f else bevelWidth * 0.60f).toPx() }
            val refractPx = with(density) {
                when {
                    isDuotoneTheme -> 0f
                    isUltra -> (refraction * 0.42f).toPx()
                    else -> (refraction * 0.22f).toPx()
                }
            }
            val saturation = when {
                isDuotoneTheme -> 1.02f
                isMonochromeStyle -> 1.0f
                isUltra -> 1.18f
                else -> 1.12f
            }
            val rimIntensity = when {
                isDuotoneTheme -> 0.10f
                isUltra -> if (isDark) 0.24f else 0.30f
                else -> if (isDark) 0.16f else 0.22f
            }
            val effectiveMagnify = when {
                isDuotoneTheme -> 1.0f
                isUltra -> 1f + (magnification - 1f) * 0.55f
                else -> 1f + (magnification - 1f) * 0.35f
            }
            val fresnelPx = with(density) { (if (isUltra) 0.95.dp else 0.80.dp).toPx() }
            val tintArgb = tintColor.toArgb()
            val renderEffectCache = remember(runtimeShader) {
                OpticalRenderEffectCache<ComposeRenderEffect>()
            }

            Box(
                modifier = modifier
                    .graphicsLayer {
                        if (size.width >= 2f && size.height >= 2f) {
                            val wInt = size.width.toInt()
                            val hInt = size.height.toInt()
                            val effectiveCorner = cornerPx.coerceAtMost(minOf(size.width, size.height) * 0.5f)
                            renderEffect = if (renderEffectCache.matches(
                                    widthInt = wInt,
                                    heightInt = hInt,
                                    cornerPx = effectiveCorner,
                                    bevelPx = bevelPx,
                                    blurPx = blurPx,
                                    refractPx = refractPx,
                                    rimIntensity = rimIntensity,
                                    magnify = effectiveMagnify,
                                    saturation = saturation,
                                    fresnelPx = fresnelPx,
                                    isDark = isDark,
                                    tintArgb = tintArgb
                                )
                            ) {
                                renderEffectCache.cachedEffect
                            } else {
                                val created = OmniLiquidGlassShader.createOpticalRenderEffect(
                                    shader = runtimeShader,
                                    widthPx = wInt.toFloat(),
                                    heightPx = hInt.toFloat(),
                                    cornerRadiusPx = effectiveCorner,
                                    bevelWidthPx = bevelPx,
                                    refractionPx = refractPx,
                                    saturation = saturation,
                                    rimIntensity = rimIntensity,
                                    magnify = effectiveMagnify,
                                    fresnelWidthPx = fresnelPx,
                                    isDark = isDark,
                                    tint = tintColor,
                                    blurRadiusPx = blurPx
                                ).asComposeRenderEffect()
                                renderEffectCache.store(
                                    widthInt = wInt,
                                    heightInt = hInt,
                                    cornerPx = effectiveCorner,
                                    bevelPx = bevelPx,
                                    blurPx = blurPx,
                                    refractPx = refractPx,
                                    rimIntensity = rimIntensity,
                                    magnify = effectiveMagnify,
                                    saturation = saturation,
                                    fresnelPx = fresnelPx,
                                    isDark = isDark,
                                    tintArgb = tintArgb,
                                    effect = created
                                )
                            }
                        }
                    }
                    .drawWithContent {
                        val origin = originProvider()
                        translate(left = -origin.x, top = -origin.y) {
                            drawLayer(backdropLayer)
                        }
                    }
            )
            return
        }
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        // API 31-32 hardware frosted fallback (4x downsampled for 120Hz budget)
        val downscale = 4
        val invScale = 1f / downscale.toFloat()
        val downscaledRadius = (if (glassLevel == LiquidGlassLevel.ULTRA) 18.dp else 14.dp) * invScale
        Box(
            modifier = modifier
                .layout { measurable, constraints ->
                    val fullW = if (constraints.hasBoundedWidth) constraints.maxWidth else constraints.minWidth
                    val fullH = if (constraints.hasBoundedHeight) constraints.maxHeight else constraints.minHeight
                    val smallW = ((fullW + downscale - 1) / downscale).coerceAtLeast(1)
                    val smallH = ((fullH + downscale - 1) / downscale).coerceAtLeast(1)
                    val placeable = measurable.measure(Constraints.fixed(smallW, smallH))
                    layout(fullW, fullH) {
                        placeable.placeWithLayer(0, 0) {
                            scaleX = downscale.toFloat()
                            scaleY = downscale.toFloat()
                            transformOrigin = TransformOrigin(0f, 0f)
                        }
                    }
                }
                .blur(radius = downscaledRadius.coerceAtLeast(1.dp), edgeTreatment = BlurredEdgeTreatment.Rectangle)
                .drawWithContent {
                    scale(scaleX = invScale, scaleY = invScale, pivot = Offset.Zero) {
                        val origin = originProvider()
                        translate(left = -origin.x, top = -origin.y) {
                            drawLayer(backdropLayer)
                        }
                    }
                }
        )
    }
}
