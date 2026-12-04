package com.core.veyraview

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.HardwareRenderer
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.media.ImageReader
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.geometry.Size
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.core.veyraview.ui.viewer.AdjustmentRenderer
import com.core.veyraview.ui.viewer.AdjustmentShaderKind
import com.core.veyraview.ui.viewer.EnhancementResult
import com.core.veyraview.ui.viewer.ViewerAdjustment
import com.core.veyraview.ui.viewer.ViewerAdjustments
import com.core.veyraview.ui.viewer.ViewerBitmapRenderer
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class ViewerBitmapRendererTest {
    @Test
    fun identityEffectOnFitLayerLosesDetailThatDirectRenderingRetains() {
        val bitmap = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.BLACK)
            // One-pixel diagonal strokes average to grey when first reduced to Fit size.
            for (y in 0 until height) for (x in (y % 2) until width step 2) setPixel(x, y, Color.WHITE)
        }
        val identity = RenderEffect.createRuntimeShaderEffect(
            RuntimeShader("uniform shader source; half4 main(float2 xy) { return source.eval(xy); }"),
            "source",
        )
        val product = ViewerBitmapRenderer(bitmap)
        val paint = product.paint(ViewerAdjustment(ViewerAdjustments.Original))
        val neutralPaint = product.paint(ViewerAdjustment(
            ViewerAdjustments.Original,
            EnhancementResult(tone = ViewerAdjustments(gamma = 2f)),
            strength = 0f,
        ))
        val bounds = Size(128f, 128f)

        for (zoom in listOf(1f, 2f, 4f)) {
            val original = render { drawRenderNode(legacyNode(bitmap, 128, zoom = zoom)) }
            val processed = render { drawRenderNode(legacyNode(bitmap, 128, identity, zoom)) }
            val direct = render {
                scale(zoom, zoom)
                product.draw(this, bounds, paint)
            }
            val neutral = render {
                scale(zoom, zoom)
                product.draw(this, bounds, neutralPaint)
            }
            assertChannelsClose(original, direct)
            assertChannelsClose(direct, neutral)
            if (zoom == 1f) {
                assertChannelsClose(original, processed)
            } else {
                val start = 64 * FrameSize + 64
                val row = start until start + 8
                val directContrast = row.maxOf { direct[it] } - row.minOf { direct[it] }
                val fitLayerContrast = row.maxOf { processed[it] } - row.minOf { processed[it] }
                Log.i("ViewerBitmapTest", "$zoom× pixel contrast: direct=$directContrast, fit layer=$fitLayerContrast")
                assertTrue("$zoom× original detail", directContrast >= 55)
                assertTrue("$zoom× identity detail loss", fitLayerContrast <= 2)
            }
        }
    }

    @Test
    fun nativePixelToneMatchesLegacyForDarkRampAndPremultipliedPixels() {
        val bitmap = Bitmap.createBitmap(FrameSize, FrameSize, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) for (x in 0 until width) {
                setPixel(x, y, Color.argb(y, x / 4, x / 4, x / 4))
            }
        }
        val curves = Bitmap.createBitmap(64, 16, Bitmap.Config.ARGB_8888).apply {
            for (y in 0 until height) for (x in 0 until width) {
                val level = (x * (2 + y / 8)).coerceAtMost(255)
                setPixel(x, y, Color.rgb(level, level, level))
            }
        }
        val atlas = Bitmap.createBitmap(33, 1089, Bitmap.Config.RGBA_F16).apply { eraseColor(Color.LTGRAY) }
        val product = ViewerBitmapRenderer(bitmap)
        val modes = listOf(
            AdjustmentShaderKind.Sdr to ViewerAdjustment(ViewerAdjustments(gamma = 2.2f)),
            AdjustmentShaderKind.Sdr to ViewerAdjustment(ViewerAdjustments(gamma = 1.5f)),
            AdjustmentShaderKind.Sdr to ViewerAdjustment(ViewerAdjustments.Original,
                EnhancementResult(tone = ViewerAdjustments(shadows = 0.8f))),
            AdjustmentShaderKind.Sdr to ViewerAdjustment(ViewerAdjustments.Original,
                EnhancementResult(tone = ViewerAdjustments(gamma = 1.4f))),
            AdjustmentShaderKind.LocalContrast to ViewerAdjustment(ViewerAdjustments.Original,
                EnhancementResult(localContrast = curves)),
            AdjustmentShaderKind.Lut to ViewerAdjustment(ViewerAdjustments.Original, EnhancementResult(lut = atlas)),
        )
        var previous: IntArray? = null
        for ((kind, adjustments) in modes) {
            val paint = product.paint(adjustments)
            val direct = render { product.draw(this, Size(FrameSize.toFloat(), FrameSize.toFloat()), paint) }
            val effect = AdjustmentRenderer(kind).effect(
                adjustments.manual, adjustments.strength, adjustments.auto, null, 1f,
                FrameSize.toFloat(), FrameSize.toFloat(),
            )
            val legacy = render { drawRenderNode(legacyNode(bitmap, FrameSize, effect.asAndroidRenderEffect())) }
            // Intermediate RGBA8888 rounding can be amplified when a translucent pixel is brightened.
            assertChannelsClose(legacy, direct, tolerance = 3)
            assertTrue("$kind produced a new frame", previous?.contentEquals(direct) != true)
            previous = direct
            if (kind == AdjustmentShaderKind.LocalContrast) {
                val moved = render {
                    translate(-32f, -64f)
                    scale(2f, 2f)
                    product.draw(this, Size(FrameSize / 2f, FrameSize / 2f), paint)
                }
                for (y in 0 until FrameSize - 64) for (x in 0 until FrameSize - 32) {
                    assertEquals(direct[(y + 64) * FrameSize + x + 32], moved[y * FrameSize + x])
                }
            }
        }
    }

    private fun legacyNode(bitmap: Bitmap, size: Int, effect: RenderEffect? = null, zoom: Float = 1f): RenderNode =
        RenderNode("Fit control").apply {
            setPosition(0, 0, size, size)
            pivotX = 0f
            pivotY = 0f
            scaleX = zoom
            scaleY = zoom
            beginRecording().drawBitmap(bitmap, null, Rect(0, 0, size, size), Paint(Paint.FILTER_BITMAP_FLAG))
            endRecording()
            setRenderEffect(effect)
        }

    private fun render(draw: Canvas.() -> Unit): IntArray {
        ImageReader.newInstance(FrameSize, FrameSize, PixelFormat.RGBA_8888, 2).use { reader ->
            val root = RenderNode("Viewer test frame").apply {
                setPosition(0, 0, FrameSize, FrameSize)
                beginRecording().apply {
                    drawColor(Color.BLACK)
                    draw()
                }
                endRecording()
            }
            val renderer = HardwareRenderer()
            try {
                renderer.setSurface(reader.surface)
                renderer.setContentRoot(root)
                renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
                val timeout = SystemClock.uptimeMillis() + 3000
                while (SystemClock.uptimeMillis() < timeout) {
                    reader.acquireNextImage()?.use { frame ->
                        val plane = frame.planes[0]
                        return IntArray(FrameSize * FrameSize) { i ->
                            val offset = i / FrameSize * plane.rowStride + i % FrameSize * plane.pixelStride
                            plane.buffer.get(offset).toInt() and 255
                        }
                    }
                    SystemClock.sleep(10)
                }
                error("HardwareRenderer did not produce an image")
            } finally {
                renderer.destroy()
            }
        }
    }

    private fun assertChannelsClose(expected: IntArray, actual: IntArray, tolerance: Int = 1) {
        val maxError = expected.indices.maxOf { abs(expected[it] - actual[it]) }
        assertTrue("Red channel maximum error was $maxError (tolerance $tolerance)", maxError <= tolerance)
    }

    companion object {
        private const val FrameSize = 256
    }
}
