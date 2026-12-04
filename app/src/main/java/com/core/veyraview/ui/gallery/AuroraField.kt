package com.core.veyraview.ui.gallery

import kotlin.math.floor

internal const val AuroraVariants = 6

internal fun auroraCell(position: Double, interval: Float): Long = floor(position / interval).toLong()

internal class AuroraField(private val seed: Long, private val fog: Boolean) {
    // A viewport touches fewer than six cell slots, even with the adjacent overlapping sprites.
    private val sprites = Array(6) { Sprite() }

    fun sprite(index: Long): Sprite {
        val slot = ((index % sprites.size + sprites.size) % sprites.size).toInt()
        val sprite = sprites[slot]
        if (sprite.index != index) sprite.place(index, seed, fog)
        return sprite
    }

    internal class Sprite {
        var index = Long.MIN_VALUE
            private set
        var variant = 0
            private set
        var start = 0f
            private set
        var span = 0f
            private set
        var crossStart = 0f
            private set
        var crossSpan = 0f
            private set
        var opacity = 0f
            private set

        fun place(index: Long, seed: Long, fog: Boolean) {
            this.index = index
            var bits = (index xor seed) * -7046029254386353131L
            bits = (bits xor (bits ushr 30)) * -4658895280553007687L
            bits = (bits xor (bits ushr 27)) * -7723592293110705685L
            bits = bits xor (bits ushr 31)
            val upperEdge = (bits and 1L) == 0L
            variant = ((bits ushr 1) % AuroraVariants).toInt()
            span = if (fog) 1.10f + 0.47f * bits.fraction(8) else 0.86f + 0.66f * bits.fraction(8)
            start = 0.34f + 0.32f * bits.fraction(16) - span / 2
            crossSpan = if (fog) 0.42f + 0.26f * bits.fraction(24) else 0.31f + 0.28f * bits.fraction(24)
            val edgeInset = 0.015f + 0.16f * bits.fraction(32)
            crossStart = if (upperEdge) edgeInset else 1f - crossSpan - edgeInset
            opacity = 0.72f + 0.28f * bits.fraction(40)
        }

        private fun Long.fraction(shift: Int): Float = ((this ushr shift) and 255L) / 255f
    }
}
