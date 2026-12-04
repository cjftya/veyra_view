package com.core.veyraview.ui.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.RuntimeShader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ViewerAdjustments(
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val gamma: Float = 1f,
) {
    companion object {
        val Original = ViewerAdjustments()
    }
}

internal class ViewerAdjustmentState {
    var manual by mutableStateOf(ViewerAdjustments.Original)
        private set
    var automatic by mutableStateOf(false)
    var original by mutableStateOf(false)

    fun change(values: ViewerAdjustments) {
        manual = values
        original = false
        automatic = false
    }

    fun effective(auto: ViewerAdjustments?): ViewerAdjustments = when {
        original -> ViewerAdjustments.Original
        automatic && auto != null -> auto
        else -> manual
    }
}

@Composable
internal fun rememberViewerAdjustmentEffect(values: ViewerAdjustments, hdr: Boolean): RenderEffect? {
    if (Build.VERSION.SDK_INT < 33) return null
    val renderer = remember(hdr) { AdjustmentRenderer(if (hdr) HdrAdjustmentShader else AdjustmentShader) }
    if (values == ViewerAdjustments.Original) return null
    return remember(values) { renderer.effect(values) }
}

@RequiresApi(33)
private class AdjustmentRenderer(source: String) {
    private val shader by lazy { RuntimeShader(source) }

    fun effect(values: ViewerAdjustments): RenderEffect {
        shader.setFloatUniform("brightness", values.brightness)
        shader.setFloatUniform("contrast", values.contrast)
        shader.setFloatUniform("gamma", values.gamma)
        return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "source").asComposeRenderEffect()
    }
}

// Keep the same clamped RGB curve and premultiplied alpha handling as the GPU PoC.
private const val AdjustmentShader = """
    uniform shader source;
    uniform float brightness;
    uniform float contrast;
    uniform float gamma;

    half4 main(float2 xy) {
        half4 pixel = source.eval(xy);
        if (pixel.a <= 0.0) return half4(0.0);
        vec3 rgb = vec3(pixel.rgb) / float(pixel.a);
        rgb = (rgb - 0.5) * contrast + 0.5;
        rgb = clamp(rgb + brightness, 0.0, 1.0);
        rgb = pow(rgb, vec3(1.0 / max(gamma, 0.01)));
        return half4(half3(rgb * float(pixel.a)), pixel.a);
    }
"""

// Extended linear luminance keeps highlight values above SDR white and retains color ratios.
private const val HdrAdjustmentShader = """
    uniform shader source;
    uniform float brightness;
    uniform float contrast;
    uniform float gamma;

    half4 main(float2 xy) {
        half4 pixel = source.eval(xy);
        if (pixel.a <= 0.0) return half4(0.0);
        vec3 linear = toLinearSrgb(vec3(pixel.rgb) / float(pixel.a));
        float luminance = max(dot(linear, vec3(0.2126, 0.7152, 0.0722)), 0.0);
        float tone = max((luminance - 0.18) * contrast + 0.18 + brightness * 0.25, 0.0);
        float inverseGamma = 1.0 / max(gamma, 0.01);
        // Extend the SDR curve with its matching slope at white.
        float adjusted = pow(min(tone, 1.0), inverseGamma) + max(tone - 1.0, 0.0) * inverseGamma;
        vec3 corrected = luminance > 0.0001 ? linear * (adjusted / luminance) : vec3(adjusted);
        return half4(half3(fromLinearSrgb(corrected) * float(pixel.a)), pixel.a);
    }
"""

@RequiresApi(33)
internal suspend fun analyzeViewerAdjustment(context: Context, uri: Uri, videoPositionMs: Long?): ViewerAdjustments =
    withContext(Dispatchers.IO) {
        val sample = if (videoPositionMs != null) {
            MediaMetadataRetriever().use { retriever ->
                retriever.setDataSource(context, uri)
                val params = MediaMetadataRetriever.BitmapParams().apply {
                    preferredConfig = Bitmap.Config.ARGB_8888
                }
                retriever.getScaledFrameAtTime(
                    videoPositionMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 192, 192, params,
                )
            } ?: error("Video frame unavailable")
        } else {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                val scale = minOf(1f, 192f / maxOf(info.size.width, info.size.height))
                decoder.setTargetSize(
                    (info.size.width * scale).toInt().coerceAtLeast(1),
                    (info.size.height * scale).toInt().coerceAtLeast(1),
                )
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
            }
        }
        try {
            autoViewerAdjustment(sample.luminanceHistogram())
        } finally {
            sample.recycle()
        }
    }

private fun Bitmap.luminanceHistogram(): IntArray {
    val pixels = IntArray(width * height)
    getPixels(pixels, 0, width, 0, 0, width, height)
    val histogram = IntArray(256)
    for (pixel in pixels) {
        if (pixel ushr 24 < 128) continue
        val red = (pixel ushr 16) and 255
        val green = (pixel ushr 8) and 255
        val blue = pixel and 255
        histogram[(54 * red + 183 * green + 19 * blue + 128) shr 8]++
    }
    return histogram
}

internal fun autoViewerAdjustment(histogram: IntArray): ViewerAdjustments {
    val total = histogram.sum()
    if (total == 0) return ViewerAdjustments.Original

    fun percentile(fraction: Float): Float {
        val rank = (fraction * (total - 1)).toInt()
        var cumulative = 0
        for (bin in histogram.indices) {
            cumulative += histogram[bin]
            if (cumulative > rank) return bin / 255f
        }
        return 1f
    }

    val low = percentile(0.05f)
    val middle = percentile(0.50f)
    val high = percentile(0.95f)
    if (high - low < 0.04f || middle >= 0.46f) return ViewerAdjustments.Original

    val gamma = (1f + (0.46f - middle) * 0.8f).coerceAtMost(1.24f)
    val contrast = if (high - low < 0.35f && high < 0.72f) 1.08f else 1f
    val headroom = 0.96f - ((high - 0.5f) * contrast + 0.5f)
    val brightness = ((0.46f - middle) * 0.27f).coerceIn(0f, headroom.coerceIn(0f, 0.10f))
    return ViewerAdjustments(brightness, contrast, gamma)
}
