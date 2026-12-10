package com.core.veyraview.ui.viewer

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.collection.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import com.core.veyraview.data.FolderCover

internal data class ViewerAdjustments(
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val gamma: Float = 1f,
    val shadows: Float = 0f,
    val highlights: Float = 0f,
) {
    companion object {
        val Original = ViewerAdjustments()
    }
}

internal class ViewerAdjustmentState {
    var manual by mutableStateOf(ViewerAdjustments.Original)
        private set
    var automatic by mutableStateOf(false)
    var algorithm by mutableStateOf(EnhancementAlgorithm.AdaptiveLut)
    var strength by mutableFloatStateOf(1f)
    val analysisCache = LruCache<EnhancementCacheKey, AnalyzedEnhancement>(8)

    fun change(values: ViewerAdjustments) {
        manual = values
    }

    fun reset() {
        manual = ViewerAdjustments.Original
        automatic = false
        strength = 1f
    }

    fun effective(auto: EnhancementResult?, autoStrength: Float = if (automatic) strength else 0f): ViewerAdjustment {
        return if (auto != null && autoStrength > 0f) ViewerAdjustment(manual, auto, autoStrength)
        else ViewerAdjustment(manual, strength = strength)
    }
}

internal data class ViewerAdjustment(
    val manual: ViewerAdjustments,
    val auto: EnhancementResult? = null,
    val strength: Float = 1f,
)

@Composable
internal fun ViewerAdjustmentState.rememberDisplayedAdjustment(
    cover: FolderCover,
    result: EnhancementResult?,
): ViewerAdjustment {
    val target = result.takeIf { automatic }
    if (algorithm.spatial) {
        // A seek, cut or large movement invalidates the previous coordinate-dependent result.
        val opacity = remember(cover, algorithm, target == null) { Animatable(0f) }
        LaunchedEffect(opacity) {
            if (target != null) opacity.animateTo(1f, tween(150, easing = FastOutSlowInEasing))
        }
        return effective(target, strength * opacity.value)
    }
    val opacity = remember(cover) { Animatable(0f) }
    var displayed by remember(cover) { mutableStateOf<EnhancementResult?>(null) }
    var lastStrength by remember(cover) { mutableFloatStateOf(strength) }
    val displayedStrength = if (target == null) lastStrength else strength
    SideEffect { if (target != null) lastStrength = displayedStrength }
    LaunchedEffect(opacity, target) {
        if (target != null) displayed = target
        val targetOpacity = if (target == null) 0f else 1f
        if (opacity.value != targetOpacity) {
            opacity.animateTo(targetOpacity, tween(200, easing = FastOutSlowInEasing))
        }
        if (target == null) displayed = null
    }
    return effective(displayed, displayedStrength * opacity.value)
}

@Composable
internal fun rememberViewerAdjustmentEffect(
    values: ViewerAdjustment,
    hdr: Boolean,
    transitionKey: Any?,
    width: Float,
    height: Float,
    sourceSize: android.util.Size? = null,
    onSpatialFailure: (Throwable) -> Unit = {},
): RenderEffect? {
    if (Build.VERSION.SDK_INT < 33) return null
    val result = values.auto
    val blend = remember(transitionKey, result == null) { Animatable(1f) }
    var current by remember(blend) { mutableStateOf(result) }
    var previous by remember(blend) { mutableStateOf<EnhancementResult?>(null) }
    LaunchedEffect(blend, result) {
        if (result == current) return@LaunchedEffect
        if (transitionKey != null && current != null && result != null) {
            previous = current
            blend.snapTo(0f)
            current = result
            blend.animateTo(1f, tween(320))
        } else {
            current = result
        }
        previous = null
    }

    val auto = if (transitionKey == null || result == null) result else current
    val from = previous.takeIf { auto != null && transitionKey != null && result != null }
    val fraction = if (from != null) blend.value else 1f
    if (!values.hasEffect(auto, from)) return null
    val kind = adjustmentShaderKind(hdr, auto, from)
    val renderer = remember(kind) { adjustmentRenderAttempt(auto?.spatial != null) { AdjustmentRenderer(kind) } }
    val effect = remember(renderer, values.manual, values.strength, auto, from, fraction, width, height, sourceSize) {
        renderer.mapCatchingSpatial(auto?.spatial) {
            it.effect(values.manual, values.strength, auto, from, fraction, width, height, sourceSize)
        }
    }
    effect.exceptionOrNull()?.let { error -> SideEffect { onSpatialFailure(error) } }
    return effect.getOrNull()
}

