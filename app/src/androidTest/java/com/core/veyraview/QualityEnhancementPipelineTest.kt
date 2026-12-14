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
import com.core.veyraview.ui.viewer.QualityEnhancementFrame
import com.core.veyraview.ui.viewer.QualityEnhancementPhoto
import com.core.veyraview.ui.viewer.QualityEnhancementResult
import com.core.veyraview.ui.viewer.QualityEnhancementStatus
import com.core.veyraview.ui.viewer.prepareQualityEnhancementModel
import com.core.veyraview.ui.viewer.releaseQualityEnhancementInference
import com.core.veyraview.ui.viewer.viewerInferenceLock
import com.core.veyraview.ui.viewer.readQualityEnhancementModel
import com.core.veyraview.ui.viewer.runQualityEnhancement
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
class QualityEnhancementPipelineTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun startCreatesFreshRequestAndDiscardsPreviousResult() {
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        try {
            val control = NoiseReductionControl()
            val result = QualityEnhancementResult(bitmap)
            assertFalse(control.requested)
            assertNull(control.result)
            control.start()
            val first = control.generation
            control.start()
            assertEquals(first, control.generation)
            assertTrue(control.publish(first, result))
            assertEquals(result, control.result)
            assertFalse(control.requested)

            control.start()
            val second = control.generation
            assertTrue(second > first)
            assertNull(control.result)
            assertFalse(control.publish(first, result))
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
            QualityEnhancementPhoto.open(context.contentResolver, Uri.fromFile(file)).use { source ->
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
        val model = requireNotNull(readQualityEnhancementModel(context))
        val frame = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        val runtime = Runtime.getRuntime()
        fun sample() = listOf(runtime.totalMemory() - runtime.freeMemory(), Debug.getNativeHeapAllocatedSize(), Debug.getPss() * 1024L)
        try {
            frame.eraseColor(Color.rgb(128, 65, 30))
            val before = sample()
            val peak = before.toMutableList()
            val started = SystemClock.elapsedRealtime()
            repeat(30) {
                runQualityEnhancement(
                    context, model, Size(72f, 72f),
                    openSource = { QualityEnhancementFrame(frame) },
                    progress = {
                        if (it is QualityEnhancementStatus.Running && it.done == it.total) {
                            sample().forEachIndexed { i, bytes -> peak[i] = maxOf(peak[i], bytes) }
                        }
                    },
                    publish = { false },
                )
            }
            Log.i(
                "QualityEnhancementTest",
                "java/native/pss bytes baseline=$before peak-at-tile-end=$peak after=${sample()} elapsed-ms=${SystemClock.elapsedRealtime() - started}",
            )
            viewerInferenceLock.withLock {
                releaseQualityEnhancementInference()
                assertTrue(model.verifies(prepareQualityEnhancementModel(context, model)))
                assertTrue(File(context.cacheDir, "quality-enhancement-models").listFiles().orEmpty().none { it.extension == "pending" })
            }
        } finally {
            frame.recycle()
        }
    }

    @Test
    fun sameSizeCorruptionIsReplacedAndOldVersionIsRemoved() = runBlocking {
        val model = requireNotNull(readQualityEnhancementModel(context))
        viewerInferenceLock.withLock {
            releaseQualityEnhancementInference()
            val cached = prepareQualityEnhancementModel(context, model)
            val stale = File(cached.parentFile, "quality-enhancement-fast-stale.onnx").apply { writeText("stale") }
            java.io.RandomAccessFile(cached, "rw").use { stream ->
                val value = stream.readUnsignedByte()
                stream.seek(0)
                stream.writeByte(value xor 0xff)
            }
            assertFalse(model.verifies(cached))
            assertEquals(cached, prepareQualityEnhancementModel(context, model))
            assertTrue(model.verifies(cached))
            assertFalse(stale.exists())
        }
    }

    @Test
    fun fastModelBlendsTilesAndCoversAllImageEdges() = runBlocking {
        val model = requireNotNull(readQualityEnhancementModel(context))
        val frame = Bitmap.createBitmap(156, 156, Bitmap.Config.ARGB_8888)
        try {
            frame.eraseColor(Color.rgb(160, 90, 40))
            var progress: QualityEnhancementStatus.Running? = null
            var published: Bitmap? = null
            val screen = frame.width.toFloat()
            runQualityEnhancement(
                context, model, Size(screen, screen),
                openSource = { QualityEnhancementFrame(frame) },
                progress = { if (it is QualityEnhancementStatus.Running) progress = it },
                publish = { published = it.bitmap; true },
            )
            assertEquals(QualityEnhancementStatus.Running(4, 4), progress)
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
