package com.core.veyraview.ui.viewer

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.util.Half
import androidx.annotation.RequiresApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal const val AdaptiveLutInputSize = 256
private const val LutEdge = 33
private const val LutCells = LutEdge * LutEdge * LutEdge
private const val LutValues = 3 * LutCells
private const val LutAssetFolder = "adaptive_lut"

internal val viewerInferenceLock = Mutex()
private var model: AdaptiveLutModel? = null

@RequiresApi(26)
internal suspend fun adaptiveLut(context: Context, pixels: IntArray): Bitmap = viewerInferenceLock.withLock {
    currentCoroutineContext().ensureActive()
    releaseSmartLensInference()
    releaseSpatialModel()
    val engine = model ?: measureEnhancement("ai_init") {
        AdaptiveLutModel(context).also { model = it }
    }
    val weights = measureEnhancement("ai_inference") { engine.weights(pixels) }
    currentCoroutineContext().ensureActive()
    measureEnhancement("lut_build") { engine.atlas(weights) }
}

@RequiresApi(26)
internal fun releaseAdaptiveLutSession() {
    // The caller holds viewerInferenceLock for the life of its super-resolution session.
    val previous = model
    model = null
    previous?.close()
}

// One lazily initialized process-wide session avoids repeated native allocation on media changes.
@RequiresApi(26)
private class AdaptiveLutModel(context: Context) {
    private val environment = OrtEnvironment.getEnvironment()
    private val basis = context.assets.open("$LutAssetFolder/basis.rgbf32").use { stream ->
        val bytes = stream.readBytes()
        require(bytes.size == 3 * LutValues * Float.SIZE_BYTES)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        FloatArray(buffer.remaining()).also { buffer.get(it) }
    }
    private val options = OrtSession.SessionOptions().apply {
        setIntraOpNumThreads(1)
        setInterOpNumThreads(1)
        addConfigEntry("session.intra_op.allow_spinning", "0")
    }
    private val session = try {
        val classifier = context.assets.open("$LutAssetFolder/classifier.onnx").use { it.readBytes() }
        environment.createSession(classifier, options)
    } catch (error: Throwable) {
        options.close()
        throw error
    }

    fun close() {
        try {
            session.close()
        } finally {
            options.close()
        }
    }

    fun weights(pixels: IntArray): FloatArray {
        check(pixels.size == AdaptiveLutInputSize * AdaptiveLutInputSize)
        val input = FloatArray(pixels.size * 3)
        for (index in pixels.indices) {
            val pixel = pixels[index]
            input[index] = ((pixel ushr 16) and 255) / 255f
            input[pixels.size + index] = ((pixel ushr 8) and 255) / 255f
            input[pixels.size * 2 + index] = (pixel and 255) / 255f
        }
        val edge = AdaptiveLutInputSize.toLong()
        OnnxTensor.createTensor(environment, FloatBuffer.wrap(input), longArrayOf(1, 3, edge, edge)).use { tensor ->
            session.run(mapOf("image" to tensor)).use { result ->
                val buffer = (result[0] as OnnxTensor).floatBuffer
                return FloatArray(3).also { weights ->
                    buffer.get(weights)
                    require(weights.all { it.isFinite() })
                }
            }
        }
    }

    fun atlas(weights: FloatArray): Bitmap {
        val buffer = ByteBuffer.allocate(LutCells * 4 * Short.SIZE_BYTES).order(ByteOrder.nativeOrder())
        val texels = buffer.asShortBuffer()
        val one = Half.toHalf(1f)
        // Source layout is [basis, output channel, blue, green, red].
        // Each blue slice becomes 33 rows, with red on X and green on Y.
        for (index in 0 until LutCells) {
            for (channel in 0..2) {
                val offset = channel * LutCells + index
                val sample = weights[0] * basis[offset] +
                    weights[1] * basis[LutValues + offset] +
                    weights[2] * basis[2 * LutValues + offset]
                texels.put(Half.toHalf(sample))
            }
            texels.put(one)
        }
        return Bitmap.createBitmap(LutEdge, LutEdge * LutEdge, Bitmap.Config.RGBA_F16).apply {
            copyPixelsFromBuffer(buffer)
        }
    }
}
