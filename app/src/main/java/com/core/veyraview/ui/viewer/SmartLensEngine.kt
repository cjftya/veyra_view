package com.core.veyraview.ui.viewer

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.PowerManager
import android.os.SystemClock
import android.util.Half
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Rect as ViewerRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntRect
import com.core.veyraview.BuildConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal sealed interface SmartLensStatus {
    data object Idle : SmartLensStatus
    data object Preparing : SmartLensStatus
    data object Loading : SmartLensStatus
    data class Running(val done: Int, val total: Int) : SmartLensStatus
    data object Compositing : SmartLensStatus
    data object Completed : SmartLensStatus
    data object Cancelled : SmartLensStatus
    data object Failed : SmartLensStatus
    data object Constrained : SmartLensStatus
}

internal data class SmartLensResult(val bitmap: Bitmap, val bounds: ViewerRect, val detailOnly: Boolean = false)
internal class SmartLensResourcesUnavailable : Exception()

private val smartLensDispatcher = Dispatchers.IO.limitedParallelism(1)

@RequiresApi(33)
internal suspend fun runSmartLens(
    context: Context,
    model: SmartLensModel,
    area: SmartLensArea,
    display: Size,
    detailOnly: Boolean = false,
    openSource: () -> SmartLensSource,
    progress: suspend (SmartLensStatus) -> Unit,
    measurement: SmartLensMeasurement? = null,
    publish: (SmartLensResult) -> Boolean,
) = withContext(smartLensDispatcher) {
    val timing = if (BuildConfig.DEBUG) measurement else null
    val started = timing?.let { SystemClock.elapsedRealtimeNanos() }
    try {
        viewerInferenceLock.withLock {
            val coroutine = currentCoroutineContext()
            val resources = checkSmartLensResources(context)
            val threads = selectSmartLensIntraOpThreads(
                model.mode, Runtime.getRuntime().availableProcessors(), resources, timing?.requestedThreads,
            ) ?: throw SmartLensResourcesUnavailable()
            timing?.intraOpThreads = threads
            releaseAdaptiveLutSession()
            progress(SmartLensStatus.Preparing)
            timing.measure(SmartLensStage.OpenSource, openSource).use { source ->
                val plan = smartLensPlan(source.width, source.height, area.bounds, display, model.edge, model.halo, model.scale)
                timing?.plan = plan
                val bounds = ViewerRect(
                    plan.region.left.toFloat() / source.width, plan.region.top.toFloat() / source.height,
                    plan.region.right.toFloat() / source.width, plan.region.bottom.toFloat() / source.height,
                )
                progress(SmartLensStatus.Loading)
                val output = Bitmap.createBitmap(plan.output.width.toInt(), plan.output.height.toInt(), Bitmap.Config.ARGB_8888)
                var published = false
                try {
                    withSmartLensSession(context, model, threads, timing) { environment, session, options ->
                        val canvas = Canvas(output)
                        SmartLensTiles(source, model, plan.sample, environment, session, detailOnly, timing).use { painter ->
                            progress(SmartLensStatus.Running(0, plan.tiles.size))
                            plan.tiles.forEachIndexed { index, tile ->
                                coroutine.ensureActive()
                                checkSmartLensResources(context)
                                painter.draw(tile, plan.region, canvas, options, index)
                                progress(SmartLensStatus.Running(index + 1, plan.tiles.size))
                            }
                        }
                    }
                    progress(SmartLensStatus.Compositing)
                    timing.measure(SmartLensStage.Composite) {
                        area.circle?.let { featherSmartLens(output, it, display, area.bounds, bounds) }
                    }
                    coroutine.ensureActive()
                    withContext(Dispatchers.Main.immediate) {
                        published = publish(SmartLensResult(output, bounds, detailOnly))
                    }
                } finally {
                    if (!published) output.recycle()
                }
            }
        }
    } finally {
        if (timing != null && started != null) timing.totalNanos = SystemClock.elapsedRealtimeNanos() - started
    }
}

