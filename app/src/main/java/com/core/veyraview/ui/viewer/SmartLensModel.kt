package com.core.veyraview.ui.viewer

import ai.onnxruntime.OnnxJavaType
import android.content.Context
import com.core.veyraview.BuildConfig
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Properties
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal enum class SmartLensMode { Off, Fast, Ultra }

internal data class SmartLensModel(
    val mode: SmartLensMode,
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
    private val asset = "smart_lens/${mode.name.lowercase()}.onnx"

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
internal suspend fun prepareSmartLensModel(context: Context, model: SmartLensModel): File {
    val directory = File(context.cacheDir, "smart-lens-models")
    if (!directory.isDirectory && !directory.mkdir()) throw SmartLensResourcesUnavailable()
    val prefix = if (model.diagnosticFile == null) "smart-lens-${model.mode.name.lowercase()}-" else "smart-lens-diagnostic-"
    val cached = File(directory, "$prefix${model.sha256}.onnx")
    directory.listFiles()?.forEach { entry ->
        if ((entry.name.startsWith(prefix) && entry != cached && entry.extension == "onnx") ||
            (entry.name.startsWith("smart-lens-") && entry.extension == "pending")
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
        directory.listFiles { entry -> entry.name.startsWith("smart-lens-") && entry.extension == "onnx" }
            ?.forEach { it.delete() }
        if (directory.usableSpace < requiredSpace) throw SmartLensResourcesUnavailable()
    }
    val temporary = File.createTempFile(prefix, ".pending", directory)
    try {
        model.copyTo(context, temporary)
        currentCoroutineContext().ensureActive()
        if (!temporary.renameTo(cached)) throw IOException("Cannot publish verified Smart Lens model")
        return cached
    } finally {
        temporary.delete()
    }
}

// Approval descriptors are shipped with a self-contained ONNX and its license notices.
internal fun readSmartLensModels(context: Context): Map<SmartLensMode, SmartLensModel> =
    listOf(SmartLensMode.Fast, SmartLensMode.Ultra).mapNotNull { mode ->
        val name = mode.name.lowercase()
        val assets = context.assets
        val properties = try {
            assets.open("smart_lens/$name.properties").use { Properties().apply { load(it) } }
        } catch (_: FileNotFoundException) {
            return@mapNotNull null
        }
        runCatching {
            val bundled = assets.list("smart_lens").orEmpty()
            require(listOf("$name.onnx", "$name.LICENSE", "$name.NOTICE").all { it in bundled })
            require(properties.getProperty("revision").isNotBlank())
            require(properties.getProperty("source").startsWith("https://"))
            require(properties.getProperty("opset").toInt() > 0)
            val edge = properties.getProperty("edge").toInt()
            val halo = properties.getProperty("halo").toInt()
            val scale = if (mode == SmartLensMode.Fast) 3 else 4
            require(edge == 128 && halo in 8..32 || mode == SmartLensMode.Ultra && edge == 64 && halo == 16)
            require(mode != SmartLensMode.Ultra || edge == 64)
            val bytes = properties.getProperty("bytes").toLong().also { require(it in 1..40_000_000) }
            val hash = properties.getProperty("sha256").also { require(it.matches(Regex("[a-f0-9]{64}"))) }
            fun type(key: String) = OnnxJavaType.valueOf(properties.getProperty(key)).also {
                require(it == OnnxJavaType.FLOAT || mode == SmartLensMode.Ultra && it == OnnxJavaType.FLOAT16)
            }
            mode to SmartLensModel(
                mode, edge, halo, scale, properties.getProperty("input"), properties.getProperty("output"),
                type("inputType"), type("outputType"), bytes, hash,
            )
        }.getOrNull()
    }.toMap()
