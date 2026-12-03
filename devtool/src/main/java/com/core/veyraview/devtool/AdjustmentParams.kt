package com.core.veyraview.devtool

import kotlin.math.pow

internal data class AdjustmentParams(
    val brightness: Float = 0f,
    val contrast: Float = 1f,
    val gamma: Float = 1f,
) {
    init {
        require(brightness in -0.5f..0.5f)
        require(contrast in 0.5f..2f)
        require(gamma in 0.5f..2.5f)
    }

    fun mapChannel(value: Float): Float {
        val adjusted = (value - 0.5f) * contrast + 0.5f + brightness
        return adjusted.coerceIn(0f, 1f).pow(1f / gamma)
    }

    companion object {
        val Identity = AdjustmentParams()
    }
}

internal fun autoAdjustment(histogram: IntArray): AdjustmentParams {
    require(histogram.size == 256 && histogram.all { it >= 0 })
    val total = histogram.sum()
    if (total == 0) return AdjustmentParams.Identity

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
    if (high - low < 0.04f || middle >= 0.46f) return AdjustmentParams.Identity

    val gamma = (1f + (0.46f - middle) * 0.8f).coerceAtMost(1.24f)
    val contrast = if (high - low < 0.35f && high < 0.72f) 1.08f else 1f
    // Protect highlights before the gamma curve, which keeps 1.0 fixed.
    val headroom = 0.96f - ((high - 0.5f) * contrast + 0.5f)
    val brightness = ((0.46f - middle) * 0.27f).coerceIn(0f, headroom.coerceIn(0f, 0.10f))
    return AdjustmentParams(brightness, contrast, gamma)
}

// AGSL accepts GLSL vector syntax. Keep the adjustment itself byte-for-byte identical.
internal const val ADJUST_RGB = """
    vec3 adjustRgb(vec3 rgb, float brightness, float contrast, float gamma) {
        rgb = (rgb - 0.5) * contrast + 0.5;
        rgb = clamp(rgb + brightness, 0.0, 1.0);
        return pow(rgb, vec3(1.0 / max(gamma, 0.01)));
    }
"""
