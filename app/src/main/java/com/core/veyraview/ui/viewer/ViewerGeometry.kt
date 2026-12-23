package com.core.veyraview.ui.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.sqrt

internal const val ViewerBaseScale = 1f
internal const val ViewerDoubleTapScale = 2.5f
internal const val ViewerMaxScale = 10f

internal data class ViewerTransform(val scale: Float = ViewerBaseScale, val offset: Offset = Offset.Zero) {
    val isZoomed: Boolean get() = scale > ViewerBaseScale

    fun move(targetScale: Float, anchor: Offset, pan: Offset, viewport: Size, content: Size): ViewerTransform {
        val zoom = targetScale.coerceIn(ViewerBaseScale, ViewerMaxScale)
        if (zoom == ViewerBaseScale) return ViewerTransform()

        val center = Offset(viewport.width / 2, viewport.height / 2)
        val focus = anchor - center
        val translated = focus - (focus - offset) * (zoom / scale) + pan
        return ViewerTransform(zoom, translated).bounded(viewport, content)
    }

    fun interpolate(destination: ViewerTransform, fraction: Float): ViewerTransform =
        ViewerTransform(
            scale + (destination.scale - scale) * fraction,
            offset + (destination.offset - offset) * fraction,
        )

    fun bounded(viewport: Size, content: Size): ViewerTransform {
        val maxX = ((content.width * scale - viewport.width) / 2).coerceAtLeast(0f)
        val maxY = ((content.height * scale - viewport.height) / 2).coerceAtLeast(0f)
        val x = if (maxX > 0f) offset.x.coerceIn(-maxX, maxX) else 0f
        val y = if (maxY > 0f) offset.y.coerceIn(-maxY, maxY) else 0f
        return ViewerTransform(scale, Offset(x, y))
    }
}

internal data class ViewerEntryBounds(val card: Rect, val visible: Rect) {
    fun relativeTo(origin: Offset): ViewerEntryBounds =
        ViewerEntryBounds(card.translate(-origin), visible.translate(-origin))
}

internal data class ViewerEntryFrame(val image: Rect, val cardClip: Rect, val visibleClip: Rect)

internal fun viewerEntryFrame(source: ViewerEntryBounds, viewport: Size, aspect: Float, fraction: Float): ViewerEntryFrame {
    val sourceWidth = maxOf(source.card.width, source.card.height * aspect)
    val crop = centeredRect(source.card.center, Size(sourceWidth, sourceWidth / aspect))
    val fit = centeredRect(Offset(viewport.width / 2, viewport.height / 2), viewerFit(viewport, aspect))
    fun interpolate(start: Rect): Rect = Rect(
        start.left + (fit.left - start.left) * fraction,
        start.top + (fit.top - start.top) * fraction,
        start.right + (fit.right - start.right) * fraction,
        start.bottom + (fit.bottom - start.bottom) * fraction,
    )
    return ViewerEntryFrame(interpolate(crop), interpolate(source.card), interpolate(source.visible))
}

private fun centeredRect(center: Offset, size: Size): Rect =
    Rect(center.x - size.width / 2, center.y - size.height / 2, center.x + size.width / 2, center.y + size.height / 2)

internal fun viewerThumbnailTransform(source: Rect, viewport: Size, content: Size): ViewerTransform {
    if (content.isEmpty()) return ViewerTransform()
    val scale = maxOf(source.width / content.width, source.height / content.height)
    val offset = source.center - Offset(viewport.width / 2, viewport.height / 2)
    return ViewerTransform(scale, offset)
}

// Shrink the viewer's clip into the visible part of the album card.
internal fun viewerReturnClip(target: Rect, viewport: Size, fraction: Float): Rect {
    val t = fraction.coerceIn(0f, 1f)
    return Rect(
        target.left * t,
        target.top * t,
        viewport.width + (target.right - viewport.width) * t,
        viewport.height + (target.bottom - viewport.height) * t,
    )
}

internal fun viewerFit(viewport: Size, aspectRatio: Float): Size {
    if (viewport.width <= 0f || viewport.height <= 0f) return Size.Zero
    val width = minOf(viewport.width, viewport.height * aspectRatio)
    return Size(width, width / aspectRatio)
}

internal fun viewerDecodeSize(width: Int, height: Int, pixelBudget: Long): IntSize {
    val factor = minOf(1.0, 8192.0 / maxOf(width, height), sqrt(pixelBudget.toDouble() / (width.toLong() * height)))
    return IntSize((width * factor).toInt().coerceAtLeast(1), (height * factor).toInt().coerceAtLeast(1))
}

internal fun viewerSwipeScale(pageOffset: Float): Float {
    val distance = abs(pageOffset).coerceAtMost(1f)
    val eased = distance * distance * (3f - 2f * distance)
    return 1f - 0.018f * eased
}
