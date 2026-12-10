package com.core.veyraview.ui.viewer

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.content.Context
import android.graphics.Bitmap
import android.util.Half
import androidx.annotation.RequiresApi
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock

internal const val SpatialInputSize = 256
internal const val HdrGridEdge = 16
internal const val HdrGridDepth = 8
internal const val HdrGuideFloats = 112
internal const val SvdGridEdge = 17
internal const val SvdLutEdge = 33
internal const val SvdAtlasRows = 3 * (SvdGridEdge + SvdLutEdge)
internal const val ModelFolder = "spatial_enhancement"
internal const val MaxModelBytes = 32L * 1024 * 1024

internal class SpatialModelMissing : IllegalStateException("Local spatial model files are missing")
internal class SpatialVideoConstrained : IllegalStateException("Spatial video analysis cannot keep up")

internal data class SpatialEnhancement(
    val algorithm: EnhancementAlgorithm,
    val atlas: Bitmap,
    val parameters: FloatArray,
)

internal class SpatialCoefficients(
    val algorithm: EnhancementAlgorithm,
    val values: FloatArray,
    val guide: FloatArray?,
) {
    fun smoothFrom(previous: SpatialCoefficients?): SpatialCoefficients {
        if (previous == null) return this
        val smoothed = FloatArray(values.size) { index ->
            previous.values[index] + 0.45f * (values[index] - previous.values[index])
        }
        return SpatialCoefficients(algorithm, smoothed, guide)
    }

    @RequiresApi(26)
    fun toResult(): EnhancementResult = measureEnhancement("spatial_atlas_build") {
        val hdr = algorithm == EnhancementAlgorithm.HdrNet
        val atlasValues = if (hdr) values else limitSvdSpatialResidual(values)
        val columns = if (hdr) HdrGridEdge else SvdLutEdge
        val rows = if (hdr) 4 * HdrGridDepth * HdrGridEdge else SvdAtlasRows
        val bitmap = Bitmap.createBitmap(columns, rows, Bitmap.Config.RGBA_F16)
        try {
            val bytes = ByteBuffer.allocate(bitmap.byteCount).order(ByteOrder.nativeOrder())
            for (y in 0 until rows) {
                bytes.position(y * bitmap.rowBytes)
                for (x in 0 until columns) {
                    val index = (y * columns + x) * 3
                    bytes.putShort(Half.toHalf(atlasValues[index]))
                    bytes.putShort(Half.toHalf(atlasValues[index + 1]))
                    bytes.putShort(Half.toHalf(atlasValues[index + 2]))
                    bytes.putShort(0x3c00.toShort())
                }
            }
            bytes.rewind()
            bitmap.copyPixelsFromBuffer(bytes)
            val parameters = guide ?: values.copyOfRange(values.size - 3, values.size)
            EnhancementResult(spatial = SpatialEnhancement(algorithm, bitmap, parameters))
        } catch (error: Throwable) {
            bitmap.recycle()
            throw error
        }
    }
}

private var spatialSession: SpatialModel? = null

// Access is serialized with the existing viewer and noise-reduction inference sessions.
internal fun releaseSpatialModel() {
    val previous = spatialSession
    spatialSession = null
    previous?.close()
}

internal suspend fun releaseSpatialModelOnStop(algorithm: EnhancementAlgorithm) =
    viewerInferenceLock.withLock {
        if (spatialSession?.algorithm == algorithm) releaseSpatialModel()
    }

@RequiresApi(26)
internal suspend fun prepareSpatialModel(context: Context, algorithm: EnhancementAlgorithm) {
    viewerInferenceLock.withLock {
        currentCoroutineContext().ensureActive()
        openSelectedSpatialModel(context, algorithm)
    }
}

@RequiresApi(26)
internal suspend fun spatialCoefficients(
    context: Context,
    algorithm: EnhancementAlgorithm,
    pixels: IntArray,
): SpatialCoefficients = viewerInferenceLock.withLock {
    currentCoroutineContext().ensureActive()
    val current = openSelectedSpatialModel(context, algorithm)
    measureEnhancement("spatial_inference_${algorithm.name}") { current.infer(pixels) }
        .also { currentCoroutineContext().ensureActive() }
}

