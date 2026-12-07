package com.core.veyraview.ui.gallery

import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

@Composable
internal fun Modifier.galleryParallax(
    horizontal: Boolean,
    ambient: GalleryAmbientController? = null,
    scrollOffset: () -> Long,
): Modifier {
    val layer = remember(horizontal, ambient, scrollOffset) {
        Modifier.drawWithCache {
            val along = if (horizontal) size.width else size.height
            val across = if (horizontal) size.height else size.width
            val span = 760.dp.toPx()
            val tilt = 0.35f
            // The mirrored shader repeats after twice its projected length on the scroll axis.
            val period = 2f * span * (1f + tilt * tilt)
            val direction = if (horizontal && layoutDirection == LayoutDirection.Rtl) -1 else 1
            val paint = Paint(Paint.DITHER_FLAG)
            val colors = IntArray(3)
            val positions = floatArrayOf(0f, 0.56f, 1f)
            var drawnStops: GalleryGradientStops? = null

            onDrawBehind {
                val stops = ambient?.stops ?: DefaultGalleryGradient
                if (stops != drawnStops) {
                    colors[0] = stops.start
                    colors[1] = stops.middle
                    colors[2] = stops.end
                    paint.shader = LinearGradient(0f, 0f, span, span * tilt, colors, positions, Shader.TileMode.MIRROR)
                    drawnStops = stops
                }
                val phase = galleryGradientPhase(scrollOffset(), direction, period)
                drawIntoCanvas { target ->
                    val canvas = target.nativeCanvas
                    val save = canvas.save()
                    if (!horizontal) {
                        canvas.translate(size.width, 0f)
                        canvas.rotate(90f)
                    }
                    canvas.translate(-phase, 0f)
                    canvas.drawRect(phase, 0f, phase + along, across, paint)
                    canvas.restoreToCount(save)
                }
            }
        }
    }
    return then(layer)
}

internal fun galleryGradientPhase(scrollOffset: Long, direction: Int, period: Float): Float {
    val phase = scrollOffset.toDouble() * 0.30 * direction % period
    return (if (phase < 0.0) phase + period else phase).toFloat()
}
