package com.core.veyraview.ui.viewer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntRect
import kotlin.math.sqrt

internal const val QualityEnhancementOutputPixels = 786_432
private const val QualityEnhancementMaxTiles = 144

internal data class QualityEnhancementTile(val content: IntRect, val inputLeft: Int, val inputTop: Int)

internal data class QualityEnhancementPlan(
    val region: IntRect,
    val sample: Int,
    val overlap: Int,
    val output: Size,
    val tiles: List<QualityEnhancementTile>,
)

internal fun qualityEnhancementPlan(
    width: Int, height: Int, display: Size, edge: Int, halo: Int, scale: Int,
): QualityEnhancementPlan {
    require(width > 0 && height > 0 && halo > 0 && edge > halo * 2 && scale > 0)
    val region = IntRect(0, 0, width, height)
    val core = edge - 2 * halo
    var sample = 1
    fun blocks(length: Int): Long = (length.toLong() + sample * core - 1) / (sample * core)
    while (blocks(region.width) * blocks(region.height) > QualityEnhancementMaxTiles) sample *= 2
    val columns = blocks(region.width).toInt()
    val rows = blocks(region.height).toInt()
    val coreSpan = core * sample
    val tiles = List(columns * rows) { index ->
        val x = region.left + index % columns * coreSpan
        val y = region.top + index / columns * coreSpan
        QualityEnhancementTile(
            IntRect(x, y, minOf(x + coreSpan, region.right), minOf(y + coreSpan, region.bottom)),
            x - halo * sample, y - halo * sample,
        )
    }
    val factor = minOf(
        scale.toDouble() / sample,
        2048.0 / maxOf(region.width, region.height),
        display.width.toDouble() / region.width,
        display.height.toDouble() / region.height,
        sqrt(QualityEnhancementOutputPixels.toDouble() / (region.width.toLong() * region.height)),
    )
    val output = Size(
        (region.width * factor).toInt().coerceIn(1, QualityEnhancementOutputPixels).toFloat(),
        (region.height * factor).toInt().coerceIn(1, QualityEnhancementOutputPixels).toFloat(),
    )
    return QualityEnhancementPlan(region, sample, halo / 2, output, tiles)
}

internal fun qualityEnhancementMemoryAllows(lowRam: Boolean, lowMemory: Boolean, available: Long, threshold: Long): Boolean =
    !lowRam && !lowMemory && available - threshold >= QualityEnhancementMinMemoryHeadroom

internal fun stableQualityEnhancementVideo(
    userPaused: Boolean, ready: Boolean, rendered: Boolean, playing: Boolean, colorKnown: Boolean,
): Boolean = userPaused && ready && rendered && !playing && colorKnown

internal class QualityEnhancementGeneration {
    var current by mutableLongStateOf(0L)
        private set

    fun advance(): Long = ++current
    fun accepts(expected: Long): Boolean = current == expected
}
