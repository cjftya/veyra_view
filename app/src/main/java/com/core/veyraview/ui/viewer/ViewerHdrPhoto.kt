package com.core.veyraview.ui.viewer

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.os.Build
import com.core.veyraview.data.hasHdrEncoding
import kotlin.math.pow
import kotlin.math.roundToInt

internal enum class HdrPhotoSource(val baseMode: Float) {
    Native(0f),
    SrgbGainmap(1f),
    DisplayP3Gainmap(2f),
    OtherGainmap(0f),
}

internal fun Bitmap.hdrPhotoSource(): HdrPhotoSource? {
    if (Build.VERSION.SDK_INT < 34 || !hasHdrEncoding()) return null
    if (!hasGainmap()) return HdrPhotoSource.Native
    return when (colorSpace) {
        ColorSpace.get(ColorSpace.Named.SRGB) -> HdrPhotoSource.SrgbGainmap
        ColorSpace.get(ColorSpace.Named.DISPLAY_P3) -> HdrPhotoSource.DisplayP3Gainmap
        else -> HdrPhotoSource.OtherGainmap
    }
}

private const val HdrReferenceKnee = 0.7f
private const val HdrReferenceShoulder = 0.3f

internal fun hdrReferenceScale(peak: Float): Float {
    if (peak <= HdrReferenceKnee) return 1f
    val excess = peak - HdrReferenceKnee
    return (HdrReferenceKnee + HdrReferenceShoulder * excess / (HdrReferenceShoulder + excess)) / peak
}

internal fun hdrAnalysisPixel(red: Float, green: Float, blue: Float, alpha: Float): Int {
    val scale = hdrReferenceScale(maxOf(red, green, blue))
    fun encode(component: Float): Int {
        val linear = (component * scale).coerceIn(0f, 1f)
        val encoded = if (linear <= 0.0031308f) linear * 12.92f else 1.055f * linear.pow(1f / 2.4f) - 0.055f
        return (encoded * 255f).roundToInt()
    }
    return (alpha.coerceIn(0f, 1f) * 255f).roundToInt().shl(24) or
        encode(red).shl(16) or encode(green).shl(8) or encode(blue)
}

internal fun hdrPhotoShader(automatic: String) = """
    uniform shader sdrBase;
    uniform float hdrBaseMode;

    float3 hdrPhotoReference(float3 linear, float2 xy, float alpha) {
        if (hdrBaseMode > 0.0) {
            // BitmapShader's raw input reads the encoded base without Android's gain map.
            float3 base = decodeSrgb(float3(sdrBase.eval(xy).rgb) / alpha);
            if (hdrBaseMode > 1.5) {
                // Display P3 and sRGB use the same transfer curve and D65 white point.
                base = float3(
                    dot(base, float3(1.2249402, -0.2249402, 0.0)),
                    dot(base, float3(-0.0420570, 1.0420570, 0.0)),
                    dot(base, float3(-0.0196376, -0.0786360, 1.0982736))
                );
            }
            return clamp(base, 0.0, 1.0);
        }
        float peak = max(max(linear.r, linear.g), linear.b);
        float excess = max(0.0, peak - ${HdrReferenceKnee});
        float mappedPeak = ${HdrReferenceKnee} + ${HdrReferenceShoulder} * excess / (${HdrReferenceShoulder} + excess);
        return clamp(linear * min(1.0, mappedPeak / max(peak, 0.00001)), 0.0, 1.0);
    }

    half4 main(float2 xy) {
        half4 pixel = source.eval(xy);
        if (pixel.a <= 0.0) return half4(0.0);
        float3 linear = toLinearSrgb(float3(pixel.rgb) / float(pixel.a));
        if (strength > 0.0) {
            float3 reference = hdrPhotoReference(linear, xy, float(pixel.a));
            float3 rgb = fromLinearSrgb(reference);
            float3 encoded = encodeSrgb(reference);
            $automatic
            float3 gain = clamp((toLinearSrgb(corrected) + 0.04) / (reference + 0.04), 0.70, 1.50);
            float peak = max(max(linear.r, linear.g), linear.b);
            float weight = strength * (1.0 - smoothstep(0.65, 1.4, peak));
            linear *= mix(float3(1.0), gain, weight);
        }
        if (manualTone.x != 0.0 || manualTone.y != 1.0 || manualTone.z != 1.0 ||
                manualZones.x != 0.0 || manualZones.y != 0.0) {
            linear = hdrTone(linear, manualTone, manualZones);
        }
        return half4(half3(fromLinearSrgb(linear) * float(pixel.a)), pixel.a);
    }
"""
