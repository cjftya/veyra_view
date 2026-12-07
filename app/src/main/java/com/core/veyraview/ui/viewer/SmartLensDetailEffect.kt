package com.core.veyraview.ui.viewer

import android.graphics.BitmapShader
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import kotlin.math.roundToInt

internal val SmartLensReveal = tween<Float>(180, easing = FastOutSlowInEasing)

@Composable
@RequiresApi(33)
internal fun smartLensVideoOrPhotoEffect(
    result: SmartLensResult?,
    width: Float,
    height: Float,
    adjustment: RenderEffect?,
): RenderEffect? {
    if (result?.detailOnly != true || width <= 0 || height <= 0) return adjustment
    val fade = remember(result) { Animatable(0f) }
    LaunchedEffect(fade) { fade.animateTo(1f, SmartLensReveal) }
    val shader = remember(result) {
        RuntimeShader(DetailShader).apply {
            setInputBuffer("detail", BitmapShader(result.bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
            })
        }
    }
    return remember(shader, width, height, fade.value, adjustment) {
        val bounds = result.bounds
        val w = width.roundToInt().toFloat()
        val h = height.roundToInt().toFloat()
        shader.setFloatUniform("regionStart", bounds.left * w, bounds.top * h)
        shader.setFloatUniform("regionSize", bounds.width * w, bounds.height * h)
        shader.setFloatUniform("mapSize", result.bitmap.width.toFloat(), result.bitmap.height.toFloat())
        shader.setFloatUniform("strength", fade.value)
        val detail = android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "source")
        val finalEffect = adjustment?.asAndroidRenderEffect()?.let {
            android.graphics.RenderEffect.createChainEffect(it, detail)
        } ?: detail
        finalEffect.asComposeRenderEffect()
    }
}

private const val DetailShader = """
    uniform shader source;
    uniform shader detail;
    uniform float2 regionStart;
    uniform float2 regionSize;
    uniform float2 mapSize;
    uniform float strength;

    half4 main(float2 p) {
        half4 original = source.eval(p);
        float2 uv = (p - regionStart) / regionSize;
        if (original.a <= 0.0 || uv.x < 0.0 || uv.y < 0.0 || uv.x >= 1.0 || uv.y >= 1.0) return original;
        half4 detailPixel = detail.eval(uv * mapSize);
        if (detailPixel.a <= 0.0) return original;
        float difference = float(detailPixel.r) / float(detailPixel.a) - (128.0 / 255.0);
        if (abs(difference) < (0.5 / 255.0)) return original;
        float gain = exp2(clamp(difference * 2.0, -0.65, 0.65) * float(detailPixel.a) * strength);
        float3 linear = toLinearSrgb(float3(original.rgb) / float(original.a));
        float3 revised = fromLinearSrgb(linear * gain);
        return half4(half3(revised * float(original.a)), original.a);
    }
"""