@RequiresApi(33)
internal fun checkSmartLensResources(context: Context): SmartLensResources {
    val activity = context.getSystemService(ActivityManager::class.java)
    val memory = ActivityManager.MemoryInfo().also(activity::getMemoryInfo)
    val thermal = context.getSystemService(PowerManager::class.java).currentThermalStatus
    return SmartLensResources(activity.isLowRamDevice, memory.lowMemory, memory.availMem, memory.threshold, thermal)
        .also { if (!it.allowsInference) throw SmartLensResourcesUnavailable() }
}

@RequiresApi(33)
private suspend fun withSmartLensSession(
    context: Context,
    model: SmartLensModel,
    intraOpThreads: Int,
    timing: SmartLensMeasurement?,
    run: suspend (OrtEnvironment, OrtSession, OrtSession.RunOptions) -> Unit,
) {
    var file: File? = null
    try {
        val modelFile = timing.measure(SmartLensStage.ModelPreparation) {
            val directory = File(context.cacheDir, "smart-lens-models")
            check(directory.isDirectory || directory.mkdir())
            directory.listFiles { entry -> entry.name.startsWith("smart-lens-") && entry.extension == "onnx" }
                ?.forEach { it.delete() }
            if (directory.usableSpace < model.bytes * 2) throw SmartLensResourcesUnavailable()
            File.createTempFile("smart-lens-", ".onnx", directory).also {
                file = it
                model.copyTo(context, it)
            }
        }
        currentCoroutineContext().ensureActive()
        checkSmartLensResources(context)
        val environment = OrtEnvironment.getEnvironment()
        OrtSession.SessionOptions().use { options ->
            options.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
            options.setIntraOpNumThreads(intraOpThreads)
            options.setInterOpNumThreads(1)
            options.setCPUArenaAllocator(false)
            options.setMemoryPatternOptimization(false)
            options.addConfigEntry("session.intra_op.allow_spinning", "0")
            val session = timing.measure(SmartLensStage.SessionCreation) {
                environment.createSession(modelFile.absolutePath, options)
            }
            var closeStarted = 0L
            try {
                session.use {
                    try {
                        fun validate(info: TensorInfo, edge: Int, type: OnnxJavaType) {
                            val expected = longArrayOf(1, 3, edge.toLong(), edge.toLong())
                            require(info.type == type && info.shape.size == expected.size)
                            require(info.shape.indices.all { info.shape[it] == expected[it] || info.shape[it] == -1L })
                        }
                        require(session.inputNames == setOf(model.input) && session.outputNames == setOf(model.output))
                        validate(session.inputInfo.getValue(model.input).info as TensorInfo, model.edge, model.inputType)
                        validate(session.outputInfo.getValue(model.output).info as TensorInfo, model.edge * model.scale, model.outputType)
                        withSmartLensRunOptions(timing) { runOptions -> run(environment, session, runOptions) }
                    } finally {
                        if (timing != null) closeStarted = SystemClock.elapsedRealtimeNanos()
                    }
                }
            } finally {
                if (timing != null) {
                    timing.stageNanos[SmartLensStage.SessionClose.ordinal] = SystemClock.elapsedRealtimeNanos() - closeStarted
                }
            }
        }
    } finally {
        file?.delete()
    }
}

private suspend fun withSmartLensRunOptions(
    timing: SmartLensMeasurement?,
    run: suspend (OrtSession.RunOptions) -> Unit,
) = OrtSession.RunOptions().use { options ->
    coroutineScope {
        val terminator = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                timing?.markCancellationRequested()
                runCatching { options.setTerminate(true) }
            }
        }
        try {
            run(options)
        } catch (error: Exception) {
            // ORT can throw when the termination flag is set on a cancelled job.
            currentCoroutineContext().ensureActive()
            throw error
        } finally {
            // Native code has returned. Join the terminator before closing its RunOptions.
            withContext(NonCancellable) { terminator.cancelAndJoin() }
        }
    }
}

