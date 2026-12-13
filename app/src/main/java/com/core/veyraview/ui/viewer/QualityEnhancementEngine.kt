package com.core.veyraview.ui.viewer

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.os.PowerManager
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.IntRect
import com.core.veyraview.BuildConfig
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

internal sealed interface QualityEnhancementStatus {
    data object Idle : QualityEnhancementStatus
    data object Preparing : QualityEnhancementStatus
    data object Loading : QualityEnhancementStatus
    data class Running(val done: Int, val total: Int) : QualityEnhancementStatus
    data object Compositing : QualityEnhancementStatus
    data object Completed : QualityEnhancementStatus
    data object Cancelled : QualityEnhancementStatus
    data object Failed : QualityEnhancementStatus
    data object Constrained : QualityEnhancementStatus
}

internal data class QualityEnhancementResult(val bitmap: Bitmap)
internal class QualityEnhancementResourcesUnavailable : Exception()

private val qualityEnhancementDispatcher = Dispatchers.IO.limitedParallelism(1)

@RequiresApi(33)
internal suspend fun runQualityEnhancement(
    context: Context,
    model: QualityEnhancementModel,
    display: Size,
    openSource: () -> QualityEnhancementSource,
    progress: suspend (QualityEnhancementStatus) -> Unit,
    measurement: QualityEnhancementMeasurement? = null,
    preferAccelerator: Boolean = false,
    publish: (QualityEnhancementResult) -> Boolean,
) = withContext(qualityEnhancementDispatcher) {
    val timing = if (BuildConfig.DEBUG) measurement else null
    val started = timing?.let { SystemClock.elapsedRealtimeNanos() }
    try {
        viewerInferenceLock.withLock {
            val coroutine = currentCoroutineContext()
            val resources = try {
                checkQualityEnhancementResources(context)
            } catch (error: QualityEnhancementResourcesUnavailable) {
                releaseQualityEnhancementInference()
                throw error
            }
            val threads = selectQualityEnhancementIntraOpThreads(
                Runtime.getRuntime().availableProcessors(), resources, timing?.requestedThreads,
            ) ?: throw QualityEnhancementResourcesUnavailable()
            timing?.intraOpThreads = threads
            releaseAdaptiveLutSession()
            progress(QualityEnhancementStatus.Preparing)
            timing.measure(QualityEnhancementStage.OpenSource, openSource).use { source ->
                val plan = qualityEnhancementPlan(source.width, source.height, display, model.edge, model.halo, model.scale)
                timing?.plan = plan
                progress(QualityEnhancementStatus.Loading)
                val output = Bitmap.createBitmap(plan.output.width.toInt(), plan.output.height.toInt(), Bitmap.Config.ARGB_8888)
                var published = false
                try {
                    withQualityEnhancementInference(context, model, threads, timing, preferAccelerator) { environment, session ->
                        output.eraseColor(Color.TRANSPARENT)
                        withQualityEnhancementRunOptions(timing) { options ->
                            val canvas = Canvas(output)
                            QualityEnhancementTiles(source, model, plan, environment, session, timing).use { painter ->
                                progress(QualityEnhancementStatus.Running(0, plan.tiles.size))
                                plan.tiles.forEachIndexed { index, tile ->
                                    coroutine.ensureActive()
                                    checkQualityEnhancementResources(context)
                                    painter.draw(tile, canvas, options, index)
                                    progress(QualityEnhancementStatus.Running(index + 1, plan.tiles.size))
                                }
                            }
                        }
                    }
                    progress(QualityEnhancementStatus.Compositing)
                    coroutine.ensureActive()
                    withContext(Dispatchers.Main.immediate) {
                        published = publish(QualityEnhancementResult(output))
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
internal fun checkQualityEnhancementResources(context: Context): QualityEnhancementResources =
    qualityEnhancementResources(context).also { if (!it.allowsInference) throw QualityEnhancementResourcesUnavailable() }

@RequiresApi(33)
internal fun qualityEnhancementResources(context: Context): QualityEnhancementResources {
    val activity = context.getSystemService(ActivityManager::class.java)
    val memory = ActivityManager.MemoryInfo().also(activity::getMemoryInfo)
    val thermal = context.getSystemService(PowerManager::class.java).currentThermalStatus
    return QualityEnhancementResources(activity.isLowRamDevice, memory.lowMemory, memory.availMem, memory.threshold, thermal)
}

private suspend fun withQualityEnhancementRunOptions(
    timing: QualityEnhancementMeasurement?,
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
private class QualityEnhancementTiles(
    private val source: QualityEnhancementSource,
    private val model: QualityEnhancementModel,
    private val plan: QualityEnhancementPlan,
    private val environment: OrtEnvironment,
    private val session: OrtSession,
    private val timing: QualityEnhancementMeasurement?,
) : AutoCloseable {
    private val sample = plan.sample
    private val edge = model.edge
    private val scaled = edge * model.scale
    private val inputCount = edge * edge
    private val outputCount = scaled * scaled
    private val input = ByteBuffer.allocateDirect(3 * inputCount * Float.SIZE_BYTES)
        .order(ByteOrder.nativeOrder())
    private val inputPixels = IntArray(inputCount)
    private val outputPixels = IntArray(outputCount)
    private val inputBitmap = Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
    private val outputBitmap = try {
        Bitmap.createBitmap(scaled, scaled, Bitmap.Config.ARGB_8888)
    } catch (failure: Throwable) {
        inputBitmap.recycle()
        throw failure
    }
    private val inputCanvas = Canvas(inputBitmap)

    fun draw(tile: QualityEnhancementTile, canvas: Canvas, options: OrtSession.RunOptions, index: Int) {
        val valid = IntRect(
            maxOf(tile.inputLeft, 0), maxOf(tile.inputTop, 0),
            minOf(tile.inputLeft + edge * sample, source.width),
            minOf(tile.inputTop + edge * sample, source.height),
        )
        val left = ((valid.left - tile.inputLeft) / sample).coerceIn(0, edge - 1)
        val top = ((valid.top - tile.inputTop) / sample).coerceIn(0, edge - 1)
        val right = (left + ceil(valid.width.toDouble() / sample).toInt()).coerceIn(left + 1, edge)
        val bottom = (top + ceil(valid.height.toDouble() / sample).toInt()).coerceIn(top + 1, edge)
        timing.measure(QualityEnhancementStage.Decode) {
            inputBitmap.eraseColor(Color.TRANSPARENT)
            source.read(valid, sample, inputCanvas, RectF(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()))
        }
        fun mirror(value: Int, start: Int, end: Int): Int {
            val width = end - start
            val reflected = Math.floorMod(value - start, 2 * width)
            return start + minOf(reflected, 2 * width - 1 - reflected)
        }
        val tensor = timing.measure(QualityEnhancementStage.Input) {
            inputBitmap.getPixels(inputPixels, 0, edge, 0, 0, edge, edge)
            input.clear()
            for (shift in 16 downTo 0 step 8) {
                for (y in 0 until edge) for (x in 0 until edge) {
                    val pixel = inputPixels[mirror(y, top, bottom) * edge + mirror(x, left, right)]
                    val value = ((pixel ushr shift) and 255) / 255f
                    input.putFloat(value)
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
        timing.measure(QualityEnhancementStage.Composite) {
            drawOutput(tile, canvas)
        }
    }

    private fun convertOutput(prediction: OnnxTensor, index: Int) {
        val rgb = timing.measure(QualityEnhancementStage.Output) {
            require(prediction.info.shape.contentEquals(longArrayOf(1, 3, scaled.toLong(), scaled.toLong())))
            requireNotNull(prediction.floatBuffer).also { require(it.remaining() == 3 * outputCount) }
        }
        timing?.compareTensor?.let { compare ->
            compare(index, FloatArray(rgb.remaining()).also { rgb.duplicate().get(it) })
        }
        timing.measure(QualityEnhancementStage.Output) {
            fun channel(value: Float): Int {
                require(value.isFinite())
                return (value.coerceIn(0f, 1f) * 255).roundToInt()
            }
            for (i in 0 until outputCount) {
                val r = channel(rgb[i])
                val g = channel(rgb[i + outputCount])
                val b = channel(rgb[i + 2 * outputCount])
                outputPixels[i] = Color.rgb(r, g, b)
            }
        }
    }

    private fun drawOutput(tile: QualityEnhancementTile, canvas: Canvas) {
        val core = tile.content
        val overlap = plan.overlap * sample
        val right = minOf(core.right + overlap, source.width)
        val bottom = minOf(core.bottom + overlap, source.height)
        val start = model.halo * model.scale
        val width = ceil((right - core.left) * model.scale.toDouble() / sample).toInt()
        val height = ceil((bottom - core.top) * model.scale.toDouble() / sample).toInt()
        val ramp = plan.overlap * model.scale
        // The preceding column and row already cover these overlap pixels.
        if (core.left > 0 || core.top > 0) {
            for (y in 0 until height) {
                val vertical = if (core.top > 0) ((y + .5f) / ramp).coerceAtMost(1f) else 1f
                for (x in 0 until width) {
                    val horizontal = if (core.left > 0) ((x + .5f) / ramp).coerceAtMost(1f) else 1f
                    val index = (start + y) * scaled + start + x
                    val alpha = (255f * horizontal * vertical).roundToInt()
                    outputPixels[index] = (outputPixels[index] and 0x00ffffff) or (alpha shl 24)
                }
            }
        }
        outputBitmap.setPixels(outputPixels, 0, scaled, 0, 0, scaled, scaled)
        val sx = canvas.width.toFloat() / source.width
        val sy = canvas.height.toFloat() / source.height
        canvas.drawBitmap(
            outputBitmap, Rect(start, start, start + width, start + height),
            RectF(core.left * sx, core.top * sy, right * sx, bottom * sy), QualityEnhancementFilter,
        )
    }

    override fun close() {
        outputBitmap.recycle()
        inputBitmap.recycle()
    }
}
