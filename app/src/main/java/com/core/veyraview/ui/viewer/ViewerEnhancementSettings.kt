package com.core.veyraview.ui.viewer

import android.content.Context
import java.io.File

private const val ViewerPreferences = "viewer_adjustments"
private const val AlgorithmKey = "enhancement_algorithm"
private val retiredDownload = Regex("""spatial-model-\d+\.partial(?:\.files)?""")

internal fun loadViewerAdjustmentState(context: Context): ViewerAdjustmentState {
    val preferences = context.getSharedPreferences(ViewerPreferences, Context.MODE_PRIVATE)
    val saved = preferences.all[AlgorithmKey]
    val algorithm = restoreEnhancementAlgorithm(saved)
    if (saved != null && saved != algorithm.name) {
        preferences.edit().putString(AlgorithmKey, algorithm.name).apply()
    }
    return ViewerAdjustmentState(algorithm) { selected ->
        preferences.edit().putString(AlgorithmKey, selected.name).apply()
    }
}

internal fun restoreEnhancementAlgorithm(saved: Any?): EnhancementAlgorithm =
    EnhancementAlgorithm.entries.firstOrNull { it.name == saved } ?: EnhancementAlgorithm.AdaptiveLut

internal fun deleteRetiredEnhancementFiles(filesDir: File, cacheDir: File) {
    // The historical manual installer and both downloaders used this dedicated directory.
    File(filesDir, "spatial_enhancement").deleteRecursively()
    // Interrupted downloads can leave the APK or its staging directory behind.
    cacheDir.listFiles { file -> retiredDownload.matches(file.name) }
        ?.forEach { it.deleteRecursively() }
}
