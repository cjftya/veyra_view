package com.core.veyraview.ui.viewer

import android.content.Context
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import javax.net.ssl.HttpsURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal const val DownloadedSpatialModelFolder = "download-v103"
private const val ModelArchiveBytes = 53_167_188L
private const val ModelArchiveSha256 = "b725d6e8d3074998d910e6edca4f357a9dd975572fe90d8f63a99057b59c51e6"
private const val ModelArchiveUrl = "https://github.com/cjftya/veyra_view/releases/download/" +
    "v1.0.3-hdr-photo-test/Veyra_View_HDR_Photo_Debug.apk"
private const val AssetFolder = "assets/private_test_models"

internal fun spatialModelInstallName(algorithm: EnhancementAlgorithm): String = when (algorithm) {
    EnhancementAlgorithm.HdrNet -> "hdrnet"
    EnhancementAlgorithm.SvdLut -> "svdlut"
    else -> error("Expected a spatial model")
}

internal suspend fun downloadSpatialModels(context: Context) = withContext(Dispatchers.IO) {
    val root = File(context.filesDir, ModelFolder)
    check(root.mkdirs() || root.isDirectory)
    val target = File(root, DownloadedSpatialModelFolder)
    if (target.isDirectory) return@withContext
    val archive = File.createTempFile("spatial-model-", ".partial", context.cacheDir)
    val staging = File(archive.path + ".files")
    try {
        check(staging.mkdir())
        archive.outputStream().use { downloadSpatialArchive(httpsModelUri(ModelArchiveUrl), it) }
        verifyModelArchive(archive)
        unpackSpatialModels(archive, staging)
        viewerInferenceLock.withLock {
            if (!target.isDirectory) {
                SpatialModel(staging, EnhancementAlgorithm.HdrNet).use { }
                SpatialModel(staging, EnhancementAlgorithm.SvdLut).use { }
                currentCoroutineContext().ensureActive()
                check(staging.renameTo(target)) { "Could not install the spatial models" }
            }
        }
    } finally {
        staging.deleteRecursively()
        archive.delete()
    }
}

private suspend fun verifyModelArchive(archive: File) {
    check(archive.length() == ModelArchiveBytes)
    val digest = MessageDigest.getInstance("SHA-256")
    DigestInputStream(archive.inputStream(), digest).use { input ->
        copyModelBytes(input, null, ModelArchiveBytes)
    }
    val checksum = digest.digest().joinToString("") { "%02x".format(it) }
    check(checksum == ModelArchiveSha256) { "Invalid model archive checksum" }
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
                    check(connection.contentLengthLong in -1..ModelArchiveBytes)
                    connection.inputStream.use { copyModelBytes(it, output, ModelArchiveBytes) }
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

internal suspend fun unpackSpatialModels(archive: File, directory: File) {
    val required = mapOf(
        "hdrnet.onnx" to MaxModelBytes,
        "hdrnet-guide.f32" to HdrGuideFloats * 4L,
        "svdlut.onnx" to MaxModelBytes,
    )
    ZipFile(archive).use { zip ->
        for ((name, limit) in required) {
            val entry = checkNotNull(zip.getEntry("$AssetFolder/$name")) { "Missing model asset: $name" }
            check(!entry.isDirectory && entry.size in 1..limit)
            zip.getInputStream(entry).use { input ->
                File(directory, name).outputStream().use { copyModelBytes(input, it, limit) }
            }
        }
    }
}

private suspend fun copyModelBytes(input: InputStream, output: OutputStream?, limit: Long) {
    var total = 0L
    val buffer = ByteArray(16 * 1024)
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = input.read(buffer)
        if (read == -1) break
        total += read
        check(total <= limit) { "Model file exceeds the size limit" }
        output?.write(buffer, 0, read)
    }
    check(total > 0) { "Empty model file" }
}
