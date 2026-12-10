package com.core.veyraview.ui.viewer

import kotlin.math.abs

internal const val SvdSpatialResidualLimit = 0.12f

internal fun limitSvdSpatialResidual(coefficients: FloatArray): FloatArray {
    val planeBounds = FloatArray(3 * 3)
    forEachSvdSpatialVertex { plane, channel, index, reference ->
        val slot = plane * 3 + channel
        val difference = abs(coefficients[index] - coefficients[reference])
        planeBounds[slot] = maxOf(planeBounds[slot], difference)
    }

    // Bilinear interpolation stays between the vertices. Sum the three plane bounds
    // for each output channel, then share one scale across all channels and planes.
    val maxResidual = (0..2).maxOf { channel ->
        planeBounds[channel] + planeBounds[3 + channel] + planeBounds[6 + channel]
    }
    if (maxResidual <= SvdSpatialResidualLimit) return coefficients
    val scale = SvdSpatialResidualLimit / maxResidual
    val adjusted = coefficients.copyOf()
    forEachSvdSpatialVertex { _, _, index, reference ->
        val base = coefficients[reference]
        adjusted[index] = base + scale * (coefficients[index] - base)
    }
    return adjusted
}

private inline fun forEachSvdSpatialVertex(visit: (plane: Int, channel: Int, index: Int, reference: Int) -> Unit) {
    for (plane in 0..2) {
        for (row in 0 until SvdGridEdge) {
            val rowStart = (plane * SvdGridEdge + row) * SvdLutEdge * 3
            // The published kernel's integer X/Y division selects spatial coordinate zero
            // for interior pixels. Preserve the color coordinate of the XC and YC planes.
            val referenceStart = if (plane == 0) 0 else rowStart
            for (x in 0 until SvdGridEdge) {
                for (channel in 0..2) {
                    visit(plane, channel, rowStart + x * 3 + channel, referenceStart + channel)
                }
            }
        }
    }
}
