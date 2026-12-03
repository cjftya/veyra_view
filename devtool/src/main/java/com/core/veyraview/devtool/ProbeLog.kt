package com.core.veyraview.devtool

import android.os.Debug
import android.os.Handler
import android.util.Log
import android.view.FrameMetrics
import android.view.Window

internal object ProbeLog {
    const val TAG = "VeyraGpuPoc"

    fun memory(checkpoint: String, imageBytes: Int, active: Int, peak: Int, decodes: Int) {
        val memory = Debug.MemoryInfo()
        Debug.getMemoryInfo(memory)
        val runtime = Runtime.getRuntime()
        Log.i(
            TAG,
            "memory point=$checkpoint javaUsedKiB=${(runtime.totalMemory() - runtime.freeMemory()) / 1024} " +
                "nativeAllocatedKiB=${Debug.getNativeHeapAllocatedSize() / 1024} pssKiB=${memory.totalPss} " +
                "graphicsSummaryKiB=${memory.getMemoryStat("summary.graphics") ?: "unavailable"} " +
                "displayedBitmapBytes=$imageBytes activeDecodes=$active peakDecodes=$peak " +
                "decodeCalls=$decodes bitmapCacheBytes=0",
        )
    }
}

internal class WindowFrames(private val window: Window, private val handler: Handler) {
    private var count = 0
    private var slow = 0
    private var droppedReports = 0
    private var maxNs = 0L
    private val listener = Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
        val total = metrics.getMetric(FrameMetrics.TOTAL_DURATION)
        val deadline = metrics.getMetric(FrameMetrics.DEADLINE)
        count++
        if (deadline > 0 && total > deadline) slow++
        maxNs = maxOf(maxNs, total)
        droppedReports += dropped
    }

    fun start() = window.addOnFrameMetricsAvailableListener(listener, handler)
    fun stop() = window.removeOnFrameMetricsAvailableListener(listener)

    fun take(): String {
        val snapshot = "uiFrames=$count lateUiFrames=$slow maxUiMs=${maxNs / 1_000_000.0} " +
            "droppedMetricReports=$droppedReports"
        count = 0
        slow = 0
        droppedReports = 0
        maxNs = 0
        return snapshot
    }
}
