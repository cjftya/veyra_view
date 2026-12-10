package com.core.veyraview

import androidx.compose.ui.geometry.Size
import com.core.veyraview.ui.viewer.SmartLensGeneration
import com.core.veyraview.ui.viewer.SmartLensOutputPixels
import com.core.veyraview.ui.viewer.smartLensMemoryAllows
import com.core.veyraview.ui.viewer.smartLensPlan
import com.core.veyraview.ui.viewer.stableSmartLensVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartLensGeometryTest {
    @Test
    fun panoramaIsBoundedAndTilesCoverTheFullImage() {
        val plan = smartLensPlan(32_000, 1_500, Size(2700f, 150f), 128, 16, 3)
        assertTrue(plan.sample > 1)
        assertTrue(plan.tiles.size <= 144)
        assertTrue(plan.output.width <= 2048f)
        assertTrue(plan.output.width * plan.output.height <= SmartLensOutputPixels)
        assertEquals(32_000, plan.region.width)
        assertEquals(1_500, plan.region.height)
        assertEquals(8, plan.overlap)
        assertEquals(plan.region.topLeft, plan.tiles.first().content.topLeft)
        assertEquals(plan.region.bottomRight, plan.tiles.last().content.bottomRight)
        assertEquals(
            plan.region.width.toLong() * plan.region.height,
            plan.tiles.sumOf { it.content.width.toLong() * it.content.height },
        )
        assertEquals(plan.region.left - 16 * plan.sample, plan.tiles.first().inputLeft)
    }

    @Test
    fun tinyImageUsesOnePaddedTile() {
        val plan = smartLensPlan(2, 3, Size(500f, 500f), 64, 16, 4)
        assertEquals(1, plan.tiles.size)
        assertEquals(-16, plan.tiles.single().inputLeft)
        assertEquals(Size(8f, 12f), plan.output)
    }

    @Test
    fun generationsAndResourcesRejectInvalidWork() {
        val generation = SmartLensGeneration()
        val original = generation.advance()
        assertTrue(generation.accepts(original))
        generation.advance()
        assertFalse(generation.accepts(original))
        val mib = 1024L * 1024
        assertTrue(smartLensMemoryAllows(false, false, 512 * mib, 128 * mib))
        assertFalse(smartLensMemoryAllows(false, false, 300 * mib, 128 * mib))
        assertFalse(smartLensMemoryAllows(true, false, 512 * mib, 128 * mib))
        assertFalse(smartLensMemoryAllows(false, true, 512 * mib, 128 * mib))
    }

    @Test
    fun onlyAUserPausedReadyRenderedVideoWithKnownColorCanPassTheGate() {
        assertTrue(stableSmartLensVideo(true, true, true, false, true))
        assertFalse(stableSmartLensVideo(false, true, true, false, true))
        assertFalse(stableSmartLensVideo(true, false, true, false, true))
        assertFalse(stableSmartLensVideo(true, true, false, false, true))
        assertFalse(stableSmartLensVideo(true, true, true, true, true))
        assertFalse(stableSmartLensVideo(true, true, true, false, false))
    }
}
