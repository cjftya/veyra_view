package com.core.veyraview.ui.viewer

import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.os.Build
import com.core.veyraview.R
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.roundToInt

internal enum class EnhancementAlgorithm(val label: Int) {
    Legacy(R.string.viewer_adjust_legacy),
    AdaptiveGamma(R.string.viewer_adjust_adaptive_gamma),
    ShadowEnhancement(R.string.viewer_adjust_shadow_enhancement),
    LocalContrast(R.string.viewer_adjust_local_contrast),
    AdaptiveLut(R.string.viewer_adjust_adaptive_lut),
    HdrNet(R.string.viewer_adjust_hdrnet),
    SvdLut(R.string.viewer_adjust_svdlut),
    ;

    val spatial get() = this == HdrNet || this == SvdLut

    fun unavailable(video: Boolean, compatibleColor: Boolean): Int? = when {
        this != Legacy && !compatibleColor -> R.string.viewer_adjust_sdr_only
        this == LocalContrast && video -> R.string.viewer_adjust_image_only
        else -> null
    }
}

internal data class EnhancementResult(
    val tone: ViewerAdjustments = ViewerAdjustments.Original,
    val localContrast: Bitmap? = null,
    val lut: Bitmap? = null,
    val spatial: SpatialEnhancement? = null,
)

internal fun adaptiveGamma(histogram: IntArray): Float {
    val total = histogram.sum()
    if (total == 0) return 1f
    var count = 0
    var sum = 0
    // Ignore near-black pixels, which are especially likely to contain noise or borders.
    for (bin in 8..77) {
        count += histogram[bin]
        sum += bin * histogram[bin]
    }
    if (count == 0) return 1f
    val share = ((count.toFloat() / total - 0.04f) / 0.40f).coerceIn(0f, 1f)
    val average = sum.toFloat() / (count * 255f)
    val target = average + (0.31f - average) * 0.38f
    val gamma = (ln(average) / ln(target)).coerceIn(1f, 1.34f)
    return 1f + (gamma - 1f) * share
}

internal fun shadowEnhancement(histogram: IntArray): Float {
    val total = histogram.sum()
    if (total == 0) return 0f
    val detail = (9..90).sumOf { histogram[it] }.toFloat() / total
    val floor = (0..8).sumOf { histogram[it] }.toFloat() / total
    return ((detail - 0.035f) * 3f).coerceIn(0f, 1f) * (0.90f - 0.55f * floor)
}

internal fun luminanceBin(pixel: Int): Int {
    val red = (pixel ushr 16) and 255
    val green = (pixel ushr 8) and 255
    val blue = pixel and 255
    return (54 * red + 183 * green + 19 * blue + 128) shr 8
}

internal fun IntArray.luminanceHistogram(): IntArray {
    val histogram = IntArray(256)
    for (pixel in this) {
        if (pixel ushr 24 >= 128) histogram[luminanceBin(pixel)]++
    }
    return histogram
}

internal fun sceneDistance(previous: IntArray, current: IntArray): Float {
    val previousCount = previous.sum()
    val currentCount = current.sum()
    if (previousCount == 0 || currentCount == 0) return 0f
    var distance = 0f
    for (start in 0 until 256 step 16) {
        val end = start + 15
        val a = (start..end).sumOf { previous[it] }.toFloat() / previousCount
        val b = (start..end).sumOf { current[it] }.toFloat() / currentCount
        distance += abs(a - b)
    }
    return distance / 2f
}

internal const val ContrastTiles = 4
private const val ContrastBins = 64

internal fun localContrastLut(pixels: IntArray, width: Int, height: Int): Bitmap {
    val atlas = IntArray(ContrastBins * ContrastTiles * ContrastTiles)
    for (ty in 0 until ContrastTiles) {
        for (tx in 0 until ContrastTiles) {
            val histogram = IntArray(ContrastBins)
            for (y in ty * height / ContrastTiles until (ty + 1) * height / ContrastTiles) {
                for (x in tx * width / ContrastTiles until (tx + 1) * width / ContrastTiles) {
                    val pixel = pixels[y * width + x]
                    if (pixel ushr 24 >= 128) histogram[luminanceBin(pixel) / 4]++
                }
            }
            val curve = clippedContrastCurve(histogram)
            val offset = (ty * ContrastTiles + tx) * ContrastBins
            for (bin in curve.indices) {
                val encoded = (curve[bin] * 255f).roundToInt()
                atlas[offset + bin] = (0xff shl 24) or (encoded shl 16)
            }
        }
    }
    return Bitmap.createBitmap(atlas, ContrastBins, ContrastTiles * ContrastTiles, Bitmap.Config.ARGB_8888)
}

internal fun clippedContrastCurve(histogram: IntArray): FloatArray {
    val count = histogram.sum()
    val bins = histogram.size
    val limit = (count * 2 / bins).coerceAtLeast(1)
    val excess = histogram.sumOf { (it - limit).coerceAtLeast(0) }
    val span = histogram.indexOfLast { it > 0 } - histogram.indexOfFirst { it > 0 }
    val strength = ((span - 2) / 12f).coerceIn(0f, 0.65f)
    var cumulative = 0f
    return FloatArray(bins) { bin ->
        val original = bin.toFloat() / (bins - 1)
        val clipped = minOf(histogram[bin], limit) + excess.toFloat() / bins
        val equalized = (cumulative + clipped * 0.5f) / count.coerceAtLeast(1)
        cumulative += clipped
        val shadowWeight = (1f - original / 0.65f).coerceIn(0f, 1f)
        val blackWeight = (original / 0.09f).coerceIn(0f, 1f)
        original + (equalized - original).coerceIn(-0.12f, 0.18f) * strength * shadowWeight * blackWeight
    }
}

internal fun Bitmap.isEnhancementSrgb(): Boolean =
    Build.VERSION.SDK_INT >= 26 && colorSpace == ColorSpace.get(ColorSpace.Named.SRGB)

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
