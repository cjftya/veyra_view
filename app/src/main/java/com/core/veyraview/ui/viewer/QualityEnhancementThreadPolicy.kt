package com.core.veyraview.ui.viewer

import android.os.PowerManager
import androidx.annotation.RequiresApi

internal val qualityEnhancementThreadCandidates = listOf(1, 2, 4, 6)

internal const val QualityEnhancementMinMemoryHeadroom = 256L * 1024 * 1024
private const val ParallelMemoryHeadroom = 512L * 1024 * 1024

internal data class QualityEnhancementResources(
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
        get() = qualityEnhancementMemoryAllows(lowRam, lowMemory, availableBytes, thresholdBytes) &&
            thermalStatus < PowerManager.THERMAL_STATUS_SEVERE
}

@RequiresApi(29)
internal fun selectQualityEnhancementIntraOpThreads(
    availableProcessors: Int,
    resources: QualityEnhancementResources,
    benchmarkThreads: Int? = null,
): Int? {
    if (!resources.allowsInference) return null
    val processors = availableProcessors.coerceAtLeast(1)
    val benchmark = benchmarkThreads?.takeIf { it in qualityEnhancementThreadCandidates && it <= processors }
    if (resources.availableBytes - resources.thresholdBytes < ParallelMemoryHeadroom ||
        resources.thermalStatus != PowerManager.THERMAL_STATUS_NONE &&
        resources.thermalStatus != PowerManager.THERMAL_STATUS_LIGHT
    ) return 1
    if (benchmark != null) return benchmark

    return 1
}