@RequiresApi(26)
private fun openSelectedSpatialModel(context: Context, algorithm: EnhancementAlgorithm): SpatialModel {
    releaseSmartLensInference()
    releaseAdaptiveLutSession()
    return spatialSession?.takeIf { it.algorithm == algorithm } ?: measureEnhancement("spatial_init_${algorithm.name}") {
        releaseSpatialModel()
        val directory = File(context.filesDir, ModelFolder)
        val installed = File(directory, spatialModelInstallName(algorithm))
        val downloaded = File(directory, DownloadedSpatialModelFolder)
        val modelDirectory = when {
            installed.isDirectory -> installed
            downloaded.isDirectory -> downloaded
            else -> directory
        }
        SpatialModel(modelDirectory, algorithm).also { spatialSession = it }
    }
}

internal class SpatialModel(directory: File, val algorithm: EnhancementAlgorithm) : AutoCloseable {
    private val environment = OrtEnvironment.getEnvironment()
    private val hdr = algorithm == EnhancementAlgorithm.HdrNet
    private val inputShape = if (hdr) {
        longArrayOf(1, SpatialInputSize.toLong(), SpatialInputSize.toLong(), 3)
    } else {
        longArrayOf(1, 3, SpatialInputSize.toLong(), SpatialInputSize.toLong())
    }
    private val outputSize = if (hdr) {
        4 * HdrGridDepth * HdrGridEdge * HdrGridEdge * 3
    } else {
        SvdAtlasRows * SvdLutEdge * 3 + 3
    }
    private val model = File(directory, if (hdr) "hdrnet.onnx" else "svdlut.onnx")
    private val guide = if (hdr) readGuide(File(directory, "hdrnet-guide.f32")) else null
    private val input = ByteBuffer.allocateDirect(SpatialInputSize * SpatialInputSize * 3 * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()
    private val session = openSession()

    private fun openSession(): OrtSession {
        if (!model.isFile) throw SpatialModelMissing()
        check(model.length() in 1..MaxModelBytes) { "Invalid spatial ONNX file size" }
        val session = OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            options.setInterOpNumThreads(1)
            environment.createSession(model.absolutePath, options)
        }
        try {
            val inInfo = session.inputInfo.getValue("input").info as TensorInfo
            val outInfo = session.outputInfo.getValue("coefficients").info as TensorInfo
            check(session.numInputs == 1L && inInfo.type == OnnxJavaType.FLOAT && inInfo.shape.contentEquals(inputShape))
            check(outInfo.type == OnnxJavaType.FLOAT && outInfo.shape.contentEquals(longArrayOf(1, outputSize.toLong())))
        } catch (error: Throwable) {
            session.close()
            throw error
        }
        return session
    }

    fun infer(pixels: IntArray): SpatialCoefficients {
        check(pixels.size == SpatialInputSize * SpatialInputSize)
        for (index in pixels.indices) {
            val pixel = pixels[index]
            val offset = if (hdr) 3 * index else index
            val stride = if (hdr) 1 else pixels.size
            input.put(offset, ((pixel ushr 16) and 255) / 255f)
            input.put(offset + stride, ((pixel ushr 8) and 255) / 255f)
            input.put(offset + 2 * stride, (pixel and 255) / 255f)
        }
        val values = OnnxTensor.createTensor(environment, input, inputShape).use { tensor ->
            session.run(mapOf("input" to tensor), setOf("coefficients")).use { result ->
                val output = (result.get("coefficients").get() as OnnxTensor).floatBuffer
                FloatArray(outputSize).also { output.get(it) }
            }
        }
        check(values.all { it.isFinite() && it in -65504f..65504f }) { "Invalid spatial coefficients" }
        return SpatialCoefficients(algorithm, values, guide)
    }

    override fun close() = session.close()
}

private fun readGuide(file: File): FloatArray {
    if (!file.isFile) throw SpatialModelMissing()
    check(file.length() == HdrGuideFloats * 4L) { "Invalid HDRNet curve guide size" }
    val buffer = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    return FloatArray(HdrGuideFloats).also { guide ->
        buffer.get(guide)
        check(guide.all(Float::isFinite)) { "Invalid HDRNet curve guide" }
    }
}