@RequiresApi(33)
private class SmartLensTiles(
    private val source: SmartLensSource,
    private val model: SmartLensModel,
    private val sample: Int,
    private val environment: OrtEnvironment,
    private val session: OrtSession,
    private val detailOnly: Boolean,
    private val timing: SmartLensMeasurement?,
) : AutoCloseable {
    private val edge = model.edge
    private val scaled = edge * model.scale
    private val inputCount = edge * edge
    private val outputCount = scaled * scaled
    private val input = ByteBuffer.allocateDirect(3 * inputCount * if (model.inputType == OnnxJavaType.FLOAT) 4 else 2)
        .order(ByteOrder.nativeOrder())
    private val inputPixels = IntArray(inputCount)
    private val reference = if (detailOnly) FloatArray(inputCount) else null
    private val outputPixels = IntArray(outputCount)
    private val inputBitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
    private val outputBitmap = try {
        Bitmap.createBitmap(scaled, scaled, Bitmap.Config.ARGB_8888)
    } catch (failure: Throwable) {
        inputBitmap.recycle()
        throw failure
    }
    private val inputCanvas = Canvas(inputBitmap)

    fun draw(tile: SmartLensTile, region: IntRect, canvas: Canvas, options: OrtSession.RunOptions, index: Int) {
        val valid = IntRect(
            maxOf(tile.inputLeft, 0), maxOf(tile.inputTop, 0),
            minOf(tile.inputLeft + edge * sample, source.width),
            minOf(tile.inputTop + edge * sample, source.height),
        )
        val left = ((valid.left - tile.inputLeft) / sample).coerceIn(0, edge - 1)
        val top = ((valid.top - tile.inputTop) / sample).coerceIn(0, edge - 1)
        val right = (left + ceil(valid.width.toDouble() / sample).toInt()).coerceIn(left + 1, edge)
        val bottom = (top + ceil(valid.height.toDouble() / sample).toInt()).coerceIn(top + 1, edge)
        timing.measure(SmartLensStage.Decode) {
            inputBitmap.eraseColor(Color.TRANSPARENT)
            source.read(valid, sample, inputCanvas, RectF(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()))
        }
        fun mirror(value: Int, start: Int, end: Int): Int {
            val width = end - start
            val reflected = Math.floorMod(value - start, 2 * width)
            return start + minOf(reflected, 2 * width - 1 - reflected)
        }
        val tensor = timing.measure(SmartLensStage.Input) {
            inputBitmap.getPixels(inputPixels, 0, edge, 0, 0, edge, edge)
            input.clear()
            reference?.let { luminance ->
                for (y in 0 until edge) for (x in 0 until edge) {
                    val pixel = inputPixels[mirror(y, top, bottom) * edge + mirror(x, left, right)]
                    luminance[y * edge + x] =
                        (Color.red(pixel) * .2126f + Color.green(pixel) * .7152f + Color.blue(pixel) * .0722f) / 255f
                }
            }
            for (shift in 16 downTo 0 step 8) {
                for (y in 0 until edge) for (x in 0 until edge) {
                    val pixel = inputPixels[mirror(y, top, bottom) * edge + mirror(x, left, right)]
                    val value = ((pixel ushr shift) and 255) / 255f
                    if (model.inputType == OnnxJavaType.FLOAT) input.putFloat(value) else input.putShort(Half.toHalf(value))
                }
            }
            input.flip()
            val shape = longArrayOf(1, 3, edge.toLong(), edge.toLong())
            OnnxTensor.createTensor(environment, input, shape, model.inputType)
        }
        tensor.use {
            val inputs = mapOf(model.input to tensor)
            if (index == 0) timing?.onFirstNativeRun?.invoke()
            val started = timing?.let { SystemClock.elapsedRealtimeNanos() }
            val result = try {
                session.run(inputs, options)
            } finally {
                if (timing != null && started != null) {
                    val ended = SystemClock.elapsedRealtimeNanos()
                    timing.nativeReturned(ended - started, ended)
                }
            }
            result.use {
                convertOutput(result[0] as OnnxTensor, index)
            }
        }
        timing.measure(SmartLensStage.Composite) {
            drawOutput(tile, region, canvas)
        }
    }

    private fun convertOutput(prediction: OnnxTensor, index: Int) {
        val rgb = timing.measure(SmartLensStage.Output) {
            require(prediction.info.shape.contentEquals(longArrayOf(1, 3, scaled.toLong(), scaled.toLong())))
            requireNotNull(prediction.floatBuffer).also { require(it.remaining() == 3 * outputCount) }
        }
        timing?.compareTensor?.let { compare ->
            compare(index, FloatArray(rgb.remaining()).also { rgb.duplicate().get(it) })
        }
        timing.measure(SmartLensStage.Output) {
            fun channel(value: Float): Int {
                require(value.isFinite())
                return (value.coerceIn(0f, 1f) * 255).roundToInt()
            }
            for (i in 0 until outputCount) {
                val r = channel(rgb[i])
                val g = channel(rgb[i + outputCount])
                val b = channel(rgb[i + 2 * outputCount])
                outputPixels[i] = if (reference == null) Color.rgb(r, g, b) else {
                    val luma = (r * .2126f + g * .7152f + b * .0722f) / 255f
                    val base = referenceLuma(reference, edge, i % scaled, i / scaled, model.scale)
                    val detail = (128f + (luma - base) * 255f).roundToInt().coerceIn(0, 255)
                    Color.rgb(detail, detail, detail)
                }
            }
        }
    }

    private fun drawOutput(tile: SmartLensTile, region: IntRect, canvas: Canvas) {
        val cropLeft = model.halo * model.scale
        val cropWidth = ceil(tile.content.width * model.scale.toDouble() / sample).toInt()
        val cropHeight = ceil(tile.content.height * model.scale.toDouble() / sample).toInt()
        outputBitmap.setPixels(outputPixels, 0, scaled, 0, 0, scaled, scaled)
        val dest = tile.content
        fun x(value: Int) = ((value - region.left) * canvas.width.toDouble() / region.width).roundToInt()
        fun y(value: Int) = ((value - region.top) * canvas.height.toDouble() / region.height).roundToInt()
        canvas.drawBitmap(
            outputBitmap, Rect(cropLeft, cropLeft, cropLeft + cropWidth, cropLeft + cropHeight),
            Rect(x(dest.left), y(dest.top), x(dest.right), y(dest.bottom)), SmartLensFilter,
        )
    }

    override fun close() {
        outputBitmap.recycle()
        inputBitmap.recycle()
    }
}

