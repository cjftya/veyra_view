package com.core.veyraview

import com.core.veyraview.ui.viewer.ViewerAdjustmentState
import com.core.veyraview.ui.viewer.ViewerAdjustments
import com.core.veyraview.ui.viewer.autoViewerAdjustment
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
    fun originalPreviewRestoresTheSameAdjustmentAndManualOverridesAuto() {
        val state = ViewerAdjustmentState()
        val auto = ViewerAdjustments(gamma = 1.24f)
        state.automatic = true
        assertEquals(auto, state.effective(auto))

        state.original = true
        assertEquals(ViewerAdjustments.Original, state.effective(auto))
        state.original = false
        assertEquals(auto, state.effective(auto))

        val manual = auto.copy(brightness = 0.12f)
        state.change(manual)
        assertFalse(state.automatic)
        assertEquals(manual, state.effective(auto))
    }
}
