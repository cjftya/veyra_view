package com.core.veyraview.ui.viewer

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.FrameMetrics
import android.view.Window
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalView
import com.core.veyraview.BuildConfig
import kotlinx.coroutines.delay

private const val MetricsTag = "ViewerEnhancement"

internal fun viewerEnhancementMetric(name: String, value: Long) {
    if (BuildConfig.DEBUG) Log.d(MetricsTag, "$name=$value")
}

internal fun viewerEnhancementFailure(error: Throwable) {
    if (BuildConfig.DEBUG) Log.w(MetricsTag, "Enhancement failed", error)
}

internal inline fun <T> measureEnhancement(name: String, block: () -> T): T {
    if (!BuildConfig.DEBUG) return block()
    val start = SystemClock.elapsedRealtimeNanos()
    return try {
        block()
    } finally {
        viewerEnhancementMetric("${name}_us", (SystemClock.elapsedRealtimeNanos() - start) / 1000)
    }
}

@Composable
internal fun ViewerEnhancementMetrics(video: ViewerVideoState?, mode: String) {
    if (!BuildConfig.DEBUG) return
    val window = LocalView.current.context.activity()?.window
    DisposableEffect(window, mode) {
        var count = 0
        var gpuFrames = 0
        var maxTotal = 0L
        var maxGpu = 0L
        var totalTime = 0L
        var gpuTime = 0L
        val listener = Window.OnFrameMetricsAvailableListener { _, frame, _ ->
            val total = frame.getMetric(FrameMetrics.TOTAL_DURATION)
            if (total < 0L) return@OnFrameMetricsAvailableListener
            count++
            totalTime += total
            maxTotal = maxOf(maxTotal, total)
            if (Build.VERSION.SDK_INT >= 31) {
                val gpu = frame.getMetric(FrameMetrics.GPU_DURATION)
                if (gpu >= 0L) {
                    gpuFrames++
                    gpuTime += gpu
                    maxGpu = maxOf(maxGpu, gpu)
                }
            }
            if (count == 120) {
                val runtime = Runtime.getRuntime()
                Log.d(
                    MetricsTag,
                    "mode=$mode ui_avg_us=${totalTime / count / 1000} ui_max_us=${maxTotal / 1000} " +
                        "gpu_samples=$gpuFrames gpu_avg_us=${gpuTime / gpuFrames.coerceAtLeast(1) / 1000} " +
                        "gpu_max_us=${maxGpu / 1000} java_bytes=${runtime.totalMemory() - runtime.freeMemory()} " +
                        "native_bytes=${Debug.getNativeHeapAllocatedSize()}",
                )
                count = 0
                gpuFrames = 0
                totalTime = 0
                gpuTime = 0
                maxTotal = 0
                maxGpu = 0
            }
        }
        window?.addOnFrameMetricsAvailableListener(listener, Handler(Looper.getMainLooper()))
        onDispose { window?.removeOnFrameMetricsAvailableListener(listener) }
    }
    LaunchedEffect(video, video?.advancing, mode) {
        if (video?.advancing != true) return@LaunchedEffect
        var before = video.frameCounts()
        var started = SystemClock.elapsedRealtime()
        while (true) {
            delay(2_000)
            val now = SystemClock.elapsedRealtime()
            val after = video.frameCounts()
            val previous = before
            if (previous != null && after != null && after.first >= previous.first && after.second >= previous.second) {
                val displayed = after.first - previous.first
                Log.d(
                    MetricsTag,
                    "mode=$mode video_fps=${displayed * 1000f / (now - started)} " +
                        "rendered=$displayed dropped=${after.second - previous.second} interval_ms=${now - started}",
                )
            }
            before = after
            started = now
        }
    }
}

private tailrec fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}
