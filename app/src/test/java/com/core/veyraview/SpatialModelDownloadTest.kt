package com.core.veyraview

import com.core.veyraview.ui.viewer.EnhancementAlgorithm
import com.core.veyraview.ui.viewer.HdrGuideFloats
import com.core.veyraview.ui.viewer.unpackSpatialModel
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpatialModelDownloadTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun hdrPackageExtractsBothFiles() {
        val directory = temporary.newFolder()
        val onnx = byteArrayOf(1, 2, 3)
        val guide = ByteArray(HdrGuideFloats * Float.SIZE_BYTES)
        runBlocking {
            unpackSpatialModel(archive("hdrnet.onnx" to onnx, "hdrnet-guide.f32" to guide), directory, EnhancementAlgorithm.HdrNet)
        }
        assertArrayEquals(onnx, File(directory, "hdrnet.onnx").readBytes())
        assertArrayEquals(guide, File(directory, "hdrnet-guide.f32").readBytes())
    }

    @Test
    fun hdrPackageMustIncludeGuide() {
        val directory = temporary.newFolder()
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                unpackSpatialModel(archive("hdrnet.onnx" to byteArrayOf(1)), directory, EnhancementAlgorithm.HdrNet)
            }
        }
    }

    @Test
    fun archiveCannotWriteOutsideStagingDirectory() {
        val directory = temporary.newFolder()
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                unpackSpatialModel(archive("../svdlut.onnx" to byteArrayOf(1)), directory, EnhancementAlgorithm.SvdLut)
            }
        }
        assertFalse(File(directory.parentFile, "svdlut.onnx").exists())
    }

    private fun archive(vararg entries: Pair<String, ByteArray>): ByteArrayInputStream {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return ByteArrayInputStream(bytes.toByteArray())
    }
}
