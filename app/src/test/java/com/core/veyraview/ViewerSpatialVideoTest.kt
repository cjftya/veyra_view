package com.core.veyraview

import com.core.veyraview.ui.viewer.EnhancementAlgorithm
import com.core.veyraview.ui.viewer.SpatialCoefficients
import com.core.veyraview.ui.viewer.SpatialFrameSignature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerSpatialVideoTest {
    @Test
    fun detectsMotionEvenWhenHistogramIsIdentical() {
        fun frame(left: Boolean) = IntArray(32 * 32) { index ->
            val x = index % 32
            val y = index / 32
            if (y in 8..23 && x in (if (left) 4..11 else 20..27)) 0xffeeeeee.toInt()
            else 0xff222222.toInt()
        }
        val change = SpatialFrameSignature(frame(true)).compare(SpatialFrameSignature(frame(false)))
        assertEquals(0f, change.histogram, 0f)
        assertFalse(change.aligned)
        assertFalse(change.reusable)
    }

    @Test
    fun distinguishesCutFromSmallExposureVariation() {
        fun scene(gray: Int) = SpatialFrameSignature(IntArray(32 * 32) { 0xff000000.toInt() or (gray * 0x010101) })
        assertTrue(scene(35).compare(scene(240)).cut)
        val stable = scene(75).compare(scene(77))
        assertFalse(stable.cut)
        assertTrue(stable.aligned)
    }

    @Test
    fun blendsSameSceneCoefficientsOrUsesFreshOnes() {
        val first = SpatialCoefficients(EnhancementAlgorithm.SvdLut, floatArrayOf(0.2f, 0.6f), null)
        val second = SpatialCoefficients(EnhancementAlgorithm.SvdLut, floatArrayOf(0.4f, 0.4f), null)
        val smoothed = second.smoothFrom(first)
        assertEquals(0.29f, smoothed.values[0], 0.0001f)
        assertEquals(0.51f, smoothed.values[1], 0.0001f)
        assertSame(second, second.smoothFrom(null))
    }
}
