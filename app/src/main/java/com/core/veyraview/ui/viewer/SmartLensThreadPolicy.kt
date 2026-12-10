package com.core.veyraview.ui.viewer

import android.os.PowerManager
import androidx.annotation.RequiresApi

internal val smartLensThreadCandidates = listOf(1, 2, 4, 6)

internal const val SmartLensMinMemoryHeadroom = 256L * 1024 * 1024
private const val ParallelMemoryHeadroom = 512L * 1024 * 1024

internal data class SmartLensResources(
    val lowRam: Boolean,
    val lowMemory: Boolean,
    val availableBytes: Long,
    val thresholdBytes: Long,
    val thermalStatus: Int,
) {
    @get:RequiresApi(29)
    val allowsIdleSession: Boolean
        get() = allowsInference && availableBytes - thresholdBytes >= ParallelMemoryHeadroom &&
            thermalStatus <= PowerManager.THERMAL_STATUS_LIGHT

    @get:RequiresApi(29)
    val allowsInference: Boolean
        get() = smartLensMemoryAllows(lowRam, lowMemory, availableBytes, thresholdBytes) &&
            thermalStatus < PowerManager.THERMAL_STATUS_SEVERE
}

@RequiresApi(29)
internal fun selectSmartLensIntraOpThreads(
    availableProcessors: Int,
    resources: SmartLensResources,
    benchmarkThreads: Int? = null,
): Int? {
    if (!resources.allowsInference) return null
    val processors = availableProcessors.coerceAtLeast(1)
    val benchmark = benchmarkThreads?.takeIf { it in smartLensThreadCandidates && it <= processors }
    if (resources.availableBytes - resources.thresholdBytes < ParallelMemoryHeadroom ||
        resources.thermalStatus != PowerManager.THERMAL_STATUS_NONE &&
        resources.thermalStatus != PowerManager.THERMAL_STATUS_LIGHT
    ) return 1
    if (benchmark != null) return benchmark

    return 1
}
