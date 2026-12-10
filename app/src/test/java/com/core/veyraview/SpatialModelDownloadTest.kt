package com.core.veyraview

import com.core.veyraview.ui.viewer.HdrGuideFloats
import com.core.veyraview.ui.viewer.unpackSpatialModels
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpatialModelDownloadTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun releaseArchiveExtractsOnlyTheThreeModelAssets() {
        val directory = temporary.newFolder()
        val hdr = byteArrayOf(1, 2, 3)
        val svd = byteArrayOf(4, 5, 6)
        val guide = ByteArray(HdrGuideFloats * Float.SIZE_BYTES)
        val release = archive(
            "assets/private_test_models/hdrnet.onnx" to hdr,
            "assets/private_test_models/hdrnet-guide.f32" to guide,
            "assets/private_test_models/svdlut.onnx" to svd,
            "AndroidManifest.xml" to byteArrayOf(7),
            "../svdlut.onnx" to byteArrayOf(8),
        )
        runBlocking { unpackSpatialModels(release, directory) }
        assertEquals(setOf("hdrnet.onnx", "hdrnet-guide.f32", "svdlut.onnx"), directory.list()!!.toSet())
        assertArrayEquals(hdr, File(directory, "hdrnet.onnx").readBytes())
        assertArrayEquals(guide, File(directory, "hdrnet-guide.f32").readBytes())
        assertArrayEquals(svd, File(directory, "svdlut.onnx").readBytes())
    }

    @Test
    fun releaseArchiveMustIncludeGuide() {
        val release = archive("assets/private_test_models/hdrnet.onnx" to byteArrayOf(1))
        assertThrows(IllegalStateException::class.java) {
            runBlocking { unpackSpatialModels(release, temporary.newFolder()) }
        }
    }

    @Test
    fun archiveRejectsOversizedGuide() {
        val release = archive(
            "assets/private_test_models/hdrnet.onnx" to byteArrayOf(1),
            "assets/private_test_models/hdrnet-guide.f32" to ByteArray(HdrGuideFloats * Float.SIZE_BYTES + 1),
        )
        assertThrows(IllegalStateException::class.java) {
            runBlocking { unpackSpatialModels(release, temporary.newFolder()) }
        }
    }

    private fun archive(vararg entries: Pair<String, ByteArray>): File =
        temporary.newFile("test-release.apk").also { archive ->
            ZipOutputStream(archive.outputStream()).use { zip ->
                for ((name, data) in entries) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(data)
                    zip.closeEntry()
                }
            }
        }
}