internal fun ViewerAdjustment.hasEffect(auto: EnhancementResult? = this.auto, from: EnhancementResult? = null) =
    (auto != null && auto != EnhancementResult()) || from != null || manual != ViewerAdjustments.Original

internal fun adjustmentShaderKind(
    hdr: Boolean,
    auto: EnhancementResult?,
    from: EnhancementResult? = null,
): AdjustmentShaderKind = when {
    hdr -> AdjustmentShaderKind.Hdr
    auto?.spatial?.algorithm == EnhancementAlgorithm.HdrNet -> AdjustmentShaderKind.HdrNet
    auto?.spatial?.algorithm == EnhancementAlgorithm.SvdLut -> AdjustmentShaderKind.SvdLut
    auto?.lut != null && from?.lut != null -> AdjustmentShaderKind.LutBlend
    auto?.lut != null -> AdjustmentShaderKind.Lut
    auto?.localContrast != null -> AdjustmentShaderKind.LocalContrast
    else -> AdjustmentShaderKind.Sdr
}

internal enum class AdjustmentShaderKind { Sdr, Hdr, LocalContrast, Lut, LutBlend, HdrNet, SvdLut }

internal inline fun <T> adjustmentRenderAttempt(canFallback: Boolean, render: () -> T): Result<T> = try {
    Result.success(render())
} catch (error: RuntimeException) {
    if (!canFallback) throw error
    Result.failure(error)
} catch (error: OutOfMemoryError) {
    if (!canFallback) throw error
    Result.failure(error)
}

private inline fun <T, R> Result<T>.mapCatchingSpatial(spatial: SpatialEnhancement?, render: (T) -> R): Result<R> =
    fold({ value -> adjustmentRenderAttempt(spatial != null) { render(value) } }, { Result.failure(it) })

