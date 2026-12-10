package com.core.veyraview.ui.viewer

import android.content.Context
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.util.zip.ZipInputStream
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val MaxArchiveBytes = MaxModelBytes + 1024 * 1024

internal fun spatialModelInstallName(algorithm: EnhancementAlgorithm): String = when (algorithm) {
    EnhancementAlgorithm.HdrNet -> "hdrnet"
    EnhancementAlgorithm.SvdLut -> "svdlut"
    else -> error("Expected a spatial model")
}

internal suspend fun installSpatialModel(context: Context, algorithm: EnhancementAlgorithm, source: String) =
    withContext(Dispatchers.IO) {
        val installName = spatialModelInstallName(algorithm)
        val root = File(context.filesDir, ModelFolder)
        check(root.mkdirs() || root.isDirectory)
        val workspace = File.createTempFile("spatial-model-", ".partial", context.cacheDir)
        val staging = File(workspace.path + ".files")
        try {
            check(staging.mkdir())
            workspace.outputStream().use { downloadSpatialArchive(httpsModelUri(source), it) }
            workspace.inputStream().buffered().use { unpackSpatialModel(it, staging, algorithm) }

            viewerInferenceLock.withLock {
                val target = File(root, installName)
                if (!target.isDirectory) {
                    SpatialModel(staging, algorithm).use { /* Validate the graph before it becomes visible. */ }
                    currentCoroutineContext().ensureActive()
                    check(staging.renameTo(target)) { "Could not install the spatial model" }
                }
            }
        } finally {
            staging.deleteRecursively()
            workspace.delete()
        }
    }

private fun httpsModelUri(value: String): URI = URI(value.trim()).also {
    require(it.scheme.equals("https", ignoreCase = true) && it.host != null && it.userInfo == null && it.fragment == null)
}

private suspend fun downloadSpatialArchive(source: URI, output: OutputStream) {
    var uri = source
    repeat(6) {
        currentCoroutineContext().ensureActive()
        val connection = uri.toURL().openConnection() as HttpsURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            when (connection.responseCode) {
                200 -> {
                    check(connection.contentLengthLong in -1..MaxArchiveBytes)
                    connection.inputStream.use { copyModelBytes(it, output, MaxArchiveBytes) }
                    return
                }
                301, 302, 303, 307, 308 -> {
                    val location = checkNotNull(connection.getHeaderField("Location"))
                    uri = httpsModelUri(uri.resolve(location).toString())
                }
                else -> error("Model download failed with HTTP ${connection.responseCode}")
            }
        } finally {
            connection.disconnect()
        }
    }
    error("Too many model download redirects")
}

internal suspend fun unpackSpatialModel(input: InputStream, directory: File, algorithm: EnhancementAlgorithm) {
    val expected = mutableMapOf("${spatialModelInstallName(algorithm)}.onnx" to MaxModelBytes)
    if (algorithm == EnhancementAlgorithm.HdrNet) expected["hdrnet-guide.f32"] = HdrGuideFloats * 4L
    ZipInputStream(input).use { zip ->
        while (true) {
            val entry = zip.nextEntry ?: break
            val limit = checkNotNull(expected.remove(entry.name)) { "Unexpected file in the model archive" }
            check(!entry.isDirectory && entry.size in -1..limit)
            File(directory, entry.name).outputStream().use { copyModelBytes(zip, it, limit) }
            zip.closeEntry()
        }
    }
    check(expected.isEmpty()) { "Missing files in the model archive" }
}

private suspend fun copyModelBytes(input: InputStream, output: OutputStream, limit: Long) {
    var total = 0L
    val buffer = ByteArray(16 * 1024)
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = input.read(buffer)
        if (read == -1) break
        total += read
        check(total <= limit) { "Model file exceeds the size limit" }
        output.write(buffer, 0, read)
    }
    check(total > 0) { "Empty model file" }
}
