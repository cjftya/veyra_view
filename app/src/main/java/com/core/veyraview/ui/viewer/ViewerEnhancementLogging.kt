package com.core.veyraview.ui.viewer

import android.os.SystemClock
import android.util.Log
import com.core.veyraview.BuildConfig

internal const val ViewerEnhancementTag = "ViewerEnhancement"

internal fun viewerEnhancementMetric(name: String, value: Long) {
    if (BuildConfig.DEBUG) Log.d(ViewerEnhancementTag, "$name=$value")
}

internal fun viewerEnhancementFailure(error: Throwable) {
    if (BuildConfig.DEBUG) Log.w(ViewerEnhancementTag, "Enhancement failed", error)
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
