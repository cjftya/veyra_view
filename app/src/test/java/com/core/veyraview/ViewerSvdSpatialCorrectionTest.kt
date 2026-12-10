package com.core.veyraview

import com.core.veyraview.ui.viewer.SvdAtlasRows
import com.core.veyraview.ui.viewer.SvdGridEdge
import com.core.veyraview.ui.viewer.SvdLutEdge
import com.core.veyraview.ui.viewer.SvdSpatialResidualLimit
import com.core.veyraview.ui.viewer.limitSvdSpatialResidual
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class ViewerSvdSpatialCorrectionTest {
    @Test
    fun limitsCombinedSpatialTermsAndKeepsColorAnchors() {
        val coefficients = FloatArray(SvdAtlasRows * SvdLutEdge * 3 + 3)
        val xy = index(plane = 0, row = 12, x = 15, channel = 0)
        val xr = index(plane = 1, row = 4, x = 15, channel = 0)
        val yr = index(plane = 2, row = 4, x = 12, channel = 0)
        val xrReference = index(plane = 1, row = 4, x = 0, channel = 0)
        val yrReference = index(plane = 2, row = 4, x = 0, channel = 0)
        val lut = index(plane = 3, row = 0, x = 5, channel = 1)
        coefficients[xy] = 3f
        coefficients[xrReference] = 0.5f
        coefficients[xr] = 2.5f
        coefficients[yrReference] = 0.25f
        coefficients[yr] = 1.25f
        coefficients[lut] = 0.8f
        coefficients[coefficients.lastIndex] = 0.25f

        val limited = limitSvdSpatialResidual(coefficients)
        val sum = limited[xy] + (limited[xr] - limited[xrReference]) + (limited[yr] - limited[yrReference])
        assertNotSame(coefficients, limited)
        assertEquals(SvdSpatialResidualLimit, sum, 1e-6f)
        assertEquals(3f, coefficients[xy], 0f)
        assertEquals(0.5f, limited[xrReference], 0f)
        assertEquals(0.25f, limited[yrReference], 0f)
        assertEquals(0.8f, limited[lut], 0f)
        assertEquals(0.25f, limited.last(), 0f)
    }

    @Test
    fun preservesAnAtlasWithSmallSpatialDifferences() {
        val coefficients = FloatArray(SvdAtlasRows * SvdLutEdge * 3 + 3)
        coefficients[index(plane = 0, row = 8, x = 8, channel = 2)] = 0.03f
        assertSame(coefficients, limitSvdSpatialResidual(coefficients))
    }

    private fun index(plane: Int, row: Int, x: Int, channel: Int): Int =
        ((plane * SvdGridEdge + row) * SvdLutEdge + x) * 3 + channel
}
