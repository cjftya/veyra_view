package com.core.veyraview.devtool

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.net.Uri
import android.util.Size
import android.widget.ImageView
import kotlin.math.roundToInt

internal data class DecodedImage(val bitmap: Bitmap, val source: Size)

internal fun decodeImage(resolver: ContentResolver, uri: Uri, viewport: Size): DecodedImage {
    var sourceSize = viewport
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        sourceSize = info.size
        val limitWidth = viewport.width.coerceIn(1, 2048)
        val limitHeight = viewport.height.coerceIn(1, 2048)
        val scale = minOf(1.0, limitWidth.toDouble() / info.size.width, limitHeight.toDouble() / info.size.height)
        decoder.setTargetSize(
            (info.size.width * scale).roundToInt().coerceAtLeast(1),
            (info.size.height * scale).roundToInt().coerceAtLeast(1),
        )
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    return DecodedImage(bitmap, sourceSize)
}

internal class ImageRenderer(private val view: ImageView) {
    private var shader: RuntimeShader? = null
    private var applied: AdjustmentParams? = null
    var shaderCount = 0
        private set

    fun apply(params: AdjustmentParams) {
        if (params == applied) return
        if (params == AdjustmentParams.Identity) {
            view.setRenderEffect(null)
        } else {
            check(view.isHardwareAccelerated) { "AGSL requires hardware acceleration" }
            val runtime = shader ?: RuntimeShader(IMAGE_SHADER).also {
                shader = it
                shaderCount++
            }
            runtime.setFloatUniform("brightness", params.brightness)
            runtime.setFloatUniform("contrast", params.contrast)
            runtime.setFloatUniform("gamma", params.gamma)
            // RenderEffect captures the shader with its current uniforms.
            view.setRenderEffect(RenderEffect.createRuntimeShaderEffect(runtime, "source"))
        }
        applied = params
    }

    fun clear() {
        view.setImageDrawable(null)
        view.setRenderEffect(null)
        applied = null
    }
}

private val IMAGE_SHADER = """
    uniform shader source;
    uniform float brightness;
    uniform float contrast;
    uniform float gamma;
    $ADJUST_RGB

    half4 main(float2 xy) {
        half4 pixel = source.eval(xy);
        if (pixel.a <= 0.0) return half4(0.0);
        vec3 rgb = vec3(pixel.rgb) / float(pixel.a);
        vec3 adjusted = adjustRgb(rgb, brightness, contrast, gamma);
        return half4(half3(adjusted * float(pixel.a)), pixel.a);
    }
"""
