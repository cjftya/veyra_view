package com.core.veyraview.ui.viewer

import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLong

internal enum class QualityEnhancementStage { OpenSource, ModelPreparation, SessionCreation, SessionClose, Decode, Input, Output, Composite }

internal class QualityEnhancementMeasurement(
    val requestedThreads: Int?,
    val onFirstNativeRun: (() -> Unit)? = null,
    val compareTensor: ((tileIndex: Int, rgb: FloatArray) -> Unit)? = null,
    val requestedBackend: QualityEnhancementBackend = QualityEnhancementBackend.Cpu,
    val reuseSession: Boolean = false,
    val profile: Boolean = false,
    val allowFallback: Boolean = false,
) {
    var backend = QualityEnhancementBackend.Cpu
    var availableProviders = ""
    var reusedSession = false
    var profilePath: String? = null
    var fallbackReason: String? = null
    var intraOpThreads = 0
    var plan: QualityEnhancementPlan? = null
    var totalNanos = 0L
    val stageNanos = LongArray(QualityEnhancementStage.entries.size)
    val tileRunNanos = ArrayList<Long>()

    private val terminateRequestedNanos = AtomicLong()
    var cancellationNanos: Long? = null
        private set

    fun markCancellationRequested() {
        terminateRequestedNanos.compareAndSet(0L, SystemClock.elapsedRealtimeNanos())
    }

    fun nativeReturned(elapsedNanos: Long, endedNanos: Long) {
        tileRunNanos.add(elapsedNanos)
        val requested = terminateRequestedNanos.get()
        if (requested in 1..endedNanos) cancellationNanos = endedNanos - requested
    }
}

internal inline fun <T> QualityEnhancementMeasurement?.measure(stage: QualityEnhancementStage, block: () -> T): T {
    if (this == null) return block()
    val start = SystemClock.elapsedRealtimeNanos()
    try {
        return block()
    } finally {
        stageNanos[stage.ordinal] += SystemClock.elapsedRealtimeNanos() - start
    }
}