@RequiresApi(33)
internal class AdjustmentRenderer(
    private val kind: AdjustmentShaderKind,
    private val hdrPhoto: HdrPhotoSource? = null,
) {
    private val shader: RuntimeShader = RuntimeShader(adjustmentShaderSource(kind, hdrPhoto != null))
    private var atlas: Bitmap? = null
    private var oldAtlas: Bitmap? = null
    private var guide: FloatArray? = null

    fun effect(
        manual: ViewerAdjustments,
        strength: Float,
        auto: EnhancementResult?,
        from: EnhancementResult?,
        fraction: Float,
        width: Float,
        height: Float,
        sourceSize: android.util.Size? = null,
    ): RenderEffect {
        updateUniforms(manual, strength, auto, from, fraction, width, height, sourceSize)
        return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "source").asComposeRenderEffect()
    }

    fun setBitmapSource(source: BitmapShader) {
        shader.setInputShader("source", source)
        hdrPhoto?.let {
            if (it.baseMode > 0f) shader.setInputBuffer("sdrBase", source)
            else shader.setInputShader("sdrBase", source)
            shader.setFloatUniform("hdrBaseMode", it.baseMode)
        }
    }

    fun bitmapShader(values: ViewerAdjustment, width: Int, height: Int): Shader {
        updateUniforms(values.manual, values.strength, values.auto, null, 1f, width.toFloat(), height.toFloat())
        return shader
    }

    private fun updateUniforms(
        manual: ViewerAdjustments,
        strength: Float,
        auto: EnhancementResult?,
        from: EnhancementResult?,
        fraction: Float,
        width: Float,
        height: Float,
        sourceSize: android.util.Size? = null,
    ) {
        val tone = auto?.tone ?: ViewerAdjustments.Original
        val old = from?.tone ?: tone
        shader.setFloatUniform("manualTone", manual.brightness, manual.contrast, manual.gamma)
        shader.setFloatUniform("manualZones", manual.shadows, manual.highlights)
        shader.setFloatUniform("strength", strength.takeIf { auto != null } ?: 0f)
        when (kind) {
            AdjustmentShaderKind.Hdr, AdjustmentShaderKind.Sdr -> {
                shader.setFloatUniform(
                    "autoTone", lerp(old.brightness, tone.brightness, fraction),
                    lerp(old.contrast, tone.contrast, fraction), lerp(old.gamma, tone.gamma, fraction),
                )
                shader.setFloatUniform("autoZones", lerp(old.shadows, tone.shadows, fraction), tone.highlights)
            }
            AdjustmentShaderKind.HdrNet, AdjustmentShaderKind.SvdLut -> {
                val spatial = checkNotNull(auto?.spatial)
                bindAtlas("spatialAtlas", spatial.atlas)
                shader.setFloatUniform("mediaSize", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
                if (kind == AdjustmentShaderKind.HdrNet) {
                    val parameters = spatial.parameters
                    if (guide !== parameters) {
                        shader.setFloatUniform("guideCcm", parameters.copyOfRange(0, 12))
                        shader.setFloatUniform("guideShifts", parameters.copyOfRange(12, 60))
                        shader.setFloatUniform("guideSlopes", parameters.copyOfRange(60, 108))
                        shader.setFloatUniform("guideMix", parameters.copyOfRange(108, 112))
                        guide = parameters
                    }
                } else {
                    shader.setFloatUniform(
                        "spatialSourceSize", sourceSize?.width?.toFloat() ?: width, sourceSize?.height?.toFloat() ?: height,
                    )
                    shader.setFloatUniform("svdBias", spatial.parameters)
                }
            }
            AdjustmentShaderKind.LocalContrast -> {
                bindAtlas("curves", checkNotNull(auto?.localContrast))
                shader.setFloatUniform("mediaSize", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
            }
            AdjustmentShaderKind.Lut, AdjustmentShaderKind.LutBlend -> {
                bindAtlas("lut", checkNotNull(auto?.lut))
                if (kind == AdjustmentShaderKind.LutBlend) {
                    bindAtlas("oldLut", checkNotNull(from?.lut))
                    shader.setFloatUniform("blend", fraction)
                }
            }
        }
    }

    private fun bindAtlas(name: String, bitmap: Bitmap) {
        val previous = if (name == "oldLut") oldAtlas else atlas
        if (previous === bitmap) return
        measureEnhancement("lut_bind") {
            val sampler = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            sampler.setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
            shader.setInputBuffer(name, sampler)
        }
        if (name == "oldLut") oldAtlas = bitmap else atlas = bitmap
    }
}

private fun lerp(a: Float, b: Float, fraction: Float): Float = a + (b - a) * fraction

private const val CommonShader = """
    uniform shader source;
    uniform float3 manualTone;
    uniform float2 manualZones;
    uniform float strength;

    float luminance(float3 rgb) {
        return dot(rgb, float3(0.2126, 0.7152, 0.0722));
    }

    float zones(float y, float2 levels) {
        float shadow = smoothstep(0.018, 0.085, y) * (1.0 - smoothstep(0.12, 0.45, y));
        float highlight = smoothstep(0.52, 0.84, y) * (1.0 - smoothstep(0.86, 1.0, y));
        // Limit negative gain so the near-black ramp retains the ordering of neighboring tones.
        float shadowLevel = max(levels.x, 0.0) + min(levels.x, 0.0) * 0.35;
        return y + shadow * min(y, 0.12) * shadowLevel + highlight * 0.095 * levels.y;
    }

    float3 rescale(float3 rgb, float target) {
        float y = luminance(rgb);
        if (y <= 0.00001) return float3(target);
        float peak = max(max(rgb.r, rgb.g), rgb.b);
        return rgb * min(target / y, 1.0 / max(peak, 0.00001));
    }

    float3 sdrTone(float3 rgb, float3 tone, float2 levels) {
        if (tone.x != 0.0 || tone.y != 1.0 || tone.z != 1.0) {
            rgb = clamp((rgb - 0.5) * tone.y + 0.5 + tone.x, 0.0, 1.0);
            rgb = pow(rgb, float3(1.0 / max(tone.z, 0.01)));
        }
        if (levels.x == 0.0 && levels.y == 0.0) return rgb;
        return rescale(rgb, zones(luminance(rgb), levels));
    }
"""

private fun adjustmentShaderSource(kind: AdjustmentShaderKind, hdrPhoto: Boolean): String {
    fun output(automatic: String, hdrAutomatic: String = automatic) =
        if (hdrPhoto) HdrToneFunctions + hdrPhotoShader(hdrAutomatic) else sdrShader(automatic)

    return CommonShader + SrgbTransferShader + when (kind) {
        AdjustmentShaderKind.Hdr -> HdrShader
        AdjustmentShaderKind.HdrNet -> HdrNetShader + output("vec3 corrected = applyHdrNet(rgb, xy);")
        AdjustmentShaderKind.SvdLut -> SvdLutShader + output("vec3 corrected = applySvdLut(rgb, xy);")
        AdjustmentShaderKind.LocalContrast -> LocalContrastShader + output(
            "vec3 corrected = rescale(rgb, localTone(luminance(rgb), xy));",
            "vec3 corrected = spatialDecode(rescale(encoded, localTone(luminance(encoded), xy)));",
        )
        AdjustmentShaderKind.Lut -> lutShader("lut", "applyLut") + output("vec3 corrected = applyLut(rgb);")
        AdjustmentShaderKind.LutBlend -> lutShader("lut", "applyLut") +
            lutShader("oldLut", "applyOldLut") + "uniform float blend;" + output(
                "vec3 corrected = mix(applyOldLut(rgb), applyLut(rgb), blend);",
            )
        AdjustmentShaderKind.Sdr -> AutoToneUniforms + output(
            "vec3 corrected = sdrTone(rgb, autoTone, autoZones);",
            "vec3 corrected = spatialDecode(sdrTone(encoded, autoTone, autoZones));",
        )
    }
}

private fun sdrShader(automatic: String) = """
    half4 main(float2 xy) {
        half4 pixel = source.eval(xy);
        if (pixel.a <= 0.0) return half4(0.0);
        float3 rgb = float3(pixel.rgb) / float(pixel.a);
        if (strength > 0.0) {
            $automatic
            rgb = mix(rgb, corrected, strength);
        }
        rgb = sdrTone(rgb, manualTone, manualZones);
        return half4(half3(rgb * float(pixel.a)), pixel.a);
    }
"""

private val LocalContrastShader = """
    uniform shader curves;
    uniform float2 mediaSize;

    float tileCurve(float y, float2 tile) {
        return curves.eval(float2(clamp(y, 0.0, 1.0) * 63.0 + 0.5, tile.y * ${ContrastTiles}.0 + tile.x + 0.5)).r;
    }

    float localTone(float y, float2 xy) {
        float2 center = clamp((xy / mediaSize) * ${ContrastTiles}.0 - 0.5, 0.0, ${ContrastTiles - 1}.0);
        float2 left = floor(center);
        float2 right = min(left + 1.0, ${ContrastTiles - 1}.0);
        float2 f = fract(center);
        float top = mix(tileCurve(y, left), tileCurve(y, float2(right.x, left.y)), f.x);
        float bottom = mix(tileCurve(y, float2(left.x, right.y)), tileCurve(y, right), f.x);
        return mix(top, bottom, f.y);
    }
"""

private fun lutShader(atlas: String, sample: String) = """
    uniform shader $atlas;

    float3 $sample(float3 rgb) {
        float3 srgb = spatialEncode(rgb);
        // Match the reference interpolation's binsize of 1.0001 / 32.
        float3 cell = clamp(srgb, 0.0, 1.0) * (32.0 / 1.0001);
        float b = floor(cell.b);
        float2 rg = cell.rg + 0.5;
        float3 first = $atlas.eval(rg + float2(0.0, b * 33.0)).rgb;
        float3 second = $atlas.eval(rg + float2(0.0, (b + 1.0) * 33.0)).rgb;
        return spatialDecode(mix(first, second, fract(cell.b)));
    }
"""

private const val AutoToneUniforms = """
    uniform float3 autoTone;
    uniform float2 autoZones;
"""

// Extend the curve with its matching slope beyond SDR white, retaining HDR color ratios.
private const val HdrToneFunctions = """
    float3 hdrTone(float3 linear, float3 tone, float2 levels) {
        float y = max(luminance(linear), 0.0);
        float pivoted = max((y - 0.18) * tone.y + 0.18 + tone.x * 0.25, 0.0);
        float exponent = 1.0 / max(tone.z, 0.01);
        float adjusted = pow(min(pivoted, 1.0), exponent) + max(pivoted - 1.0, 0.0) * exponent;
        adjusted = zones(adjusted, levels);
        return y > 0.0001 ? linear * (adjusted / y) : float3(adjusted);
    }

"""

private const val HdrShader = AutoToneUniforms + HdrToneFunctions + """
    half4 main(float2 xy) {
        half4 pixel = source.eval(xy);
        if (pixel.a <= 0.0) return half4(0.0);
        float3 linear = toLinearSrgb(float3(pixel.rgb) / float(pixel.a));
        if (strength > 0.0) linear = mix(linear, hdrTone(linear, autoTone, autoZones), strength);
        if (manualTone.x != 0.0 || manualTone.y != 1.0 || manualTone.z != 1.0 ||
                manualZones.x != 0.0 || manualZones.y != 0.0) {
            linear = hdrTone(linear, manualTone, manualZones);
        }
        return half4(half3(fromLinearSrgb(linear) * float(pixel.a)), pixel.a);
    }
"""
