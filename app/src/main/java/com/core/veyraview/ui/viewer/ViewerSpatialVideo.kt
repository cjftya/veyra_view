package com.core.veyraview.ui.viewer

import android.app.ActivityManager
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

private const val ProbeEdge = 32
private const val BlockEdge = 8

internal class SpatialFrameSignature(pixels: IntArray) {
    private val blocks = IntArray(BlockEdge * BlockEdge * 3)
    private val histogram = pixels.luminanceHistogram()

    init {
        for (index in pixels.indices) {
            val x = (index % ProbeEdge) * BlockEdge / ProbeEdge
            val y = (index / ProbeEdge) * BlockEdge / ProbeEdge
            val offset = (y * BlockEdge + x) * 3
            val rgb = pixels[index]
            blocks[offset] += (rgb ushr 16) and 255
            blocks[offset + 1] += (rgb ushr 8) and 255
            blocks[offset + 2] += rgb and 255
        }
    }

    fun compare(other: SpatialFrameSignature): SpatialFrameChange {
        var sum = 0
        var largest = 0
        for (i in blocks.indices step 3) {
            val difference = abs(blocks[i] - other.blocks[i]) +
                abs(blocks[i + 1] - other.blocks[i + 1]) + abs(blocks[i + 2] - other.blocks[i + 2])
            sum += difference
            largest = maxOf(largest, difference)
        }
        val maxBlock = 3f * 255f * (ProbeEdge / BlockEdge) * (ProbeEdge / BlockEdge)
        return SpatialFrameChange(
            sceneDistance(histogram, other.histogram),
            sum / (maxBlock * BlockEdge * BlockEdge),
            largest / maxBlock,
        )
    }
}

internal data class SpatialFrameChange(val histogram: Float, val mean: Float, val peak: Float) {
    val cut get() = histogram >= 0.65f && mean >= 0.09f || mean >= 0.24f
    val aligned get() = !cut && mean < 0.045f && peak < 0.19f
    val reusable get() = !cut && mean < 0.075f && peak < 0.29f
}

private data class SpatialFrameWork(
    val capturedAt: Long,
    val signature: SpatialFrameSignature,
    val inference: Deferred<Result<SpatialCoefficients>>,
)

