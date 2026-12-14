package com.core.veyraview.ui.viewer

import ai.onnxruntime.OnnxJavaType
import android.content.Context
import com.core.veyraview.BuildConfig
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Properties
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class QualityEnhancementModel(
    val edge: Int,
    val halo: Int,
    val scale: Int,
    val input: String,
    val output: String,
    val inputType: OnnxJavaType,
    val outputType: OnnxJavaType,
    val bytes: Long,
    val sha256: String,
    val diagnosticFile: File? = null,
) {
    private val asset = "quality_enhancement/fast.onnx"

    suspend fun copyTo(context: Context, file: File) {
        val source = diagnosticFile
        check(source == null || BuildConfig.DEBUG)
        val input = source?.inputStream() ?: context.assets.open(asset)
        input.use { stream ->
            file.outputStream().use { output ->
                require(verifyModelBytes(stream) { buffer, read -> output.write(buffer, 0, read) })
            }
        }
    }

    suspend fun verifies(file: File): Boolean =
        file.isFile && file.length() == bytes && file.inputStream().use { verifyModelBytes(it) }

    private suspend fun verifyModelBytes(
        input: InputStream,
        consume: (ByteArray, Int) -> Unit = { _, _ -> },
    ): Boolean {
        val coroutine = currentCoroutineContext()
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        var length = 0L
        while (true) {
            coroutine.ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            length += read
            if (length > bytes) return false
            digest.update(buffer, 0, read)
            consume(buffer, read)
        }
        return length == bytes && digest.digest().joinToString("") { "%02x".format(it) } == sha256
    }
}

// Called under viewerInferenceLock. A cancelled or interrupted copy never replaces a verified model.
internal suspend fun prepareQualityEnhancementModel(context: Context, model: QualityEnhancementModel): File {
    File(context.cacheDir, "smart-lens-models").deleteRecursively()
    val directory = File(context.cacheDir, "quality-enhancement-models")
    if (!directory.isDirectory && !directory.mkdir()) throw QualityEnhancementResourcesUnavailable()
    val prefix = if (model.diagnosticFile == null) "quality-enhancement-fast-" else "quality-enhancement-diagnostic-"
    val cached = File(directory, "$prefix${model.sha256}.onnx")
    directory.listFiles()?.forEach { entry ->
        if ((entry.name.startsWith(prefix) && entry != cached && entry.extension == "onnx") ||
            (entry.name.startsWith("quality-enhancement-") && entry.extension == "pending")
        ) entry.delete()
    }
    try {
        if (model.verifies(cached)) return cached
    } catch (_: IOException) {
        // Android can evict a cache file between the size check and open.
    }
    cached.delete()
    val requiredSpace = model.bytes * 2
    if (directory.usableSpace < requiredSpace) {
        directory.listFiles { entry -> entry.name.startsWith("quality-enhancement-") && entry.extension == "onnx" }
            ?.forEach { it.delete() }
        if (directory.usableSpace < requiredSpace) throw QualityEnhancementResourcesUnavailable()
    }
    val temporary = File.createTempFile(prefix, ".pending", directory)
    try {
        model.copyTo(context, temporary)
        currentCoroutineContext().ensureActive()
        if (!temporary.renameTo(cached)) throw IOException("Cannot publish verified Quality Enhancement model")
        return cached
    } finally {
        temporary.delete()
    }
}

// Approval descriptors are shipped with a self-contained ONNX and its license notices.
internal fun readQualityEnhancementModel(context: Context): QualityEnhancementModel? = runCatching {
    val assets = context.assets
    val properties = assets.open("quality_enhancement/fast.properties").use { Properties().apply { load(it) } }
    val bundled = assets.list("quality_enhancement").orEmpty()
    require(listOf("fast.onnx", "fast.LICENSE", "fast.NOTICE").all { it in bundled })
    require(properties.getProperty("revision").isNotBlank())
    require(properties.getProperty("source").startsWith("https://"))
    require(properties.getProperty("opset").toInt() > 0)
    val edge = properties.getProperty("edge").toInt()
    val halo = properties.getProperty("halo").toInt()
    require(edge == 128 && halo in 8..32)
    val bytes = properties.getProperty("bytes").toLong().also { require(it in 1..40_000_000) }
    val hash = properties.getProperty("sha256").also { require(it.matches(Regex("[a-f0-9]{64}"))) }
    fun type(key: String) = OnnxJavaType.valueOf(properties.getProperty(key)).also {
        require(it == OnnxJavaType.FLOAT)
    }
    QualityEnhancementModel(
        edge, halo, 3, properties.getProperty("input"), properties.getProperty("output"),
        type("inputType"), type("outputType"), bytes, hash,
    )
}.getOrNull()
