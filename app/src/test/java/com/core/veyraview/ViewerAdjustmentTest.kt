package com.core.veyraview

import com.core.veyraview.ui.viewer.ViewerAdjustmentState
import com.core.veyraview.ui.viewer.ViewerAdjustments
import com.core.veyraview.ui.viewer.ViewerAdjustment
import com.core.veyraview.ui.viewer.EnhancementAlgorithm
import com.core.veyraview.ui.viewer.EnhancementResult
import com.core.veyraview.ui.viewer.adaptiveGamma
import com.core.veyraview.ui.viewer.autoViewerAdjustment
import com.core.veyraview.ui.viewer.clippedContrastCurve
import com.core.veyraview.ui.viewer.sceneDistance
import com.core.veyraview.ui.viewer.shadowEnhancement
import kotlin.math.pow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewerAdjustmentTest {
    @Test
    fun autoLiftsDarkMidtonesAndProtectsHighlights() {
        val histogram = IntArray(256).apply {
            this[35] = 30
            this[70] = 100
            this[245] = 30
        }

        val values = autoViewerAdjustment(histogram)
        assertTrue(values.gamma > 1f)
        assertTrue(245f / 255f + values.brightness <= 0.961f)
        assertEquals(ViewerAdjustments.Original, autoViewerAdjustment(IntArray(256)))
        assertEquals(ViewerAdjustments.Original, autoViewerAdjustment(IntArray(256).apply { this[25] = 99 }))
    }

    @Test
    fun manualAndAutoCombineAndOriginalPreviewRestoresBoth() {
        val state = ViewerAdjustmentState()
        val auto = EnhancementResult(tone = ViewerAdjustments(gamma = 1.24f))
        val manual = ViewerAdjustments(brightness = 0.12f, shadows = 0.3f)
        state.automatic = true
        state.strength = 0.5f
        state.change(manual)
        assertTrue(state.automatic)
        assertEquals(ViewerAdjustment(manual, auto, 0.5f), state.effective(auto))

        state.original = true
        assertEquals(ViewerAdjustment(ViewerAdjustments.Original), state.effective(auto))
        state.original = false
        assertEquals(ViewerAdjustment(manual, auto, 0.5f), state.effective(auto))

        state.automatic = false
        assertEquals(ViewerAdjustment(manual, strength = 0.5f), state.effective(auto))
        state.automatic = true
        state.algorithm = EnhancementAlgorithm.LocalContrast
        state.reset()
        assertFalse(state.automatic)
        assertEquals(EnhancementAlgorithm.LocalContrast, state.algorithm)
        assertEquals(ViewerAdjustment(ViewerAdjustments.Original), state.effective(auto))
    }

    @Test
    fun fadingAutoLeavesManualValuesAndOriginalPreviewIntact() {
        val state = ViewerAdjustmentState()
        val manual = ViewerAdjustments(contrast = 1.2f)
        val auto = EnhancementResult(tone = ViewerAdjustments(gamma = 1.24f))
        state.change(manual)
        state.strength = 0.6f

        assertEquals(ViewerAdjustment(manual, auto, 0.3f), state.effective(auto, autoStrength = 0.3f))
        assertEquals(ViewerAdjustment(manual, strength = 0.6f), state.effective(auto, autoStrength = 0f))

        state.original = true
        assertEquals(ViewerAdjustment(ViewerAdjustments.Original), state.effective(auto, autoStrength = 0.3f))
    }

    @Test
    fun brightBackgroundDoesNotHideDarkSubjectAndGammaProtectsWhites() {
        val histogram = IntArray(256).apply {
            for (bin in 20..63) this[bin] = 10
            this[230] = 560
        }
        assertEquals(ViewerAdjustments.Original, autoViewerAdjustment(histogram))
        val gamma = adaptiveGamma(histogram)
        assertTrue(0.15f.pow(1f / gamma) - 0.15f > 0.04f)
        assertTrue(0.95f.pow(1f / gamma) - 0.95f < 0.02f)
        assertTrue(shadowEnhancement(histogram) > 0.7f)
        assertEquals(0f, shadowEnhancement(IntArray(256).apply { this[4] = 1000 }), 0f)
        assertEquals(1f, adaptiveGamma(IntArray(256).apply { this[4] = 1000 }), 0f)
    }

    @Test
    fun claheKeepsAFlatTileAndEndpointsStable() {
        val flat = clippedContrastCurve(IntArray(64).apply { this[6] = 400 })
        flat.forEachIndexed { index, value -> assertEquals(index / 63f, value, 0f) }
        val curve = clippedContrastCurve(IntArray(64).apply {
            for (bin in 6..17) this[bin] = bin * 5
            this[38] = 700
        })
        assertEquals(0f, curve[0], 0f)
        assertEquals(1f, curve[63], 0f)
        assertTrue(curve.toList().zipWithNext().all { (left, right) -> left <= right })
    }

    @Test
    fun sceneDistanceRespondsToLargeChangesDespiteSampleSize() {
        val dark = IntArray(256).apply { this[32] = 100 }
        assertEquals(0f, sceneDistance(dark, IntArray(256).apply { this[40] = 800 }), 0f)
        assertEquals(1f, sceneDistance(dark, IntArray(256).apply { this[200] = 800 }), 0f)
    }
}
