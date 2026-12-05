package com.core.veyraview.ui.viewer

import ai.onnxruntime.OnnxJavaType
import android.content.Context
import java.io.File
import java.io.FileNotFoundException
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
) {
    private val asset = "smart_lens/${mode.name.lowercase()}.onnx"

    suspend fun copyTo(context: Context, file: File) {
        val coroutine = currentCoroutineContext()
        val digest = MessageDigest.getInstance("SHA-256")
        var length = 0L
        context.assets.open(asset).use { input ->
            file.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    coroutine.ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    length += read
                    require(length <= bytes)
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                }
            }
        }
        require(length == bytes && digest.digest().joinToString("") { "%02x".format(it) } == sha256)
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
