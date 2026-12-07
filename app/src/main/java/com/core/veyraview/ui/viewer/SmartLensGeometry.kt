package com.core.veyraview.ui.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntRect
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sqrt

internal const val SmartLensOutputPixels = 786_432
private const val SmartLensMaxTiles = 144

internal data class SmartLensCircle(val center: Offset, val radius: Float)

internal data class SmartLensArea(val bounds: Rect, val circle: SmartLensCircle?)

internal fun smartLensArea(
    viewport: Size, fitted: Size, transform: ViewerTransform, lens: SmartLensCircle?,
): SmartLensArea? {
    val fittedWidth = fitted.width.roundToInt()
    val fittedHeight = fitted.height.roundToInt()
    val width = fittedWidth * transform.scale
    val height = fittedHeight * transform.scale
    if (width <= 0 || height <= 0 || viewport.isEmpty()) return null
    val center = Offset(
        ((viewport.width - fittedWidth) / 2).roundToInt() + fittedWidth / 2f,
        ((viewport.height - fittedHeight) / 2).roundToInt() + fittedHeight / 2f,
    ) + transform.offset
    val image = Rect(center - Offset(width / 2, height / 2), Size(width, height))
    val visible = image.intersect(Rect(Offset.Zero, viewport)).let { visible ->
        if (lens == null) visible else visible.intersect(Rect(lens.center, lens.radius))
    }
    if (visible.isEmpty) return null
    fun normalized(point: Offset) = Offset((point.x - image.left) / width, (point.y - image.top) / height)
    return SmartLensArea(Rect(normalized(visible.topLeft), normalized(visible.bottomRight)), lens?.let {
        // Use screen coordinates for the circle so it stays circular on non-square media.
        SmartLensCircle(it.center - visible.topLeft, it.radius)
    })
}

internal data class SmartLensTile(val content: IntRect, val inputLeft: Int, val inputTop: Int)

internal data class SmartLensPlan(
    val region: IntRect,
    val sample: Int,
    val output: Size,
    val tiles: List<SmartLensTile>,
)

internal fun smartLensPlan(
    width: Int, height: Int, area: Rect, display: Size, edge: Int, halo: Int, scale: Int,
): SmartLensPlan {
    require(width > 0 && height > 0 && halo > 0 && edge > halo * 2 && scale > 0)
    val region = IntRect(
        floor(area.left * width).toInt().coerceIn(0, width - 1),
        floor(area.top * height).toInt().coerceIn(0, height - 1),
        ceil(area.right * width).toInt().coerceIn(1, width),
        ceil(area.bottom * height).toInt().coerceIn(1, height),
    )
    require(!region.isEmpty)
    val core = edge - 2 * halo
    var sample = 1
    fun blocks(length: Int): Long = (length.toLong() + sample * core - 1) / (sample * core)
    while (blocks(region.width) * blocks(region.height) > SmartLensMaxTiles) sample *= 2
    val columns = blocks(region.width).toInt()
    val rows = blocks(region.height).toInt()
    val coreSpan = core * sample
    val tiles = List(columns * rows) { index ->
        val x = region.left + index % columns * coreSpan
        val y = region.top + index / columns * coreSpan
        SmartLensTile(
            IntRect(x, y, minOf(x + coreSpan, region.right), minOf(y + coreSpan, region.bottom)),
            x - halo * sample, y - halo * sample,
        )
    }
    val factor = minOf(
        scale.toDouble() / sample,
        2048.0 / maxOf(region.width, region.height),
        display.width.toDouble() / region.width,
        display.height.toDouble() / region.height,
        sqrt(SmartLensOutputPixels.toDouble() / (region.width.toLong() * region.height)),
    )
    val output = Size(
        (region.width * factor).toInt().coerceIn(1, SmartLensOutputPixels).toFloat(),
        (region.height * factor).toInt().coerceIn(1, SmartLensOutputPixels).toFloat(),
    )
    return SmartLensPlan(region, sample, output, tiles)
}

internal fun smartLensMemoryAllows(lowRam: Boolean, lowMemory: Boolean, available: Long, threshold: Long): Boolean =
    !lowRam && !lowMemory && available - threshold >= SmartLensMinMemoryHeadroom

internal fun stableSmartLensVideo(
    userPaused: Boolean, ready: Boolean, rendered: Boolean, playing: Boolean, colorKnown: Boolean,
): Boolean = userPaused && ready && rendered && !playing && colorKnown

internal class SmartLensGeneration {
    var current by mutableLongStateOf(0L)
        private set

    fun advance(): Long = ++current
    fun accepts(expected: Long): Boolean = current == expected
}
