package com.core.veyraview.devtool

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AdjustmentParamsTest {
    @Test fun acceptsBoundaryValues() {
        AdjustmentParams(-0.5f, 0.5f, 0.5f)
        AdjustmentParams(0.5f, 2f, 2.5f)
    }

    @Test fun rejectsInvalidParameters() {
        assertThrows(IllegalArgumentException::class.java) { AdjustmentParams(brightness = 0.51f) }
        assertThrows(IllegalArgumentException::class.java) { AdjustmentParams(contrast = 0.49f) }
        assertThrows(IllegalArgumentException::class.java) { AdjustmentParams(gamma = 0f) }
        assertThrows(IllegalArgumentException::class.java) { AdjustmentParams(gamma = Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { AdjustmentParams(contrast = Float.POSITIVE_INFINITY) }
    }

    @Test fun identityPreservesGrayRamp() {
        for (bin in 0..255) {
            val value = bin / 255f
            assertEquals(value, AdjustmentParams.Identity.mapChannel(value), 1e-7f)
        }
    }

    @Test fun gammaBrightensAboveOneAndDarkensBelowOne() {
        assertEquals(0.5f, AdjustmentParams(gamma = 2f).mapChannel(0.25f), 1e-6f)
        assertEquals(0.0625f, AdjustmentParams(gamma = 0.5f).mapChannel(0.25f), 1e-6f)
    }

    @Test fun appliesContrastThenBrightnessThenClampThenGamma() {
        val params = AdjustmentParams(0.125f, 1.5f, 0.5f)
        assertEquals(0.0625f, params.mapChannel(0.25f), 1e-6f)
        assertEquals(0f, params.mapChannel(0f), 0f)
        assertEquals(1f, params.mapChannel(1f), 0f)
    }

    @Test fun autoLeavesEmptyUniformAndWellExposedSamplesNeutral() {
        assertEquals(AdjustmentParams.Identity, autoAdjustment(IntArray(256)))
        for (uniform in listOf(0, 64, 255)) {
            assertEquals(AdjustmentParams.Identity, autoAdjustment(histogram(uniform)))
        }
        assertEquals(AdjustmentParams.Identity, autoAdjustment(histogram(100, 135, 185, 245)))
        assertEquals(AdjustmentParams.Identity, autoAdjustment(histogram(185, 205, 225, 245)))
    }

    @Test fun autoLiftsDarkTonesWithBoundedHighlightAdjustment() {
        val lowContrast = autoAdjustment(histogram(13, 41, 68, 82))
        assertTrue(lowContrast.mapChannel(41 / 255f) > 41 / 255f)
        assertTrue(lowContrast.gamma in 1f..1.24f)
        assertTrue(lowContrast.contrast >= 1f)
        val highlights = autoAdjustment(histogram(20, 40, 65, 250))
        assertEquals(0f, highlights.brightness, 0f)
        assertTrue(highlights.mapChannel(250 / 255f) < 1f)
    }

    private fun histogram(vararg bins: Int) = IntArray(256).also { counts ->
        bins.forEach { counts[it] += 50 }
    }
}
