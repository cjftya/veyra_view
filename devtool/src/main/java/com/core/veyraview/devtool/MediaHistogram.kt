package com.core.veyraview.devtool

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri

internal fun imageAuto(bitmap: Bitmap): AdjustmentParams {
    val scale = minOf(1f, 192f / maxOf(bitmap.width, bitmap.height))
    val sample = Bitmap.createScaledBitmap(
        bitmap,
        (bitmap.width * scale).toInt().coerceAtLeast(1),
        (bitmap.height * scale).toInt().coerceAtLeast(1),
        true,
    )
    try {
        return sampleAdjustment(sample)
    } finally {
        if (sample !== bitmap) sample.recycle()
    }
}

internal fun videoStillAuto(context: Context, uri: Uri, positionMs: Long): AdjustmentParams {
    MediaMetadataRetriever().use { retriever ->
        retriever.setDataSource(context, uri)
        val bitmap = retriever.getScaledFrameAtTime(
            positionMs * 1000,
            MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
            192,
            192,
        ) ?: error("No video keyframe available for auto adjustment")
        try {
            return sampleAdjustment(bitmap)
        } finally {
            bitmap.recycle()
        }
    }
}

private fun sampleAdjustment(bitmap: Bitmap): AdjustmentParams {
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    val histogram = IntArray(256)
    for (pixel in pixels) {
        if (pixel ushr 24 < 128) continue
        val red = (pixel ushr 16) and 255
        val green = (pixel ushr 8) and 255
        val blue = pixel and 255
        histogram[(54 * red + 183 * green + 19 * blue + 128) shr 8]++
    }
    return autoAdjustment(histogram)
}
