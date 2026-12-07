package com.core.veyraview.ui.gallery

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt

private const val MaxBackgroundLuminance = 0.10
private const val HueBins = 12

private val linearSrgb = DoubleArray(256) {
    val value = it / 255.0
    if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
}

internal data class GalleryOklab(val l: Double, val a: Double, val b: Double) {
    fun lerp(other: GalleryOklab, fraction: Double) = GalleryOklab(
        l + (other.l - l) * fraction,
        a + (other.a - a) * fraction,
        b + (other.b - b) * fraction,
    )

    fun distance(other: GalleryOklab) = maxOf(abs(l - other.l), abs(a - other.a), abs(b - other.b))

    fun toArgb(maxLuminance: Double = 1.0): Int {
        if (!l.isFinite() || !a.isFinite() || !b.isFinite()) return 0xFF000000.toInt()
        val ll = cube(l + 0.3963377774 * a + 0.2158037573 * b)
        val mm = cube(l - 0.1055613458 * a - 0.0638541728 * b)
        val ss = cube(l - 0.0894841775 * a - 1.2914855480 * b)
        val red = (4.0767416621 * ll - 3.3077115913 * mm + 0.2309699292 * ss).coerceIn(0.0, 1.0)
        val green = (-1.2684380046 * ll + 2.6097574011 * mm - 0.3413193965 * ss).coerceIn(0.0, 1.0)
        val blue = (-0.0041960863 * ll - 0.7034186147 * mm + 1.7076147010 * ss).coerceIn(0.0, 1.0)
        if (red.isNaN() || green.isNaN() || blue.isNaN()) return 0xFF000000.toInt()
        val luminance = 0.2126 * red + 0.7152 * green + 0.0722 * blue
        val scale = if (luminance > maxLuminance) maxLuminance / luminance else 1.0
        return 0xFF000000.toInt() or (encodeSrgb(red * scale) shl 16) or
            (encodeSrgb(green * scale) shl 8) or encodeSrgb(blue * scale)
    }

    companion object {
        fun fromArgb(color: Int): GalleryOklab {
            val red = linearSrgb[(color ushr 16) and 0xFF]
            val green = linearSrgb[(color ushr 8) and 0xFF]
            val blue = linearSrgb[color and 0xFF]
            val ll = Math.cbrt(0.4122214708 * red + 0.5363325363 * green + 0.0514459929 * blue)
            val mm = Math.cbrt(0.2119034982 * red + 0.6806995451 * green + 0.1073969566 * blue)
            val ss = Math.cbrt(0.0883024619 * red + 0.2817188376 * green + 0.6299787005 * blue)
            return GalleryOklab(
                0.2104542553 * ll + 0.7936177850 * mm - 0.0040720468 * ss,
                1.9779984951 * ll - 2.4285922050 * mm + 0.4505937099 * ss,
                0.0259040371 * ll + 0.7827717662 * mm - 0.8086757660 * ss,
            )
        }
    }
}

private fun cube(value: Double) = value * value * value

private fun encodeSrgb(linear: Double): Int {
    val value = if (linear <= 0.0031308) {
        12.92 * linear
    } else {
        1.055 * linear.pow(1.0 / 2.4) - 0.055
    }
    return (value * 255.0).roundToInt()
}

internal data class GalleryGradientStops(val start: Int, val middle: Int, val end: Int)

internal val DefaultGalleryGradient =
    GalleryGradientStops(0xFF18191E.toInt(), 0xFF303748.toInt(), 0xFF1B1D24.toInt())

internal data class GalleryAmbientPalette(
    val start: GalleryOklab,
    val middle: GalleryOklab,
    val end: GalleryOklab,
) {
    fun lerp(other: GalleryAmbientPalette, fraction: Double) = GalleryAmbientPalette(
        start.lerp(other.start, fraction),
        middle.lerp(other.middle, fraction),
        end.lerp(other.end, fraction),
    )

    fun distance(other: GalleryAmbientPalette) =
        maxOf(start.distance(other.start), middle.distance(other.middle), end.distance(other.end))

    fun toStops() = GalleryGradientStops(
        start.toArgb(MaxBackgroundLuminance),
        middle.toArgb(MaxBackgroundLuminance),
        end.toArgb(MaxBackgroundLuminance),
    )
}

internal val DefaultGalleryPalette = GalleryAmbientPalette(
    GalleryOklab.fromArgb(DefaultGalleryGradient.start),
    GalleryOklab.fromArgb(DefaultGalleryGradient.middle),
    GalleryOklab.fromArgb(DefaultGalleryGradient.end),
)

