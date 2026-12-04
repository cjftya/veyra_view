package com.core.veyraview

import android.graphics.Bitmap
import android.util.Half
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.core.veyraview.ui.viewer.adaptiveLut
import com.core.veyraview.ui.viewer.AdjustmentRenderer
import com.core.veyraview.ui.viewer.AdjustmentShaderKind
import com.core.veyraview.ui.viewer.EnhancementResult
import com.core.veyraview.ui.viewer.ViewerAdjustments
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class ViewerAdaptiveLutTest {
    @Test
    fun productShadersCompileAndBindTheirUniforms() {
        val curves = Bitmap.createBitmap(64, 16, Bitmap.Config.ARGB_8888)
        val atlas = Bitmap.createBitmap(33, 1089, Bitmap.Config.RGBA_F16)
        val prior = Bitmap.createBitmap(33, 1089, Bitmap.Config.RGBA_F16)
        for (kind in AdjustmentShaderKind.entries) {
            val result = when (kind) {
                AdjustmentShaderKind.Sdr, AdjustmentShaderKind.Hdr ->
                    EnhancementResult(tone = ViewerAdjustments(gamma = 1.2f, shadows = 0.5f))
                AdjustmentShaderKind.LocalContrast -> EnhancementResult(localContrast = curves)
                AdjustmentShaderKind.Lut, AdjustmentShaderKind.LutBlend -> EnhancementResult(lut = atlas)
            }
            AdjustmentRenderer(kind).effect(
                ViewerAdjustments(highlights = -0.3f), 0.7f, result,
                EnhancementResult(lut = prior), 0.5f, 512f, 512f,
            )
        }
    }

    @Test
    fun androidInferenceAndAtlasMatchPinnedPytorchCheckpoint() = runBlocking(Dispatchers.Default) {
        val pixels = IntArray(256 * 256) { i ->
            val x = i % 256
            val y = i / 256
            val r = (37 * x + 17 * y) and 255
            val g = (11 * x + 13 * y) and 255
            val b = (5 * x + 31 * y) and 255
            (0xff shl 24) or (r shl 16) or (g shl 8) or b
        }
        val bitmap = adaptiveLut(InstrumentationRegistry.getInstrumentation().targetContext, pixels)
        try {
            assertEquals(33, bitmap.width)
            assertEquals(1089, bitmap.height)
            val buffer = ByteBuffer.allocate(bitmap.byteCount).order(ByteOrder.nativeOrder())
            bitmap.copyPixelsToBuffer(buffer)

            // Goldens generated with the upstream paired sRGB checkpoint in float32.
            fun assertTexel(r: Int, g: Int, b: Int, expected: FloatArray) {
                val offset = ((b * 33 + g) * bitmap.rowBytes) + r * 8
                expected.forEachIndexed { channel, value ->
                    assertEquals(value, Half.toFloat(buffer.getShort(offset + channel * 2)), 0.001f)
                }
                assertEquals(1f, Half.toFloat(buffer.getShort(offset + 6)), 0f)
            }
            assertTexel(0, 0, 0, floatArrayOf(-0.085613f, -0.071268f, -0.081683f))
            assertTexel(32, 0, 0, floatArrayOf(0.887026f, -0.034575f, -0.041972f))
            assertTexel(0, 32, 0, floatArrayOf(0.037647f, 0.932745f, 0.024171f))
            assertTexel(0, 0, 32, floatArrayOf(0.064681f, 0.047646f, 0.892591f))
            assertTexel(5, 14, 25, floatArrayOf(0.061657f, 0.455623f, 0.800329f))
            assertTexel(32, 32, 32, floatArrayOf(1.030636f, 1.035026f, 1.037182f))
        } finally {
            bitmap.recycle()
        }
    }
}
