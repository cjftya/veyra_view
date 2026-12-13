package com.core.veyraview

import com.core.veyraview.ui.viewer.EnhancementAlgorithm
import com.core.veyraview.ui.viewer.deleteRetiredEnhancementFiles
import com.core.veyraview.ui.viewer.restoreEnhancementAlgorithm
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ViewerEnhancementSettingsTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun restoresRetainedNamesAndUsesAdaptiveLutForRetiredSelections() {
        assertEquals(5, EnhancementAlgorithm.entries.size)
        for (algorithm in EnhancementAlgorithm.entries) {
            assertEquals(algorithm, restoreEnhancementAlgorithm(algorithm.name))
        }
        for (saved in listOf(null, "HdrNet", "SvdLut", 5, 6)) {
            assertEquals(EnhancementAlgorithm.AdaptiveLut, restoreEnhancementAlgorithm(saved))
        }
    }

    @Test
    fun removesHistoricalInstallsAndInterruptedDownloadsWithoutTouchingOtherFiles() {
        val files = temporaryFolder.newFolder("files")
        val cache = temporaryFolder.newFolder("cache")
        val retired = listOf(
            File(files, "spatial_enhancement/hdrnet.onnx"),
            File(files, "spatial_enhancement/hdrnet/hdrnet-guide.f32"),
            File(files, "spatial_enhancement/svdlut/svdlut.onnx"),
            File(files, "spatial_enhancement/download-v103/svdlut.onnx"),
            File(cache, "spatial-model-120.partial"),
            File(cache, "spatial-model-121.partial.files/hdrnet.onnx"),
        )
        val kept = listOf(
            File(files, "quality_enhancement/fast.onnx"),
            File(files, "photo.jpg"),
            File(cache, "spatial-model-thumbnail.partial"),
            File(cache, "thumbnail.jpg"),
        )
        for (file in retired + kept) {
            file.parentFile!!.mkdirs()
            file.writeText("fixture")
        }

        repeat(2) { deleteRetiredEnhancementFiles(files, cache) }

        for (file in retired) assertFalse(file.path, file.exists())
        for (file in kept) assertTrue(file.path, file.isFile)
    }
}