internal fun galleryPaletteFromPixels(pixels: IntArray): GalleryAmbientPalette {
    val weight = DoubleArray(HueBins)
    val sumA = DoubleArray(HueBins)
    val sumB = DoubleArray(HueBins)
    var opaque = 0
    var colorful = 0
    for (pixel in pixels) {
        val alpha = pixel ushr 24
        if (alpha < 128) continue
        opaque++
        val lab = GalleryOklab.fromArgb(pixel)
        val chroma = hypot(lab.a, lab.b)
        if (chroma < 0.035 || lab.l < 0.12 || lab.l > 0.96) continue
        colorful++
        val hue = atan2(lab.b, lab.a) * (HueBins / (2 * PI))
        val bin = (hue.roundToInt() + HueBins) % HueBins
        val contribution = (alpha / 255.0) * chroma * (1.0 - abs(lab.l - 0.55))
        weight[bin] += contribution
        sumA[bin] += lab.a * contribution
        sumB[bin] += lab.b * contribution
    }
    if (opaque < 8 || colorful < maxOf(4, opaque / 20)) return DefaultGalleryPalette

    // Include adjacent hues so a single color split across bin edges can still win.
    var dominant = 0
    var bestScore = 0.0
    for (bin in 0 until HueBins) {
        val before = (bin + HueBins - 1) % HueBins
        val after = (bin + 1) % HueBins
        val score = weight[bin] + 0.5 * (weight[before] + weight[after])
        if (score > bestScore) {
            dominant = bin
            bestScore = score
        }
    }
    val before = (dominant + HueBins - 1) % HueBins
    val after = (dominant + 1) % HueBins
    val a = (sumA[dominant] + 0.5 * (sumA[before] + sumA[after])) / bestScore
    val b = (sumB[dominant] + 0.5 * (sumB[before] + sumB[after])) / bestScore
    val strength = (colorful / (opaque * 0.35)).coerceAtMost(1.0)
    val chroma = hypot(a, b)
    val scale = (0.12 / chroma).coerceAtMost(1.0)
    val default = DefaultGalleryPalette
    fun tint(stop: GalleryOklab, amount: Double) =
        stop.lerp(GalleryOklab(stop.l, a * scale, b * scale), amount * strength)
    return GalleryAmbientPalette(tint(default.start, 0.25), tint(default.middle, 0.45), tint(default.end, 0.28))
}

internal class GalleryPaletteMix {
    private var total = 0.0
    private var loaded = 0.0
    private val channels = DoubleArray(9)

    fun add(weight: Double, palette: GalleryAmbientPalette?) {
        total += weight
        if (palette == null) return
        loaded += weight
        addStop(0, weight, palette.start)
        addStop(3, weight, palette.middle)
        addStop(6, weight, palette.end)
    }

    fun target(): GalleryAmbientPalette? {
        if (total <= 0.0 || loaded / total < 0.40) return null
        val missing = total - loaded
        val fallback = DefaultGalleryPalette
        return GalleryAmbientPalette(
            mixStop(0, missing, fallback.start),
            mixStop(3, missing, fallback.middle),
            mixStop(6, missing, fallback.end),
        )
    }

    private fun addStop(index: Int, weight: Double, stop: GalleryOklab) {
        channels[index] += stop.l * weight
        channels[index + 1] += stop.a * weight
        channels[index + 2] += stop.b * weight
    }

    private fun mixStop(index: Int, missing: Double, stop: GalleryOklab) = GalleryOklab(
        (channels[index] + stop.l * missing) / total,
        (channels[index + 1] + stop.a * missing) / total,
        (channels[index + 2] + stop.b * missing) / total,
    )
}

internal fun galleryTileWeight(start: Int, length: Int, crossSize: Int, low: Int, high: Int): Double {
    val visible = minOf(start + length, high) - maxOf(start, low)
    if (visible <= 0 || crossSize <= 0) return 0.0
    val distance = (start + length / 2.0 - (low + high) / 2.0) / ((high - low) * 0.65).coerceAtLeast(1.0)
    // Viewport area would divide each candidate by the same constant before normalization.
    return visible.toDouble() * crossSize * exp(-2 * distance * distance)
}

internal fun galleryAmbientAlpha(deltaMillis: Double, tauMillis: Double): Double =
    1.0 - exp(-deltaMillis.coerceIn(0.0, 50.0) / tauMillis)

internal fun galleryAmbientTau(speedDpPerSecond: Double): Double =
    105.0 + 110.0 * ((speedDpPerSecond - 300.0) / 1_500.0).coerceIn(0.0, 1.0)