internal fun referenceLuma(pixels: FloatArray, edge: Int, x: Int, y: Int, scale: Int): Float {
    val sx = ((x + .5f) / scale - .5f).coerceIn(0f, edge - 1f)
    val sy = ((y + .5f) / scale - .5f).coerceIn(0f, edge - 1f)
    val x0 = sx.toInt()
    val y0 = sy.toInt()
    val x1 = minOf(x0 + 1, edge - 1)
    val y1 = minOf(y0 + 1, edge - 1)
    val fx = sx - x0
    val fy = sy - y0
    val top = pixels[y0 * edge + x0] * (1f - fx) + pixels[y0 * edge + x1] * fx
    val bottom = pixels[y1 * edge + x0] * (1f - fx) + pixels[y1 * edge + x1] * fx
    return top * (1f - fy) + bottom * fy
}

private fun featherSmartLens(output: Bitmap, circle: SmartLensCircle, display: Size, area: ViewerRect, bounds: ViewerRect) {
    val sx = area.width * output.width / bounds.width / display.width
    val sy = area.height * output.height / bounds.height / display.height
    val dx = (area.left - bounds.left) * output.width / bounds.width
    val dy = (area.top - bounds.top) * output.height / bounds.height
    val shader = RadialGradient(
        circle.center.x, circle.center.y, circle.radius,
        intArrayOf(Color.WHITE, Color.WHITE, Color.TRANSPARENT), floatArrayOf(0f, 0.86f, 1f), Shader.TileMode.CLAMP,
    )
    shader.setLocalMatrix(Matrix().apply { setScale(sx, sy); postTranslate(dx, dy) })
    Canvas(output).drawPaint(Paint().apply {
        this.shader = shader
        xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
    })
}
