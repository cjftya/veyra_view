package com.core.veyraview

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.net.Uri
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntRect
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.core.veyraview.ui.viewer.NoiseReductionControl
import com.core.veyraview.ui.viewer.SmartLensFrame
import com.core.veyraview.ui.viewer.SmartLensPhoto
import com.core.veyraview.ui.viewer.SmartLensResult
import com.core.veyraview.ui.viewer.SmartLensStatus
import com.core.veyraview.ui.viewer.prepareSmartLensModel
import com.core.veyraview.ui.viewer.releaseSmartLensInference
import com.core.veyraview.ui.viewer.viewerInferenceLock
import com.core.veyraview.ui.viewer.readSmartLensModel
import com.core.veyraview.ui.viewer.runSmartLens
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.withLock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class SmartLensPipelineTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun strengthUsesCurrentRequestAndRetainsResultAtZero() {
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        try {
            val control = NoiseReductionControl()
            val result = SmartLensResult(bitmap)
            assertEquals(0f, control.strength)
            control.select()
            val first = control.generation
            assertEquals(1f, control.strength)
            control.changeStrength(0.25f)
            assertEquals(first, control.generation)
            assertTrue(control.publish(first, result))
            assertEquals(0.25f, control.strength)
            control.changeStrength(0f)
            assertEquals(result, control.result)
            control.changeStrength(1f)
            assertFalse(control.requested)

            control.invalidate()
            control.select()
            val second = control.generation
            control.cancel()
            assertFalse(control.publish(second, result))
            assertNull(control.result)
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun jpegRegionDecodeUsesExifRotationAndMirror() {
        val file = File.createTempFile("lens-exif-", ".jpg", context.cacheDir)
        val photo = Bitmap.createBitmap(32, 16, Bitmap.Config.ARGB_8888)
        val tile = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        try {
            photo.eraseColor(Color.RED)
            for (y in 0 until photo.height) for (x in 16 until photo.width) photo.setPixel(x, y, Color.BLUE)
            file.outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 100, it) }
            val exif = ExifInterface(file)
            exif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_TRANSVERSE.toString())
            exif.saveAttributes()
            SmartLensPhoto.open(context.contentResolver, Uri.fromFile(file)).use { source ->
                assertEquals(16, source.width)
                assertEquals(32, source.height)
                source.read(IntRect(0, 0, 8, 8), 1, Canvas(tile), RectF(0f, 0f, 8f, 8f))
                assertTrue(Color.blue(tile.getPixel(4, 4)) > 210)
                source.read(IntRect(0, 24, 8, 32), 1, Canvas(tile), RectF(0f, 0f, 8f, 8f))
                assertTrue(Color.red(tile.getPixel(4, 4)) > 210)
            }
        } finally {
            tile.recycle()
            photo.recycle()
            file.delete()
        }
    }

    @Test
    fun repeatedModelSessionsRetainVerifiedFiles() = runBlocking {
        val model = requireNotNull(readSmartLensModel(context))
        val frame = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        val runtime = Runtime.getRuntime()
        fun sample() = listOf(runtime.totalMemory() - runtime.freeMemory(), Debug.getNativeHeapAllocatedSize(), Debug.getPss() * 1024L)
        try {
            frame.eraseColor(Color.rgb(128, 65, 30))
            val before = sample()
            val peak = before.toMutableList()
            val started = SystemClock.elapsedRealtime()
            repeat(30) {
                runSmartLens(
                    context, model, Size(72f, 72f),
                    openSource = { SmartLensFrame(frame) },
                    progress = {
                        if (it is SmartLensStatus.Running && it.done == it.total) {
                            sample().forEachIndexed { i, bytes -> peak[i] = maxOf(peak[i], bytes) }
                        }
                    },
                    publish = { false },
                )
            }
            Log.i(
                "SmartLensTest",
                "java/native/pss bytes baseline=$before peak-at-tile-end=$peak after=${sample()} elapsed-ms=${SystemClock.elapsedRealtime() - started}",
            )
            viewerInferenceLock.withLock {
                releaseSmartLensInference()
                assertTrue(model.verifies(prepareSmartLensModel(context, model)))
                assertTrue(File(context.cacheDir, "smart-lens-models").listFiles().orEmpty().none { it.extension == "pending" })
            }
        } finally {
            frame.recycle()
        }
    }

    @Test
    fun sameSizeCorruptionIsReplacedAndOldVersionIsRemoved() = runBlocking {
        val model = requireNotNull(readSmartLensModel(context))
        viewerInferenceLock.withLock {
            releaseSmartLensInference()
            val cached = prepareSmartLensModel(context, model)
            val stale = File(cached.parentFile, "smart-lens-fast-stale.onnx").apply { writeText("stale") }
            java.io.RandomAccessFile(cached, "rw").use { stream ->
                val value = stream.readUnsignedByte()
                stream.seek(0)
                stream.writeByte(value xor 0xff)
            }
            assertFalse(model.verifies(cached))
            assertEquals(cached, prepareSmartLensModel(context, model))
            assertTrue(model.verifies(cached))
            assertFalse(stale.exists())
        }
    }

    @Test
    fun fastModelBlendsTilesAndCoversAllImageEdges() = runBlocking {
        val model = requireNotNull(readSmartLensModel(context))
        val frame = Bitmap.createBitmap(156, 156, Bitmap.Config.ARGB_8888)
        try {
            frame.eraseColor(Color.rgb(160, 90, 40))
            var progress: SmartLensStatus.Running? = null
            var published: Bitmap? = null
            val screen = frame.width.toFloat()
            runSmartLens(
                context, model, Size(screen, screen),
                openSource = { SmartLensFrame(frame) },
                progress = { if (it is SmartLensStatus.Running) progress = it },
                publish = { published = it.bitmap; true },
            )
            assertEquals(SmartLensStatus.Running(4, 4), progress)
            assertNotNull(published)
            val result = requireNotNull(published)
            try {
                assertEquals(screen.toInt(), result.width)
                assertEquals(255, Color.alpha(result.getPixel(result.width / 2, result.height / 2)))
                for (y in 0 until result.height) for (x in 0 until result.width) {
                    assertEquals("alpha at $x,$y", 255, Color.alpha(result.getPixel(x, y)))
                }
            } finally {
                result.recycle()
            }
        } finally {
            frame.recycle()
        }
    }
}
