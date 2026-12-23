package com.core.veyraview

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntSize
import com.core.veyraview.ui.viewer.ViewerDoubleTapScale
import com.core.veyraview.ui.viewer.ViewerEntryBounds
import com.core.veyraview.ui.viewer.ViewerTransform
import com.core.veyraview.ui.viewer.viewerDecodeSize
import com.core.veyraview.ui.viewer.viewerEntryFrame
import com.core.veyraview.ui.viewer.viewerReturnClip
import com.core.veyraview.ui.viewer.viewerThumbnailTransform
import com.core.veyraview.ui.viewer.viewerFit
import com.core.veyraview.ui.viewer.viewerSwipeScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerGeometryTest {
    private val viewport = Size(400f, 300f)

    @Test
    fun swipeDepthIsSymmetricAndSettlesAtFullSize() {
        assertEquals(1f, viewerSwipeScale(0f), 0f)
        assertEquals(viewerSwipeScale(0.5f), viewerSwipeScale(-0.5f), 0f)
        assertTrue(viewerSwipeScale(0.25f) > viewerSwipeScale(0.75f))
        assertEquals(0.982f, viewerSwipeScale(1f), 0.00001f)
        assertEquals(viewerSwipeScale(1f), viewerSwipeScale(-2f), 0f)
    }

    @Test
    fun doubleTapKeepsTheTappedPointInPlaceAndResetClearsPan() {
        val anchor = Offset(280f, 190f)
        val zoomed = ViewerTransform().move(ViewerDoubleTapScale, anchor, Offset.Zero, viewport, viewport)

        assertTrue(zoomed.isZoomed)
        assertEquals(Offset(-120f, -60f), zoomed.offset)
        assertEquals(ViewerTransform(), zoomed.move(1f, anchor, Offset.Zero, viewport, viewport))
    }

    @Test
    fun draggingStaysWithinTheImageEdges() {
        val transform = ViewerTransform().move(
            2f, Offset(200f, 150f), Offset(900f, -900f), viewport, Size(400f, 100f),
        )

        assertEquals(Offset(200f, 0f), transform.offset)
    }

    @Test
    fun returnTransformKeepsTheThumbnailCenter() {
        val source = Rect(290f, 40f, 390f, 120f)
        val entry = viewerThumbnailTransform(source, viewport, Size(400f, 200f))

        assertEquals(0.4f, entry.scale)
        assertEquals(Offset(140f, -70f), entry.offset)
        assertEquals(ViewerTransform(), entry.interpolate(ViewerTransform(), 1f))
    }

    @Test
    fun returnClipReachesVisibleThumbnailEvenWhenCardIsPartiallyOffscreen() {
        val target = Rect(0f, 40f, 70f, 140f)
        assertEquals(Rect(0f, 0f, viewport.width, viewport.height), viewerReturnClip(target, viewport, 0f))
        assertEquals(target, viewerReturnClip(target, viewport, 1f))
        assertEquals(Rect(0f, 20f, 235f, 220f), viewerReturnClip(target, viewport, 0.5f))
    }

    @Test
    fun entryStartsWithTheAlbumCropAndEndsAtTheViewerFit() {
        val card = Rect(-30f, 40f, 70f, 140f)
        val visible = Rect(0f, 40f, 70f, 140f)
        val source = ViewerEntryBounds(card, visible)

        val start = viewerEntryFrame(source, viewport, aspect = 2f, fraction = 0f)
        assertEquals(Rect(-80f, 40f, 120f, 140f), start.image)
        assertEquals(card, start.cardClip)
        assertEquals(visible, start.visibleClip)

        val moving = viewerEntryFrame(source, viewport, aspect = 2f, fraction = .5f)
        assertEquals(Rect(-40f, 45f, 260f, 195f), moving.image)

        val end = viewerEntryFrame(source, viewport, aspect = 2f, fraction = 1f)
        val fit = Rect(0f, 50f, 400f, 250f)
        assertEquals(fit, end.image)
        assertEquals(fit, end.cardClip)
        assertEquals(fit, end.visibleClip)
    }

    @Test
    fun doubleTapKeepsTheAnchorDuringTheAnimation() {
        val initial = ViewerTransform()
        val anchor = Offset(280f, 190f)
        val target = initial.move(ViewerDoubleTapScale, anchor, Offset.Zero, viewport, viewport)
        val halfway = initial.interpolate(target, 0.5f).bounded(viewport, viewport)

        assertEquals(initial.move(1.75f, anchor, Offset.Zero, viewport, viewport), halfway)
    }

    @Test
    fun fitKeepsPortraitAndLandscapeAspectRatios() {
        assertEquals(Size(150f, 300f), viewerFit(viewport, 0.5f))
        assertEquals(Size(400f, 200f), viewerFit(viewport, 2f))
    }

    @Test
    fun decodeSizeRetainsResolutionWithinBudgetAndLimitsOversizeSources() {
        assertEquals(IntSize(4000, 3000), viewerDecodeSize(4000, 3000, 16_000_000))
        assertEquals(IntSize(4000, 4000), viewerDecodeSize(8000, 8000, 16_000_000))
        assertEquals(IntSize(8192, 819), viewerDecodeSize(10_000, 1000, 16_000_000))
        val reduced = viewerDecodeSize(12_001, 7999, 16_000_000)
        assertTrue(reduced.width.toLong() * reduced.height <= 16_000_000)
    }
}