@RequiresApi(33)
internal suspend fun analyzeSpatialVideo(
    context: Context,
    video: ViewerVideoState,
    position: VideoAnalysisPosition,
    algorithm: EnhancementAlgorithm,
    window: Window?,
    publish: (Result<EnhancementResult>?) -> Unit,
) = coroutineScope {
    val firstFrame = withTimeoutOrNull(3_000) {
        while (!video.ready || !video.rendered || video.texture?.isAvailable != true ||
            position.timestampBeforeSeek?.let { video.texture?.surfaceTexture?.timestamp == it } == true
        ) {
            delay(16)
        }
        true
    }
    check(firstFrame == true) { "Video frame unavailable" }
    val probe = Bitmap.createBitmap(ProbeEdge, ProbeEdge, Bitmap.Config.ARGB_8888)
    val sample = try {
        Bitmap.createBitmap(SpatialInputSize, SpatialInputSize, Bitmap.Config.ARGB_8888)
    } catch (error: Throwable) {
        probe.recycle()
        throw error
    }
    val probePixels = IntArray(ProbeEdge * ProbeEdge)
    val analysisPixels = IntArray(SpatialInputSize * SpatialInputSize)
    val power = context.getSystemService(PowerManager::class.java)
    val memory = context.getSystemService(ActivityManager::class.java)
    val memoryInfo = ActivityManager.MemoryInfo()
    val demanding = (video.sourceFrameSize?.let { it.width.toLong() * it.height } ?: 0L) > 1920 * 1080L ||
        video.sourceFrameRate >= 50f || Runtime.getRuntime().availableProcessors() < 6
    val baseInterval = if (demanding) 750L else 450L
    var interval = baseInterval
    var nextAnalysis = 0L
    var current: SpatialCoefficients? = null
    var reference: SpatialFrameSignature? = null
    var coefficientTime = 0L
    var lastSignature: SpatialFrameSignature? = null
    var work: SpatialFrameWork? = null
    var lastTimestamp: Long? = null
    var unavailableSince = SystemClock.elapsedRealtime()
    var lastPressureCheck = 0L
    var constrained = false
    var alerted = false
    var probeDelay = if (demanding) 240L else 160L
    var gpuFrames = 0
    var slowGpuFrames = 0
    val frameListener = Window.OnFrameMetricsAvailableListener { _, metrics, _ ->
        val gpu = metrics.getMetric(FrameMetrics.GPU_DURATION)
        val deadline = metrics.getMetric(FrameMetrics.DEADLINE)
        if (gpu >= 0L && deadline > 0L) {
            gpuFrames++
            if (gpu > deadline * 3 / 4) slowGpuFrames++
        }
    }
    video.recentDroppedFrames()
    try {
        window?.addOnFrameMetricsAvailableListener(frameListener, Handler(Looper.getMainLooper()))
        while (true) {
            val now = SystemClock.elapsedRealtime()
            val timestamp = video.texture?.surfaceTexture?.timestamp
            val pending = work
            if (!video.ready || video.scrubbing || timestamp == null ||
                timestamp == lastTimestamp && pending?.inference?.isCompleted != true &&
                (current != null || pending != null || now < nextAnalysis)
            ) {
                delay(if (video.advancing) probeDelay else 80L)
                continue
            }
            if (now - lastPressureCheck >= 900L) {
                lastPressureCheck = now
                memory?.getMemoryInfo(memoryInfo)
                val hot = power?.currentThermalStatus?.let { it >= PowerManager.THERMAL_STATUS_SEVERE } == true
                constrained = hot || memoryInfo.lowMemory
                val drops = video.recentDroppedFrames()
                val gpuBusy = gpuFrames >= 8 && slowGpuFrames * 4 >= gpuFrames
                gpuFrames = 0
                slowGpuFrames = 0
                val overloaded = drops >= 3 || gpuBusy || constrained
                probeDelay = if (overloaded || demanding) 240L else 160L
                interval = if (overloaded) (interval * 2).coerceAtMost(1_800L)
                    else (interval - 100L).coerceAtLeast(baseInterval)
            }
            if (constrained) {
                current = null
                reference = null
                work?.inference?.cancel()
                // Leave the worker registered until it acknowledges cancellation.
                if (!alerted) publish(Result.failure(SpatialVideoConstrained()))
                alerted = true
                nextAnalysis = now + 450L
                if (pending?.inference?.isCompleted == true) work = null
                delay(450)
                continue
            }

            val readStart = SystemClock.elapsedRealtime()
            if (!video.copySample(probe)) {
                delay(probeDelay)
                continue
            }
            lastTimestamp = timestamp
            if (SystemClock.elapsedRealtime() - readStart > 12L) {
                interval = (interval * 2).coerceAtMost(1_800L)
                probeDelay = 240L
            }
            probe.getPixels(probePixels, 0, ProbeEdge, 0, 0, ProbeEdge, ProbeEdge)
            val signature = SpatialFrameSignature(probePixels)
            val cut = lastSignature?.compare(signature)?.cut == true
            lastSignature = signature
            val fromReference = reference?.compare(signature)
            val agedWithMotion = fromReference?.aligned == false && now - coefficientTime > 800L
            if (cut || fromReference?.reusable == false || agedWithMotion) {
                if (current != null) {
                    publish(null)
                    unavailableSince = now
                }
                current = null
                reference = null
                if (cut) nextAnalysis = minOf(nextAnalysis, now + probeDelay)
            }

            if (cut || pending?.signature?.compare(signature)?.reusable == false) pending?.inference?.cancel()
            if (pending?.inference?.isCompleted == true) {
                work = null
                if (!pending.inference.isCancelled) {
                    val result = pending.inference.await()
                    val elapsed = now - pending.capturedAt
                    interval = maxOf(interval, (elapsed * 2).coerceAtMost(1_800L))
                    nextAnalysis = now + interval
                    if (result.isFailure) {
                        publish(Result.failure(checkNotNull(result.exceptionOrNull())))
                        break
                    }
                    if (!cut && (elapsed <= 650L || !video.advancing) &&
                        pending.signature.compare(signature).reusable
                    ) {
                        val previous = current.takeIf { fromReference?.aligned == true }
                        val updated = result.getOrThrow().smoothFrom(previous)
                        val rendered = withContext(Dispatchers.Default) { analysisResult { updated.toResult() } }
                        publish(rendered)
                        if (rendered.isFailure) break
                        current = updated
                        coefficientTime = pending.capturedAt
                        reference = pending.signature
                        alerted = false
                    }
                }
            }

            if (current == null && now - unavailableSince >= 2_500L && !alerted) {
                publish(Result.failure(SpatialVideoConstrained()))
                alerted = true
            }
            if (work == null && now >= nextAnalysis && (video.advancing || current == null) && video.copySample(sample)) {
                nextAnalysis = now + interval
                work = SpatialFrameWork(now, signature, async(Dispatchers.Default) {
                    analysisResult {
                        sample.getPixels(analysisPixels, 0, SpatialInputSize, 0, 0, SpatialInputSize, SpatialInputSize)
                        spatialCoefficients(context, algorithm, analysisPixels)
                    }
                })
            }
            delay(if (video.advancing) probeDelay else 80L)
        }
    } finally {
        window?.removeOnFrameMetricsAvailableListener(frameListener)
        // The native call can take time to finish after cancellation. Join before recycling its input.
        work?.inference?.let { inference ->
            inference.cancel()
            withContext(NonCancellable) { inference.join() }
        }
        sample.recycle()
        probe.recycle()
    }
}
