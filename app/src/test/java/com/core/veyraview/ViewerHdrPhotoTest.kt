package com.core.veyraview

import com.core.veyraview.ui.viewer.hdrAnalysisPixel
import com.core.veyraview.ui.viewer.hdrReferenceScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerHdrPhotoTest {
    @Test
    fun nativeHdrReferenceKeepsShadowsAndOrdersHighlights() {
        assertEquals(1f, hdrReferenceScale(0.18f), 0f)
        assertEquals(0.7f, 0.7f * hdrReferenceScale(0.7f), 0f)
        val referenceValues = listOf(1f, 2f, 4f, 8f).map { it * hdrReferenceScale(it) }
        assertTrue(referenceValues.zipWithNext().all { (a, b) -> a < b })
        assertTrue(referenceValues.all { it < 1f })
    }

    @Test
    fun nativeHdrPixelsFeedBoundedSrgbIntoSdrModels() {
        val first = hdrAnalysisPixel(2f, 1f, 0.5f, 1f)
        val second = hdrAnalysisPixel(8f, 4f, 2f, 0.5f)
        assertEquals(255, first ushr 24)
        assertEquals(128, second ushr 24)
        assertTrue((first ushr 16 and 255) < (second ushr 16 and 255))
        assertTrue((second ushr 16 and 255) > (second ushr 8 and 255))
        assertTrue((second ushr 8 and 255) > (second and 255))
    }
}
