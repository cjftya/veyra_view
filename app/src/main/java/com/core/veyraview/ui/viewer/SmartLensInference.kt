package com.core.veyraview.ui.viewer

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtProvider
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import ai.onnxruntime.providers.NNAPIFlags
import android.content.Context
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import androidx.annotation.RequiresApi
import com.core.veyraview.BuildConfig
import java.io.File
import java.util.EnumSet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

internal enum class SmartLensBackend(val provider: OrtProvider, val profileName: String) {
    Cpu(OrtProvider.CPU, "CPUExecutionProvider"),
    Xnnpack(OrtProvider.XNNPACK, "XnnpackExecutionProvider"),
    QnnHtp(OrtProvider.QNN, "QNNExecutionProvider"),
    Nnapi(OrtProvider.NNAPI, "NnapiExecutionProvider"),
}

// Retain one native session briefly, and only while Adaptive LUT has relinquished its own.
private const val SessionIdleMillis = 5_000L
private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
private var retainedSession: SmartLensInference? = null
private var idleClose: Job? = null

// All session ownership changes run under viewerInferenceLock.
internal fun releaseSmartLensInference() {
    idleClose?.cancel()
    idleClose = null
    val previous = retainedSession
    retainedSession = null
    previous?.close()
}

internal fun requestSmartLensInferenceRelease() {
    cleanupScope.launch { viewerInferenceLock.withLock { releaseSmartLensInference() } }
}

private data class InferenceKey(val model: SmartLensModel, val backend: SmartLensBackend, val threads: Int)

private class SmartLensInference(
    val key: InferenceKey,
    val session: OrtSession,
    private val options: OrtSession.SessionOptions,
) : AutoCloseable {
    override fun close() {
        try {
            session.close()
        } finally {
            options.close()
        }
    }
}

@RequiresApi(33)
internal suspend fun withSmartLensInference(
    context: Context,
    model: SmartLensModel,
    threads: Int,
    timing: SmartLensMeasurement?,
    preferAccelerator: Boolean,
    run: suspend (OrtEnvironment, OrtSession) -> Unit,
) {
    val backend = timing?.requestedBackend ?: when {
        !preferAccelerator -> SmartLensBackend.Cpu
        BuildConfig.SMART_LENS_QNN_PROBE -> SmartLensBackend.QnnHtp
        else -> SmartLensBackend.Nnapi
    }
    val allowFallback = timing?.allowFallback ?: preferAccelerator
    val environment = OrtEnvironment.getEnvironment()
    timing?.availableProviders = OrtEnvironment.getAvailableProviders().toString()
    try {
        runBackend(context, InferenceKey(model, backend, threads), environment, timing, run)
    } catch (error: OrtException) {
        currentCoroutineContext().ensureActive()
        if (backend == SmartLensBackend.Cpu || !allowFallback) throw error
        timing?.fallbackReason = error.message
        viewerEnhancementMetric("smart_lens_accelerator_fallback", 1)
        runBackend(context, InferenceKey(model, SmartLensBackend.Cpu, threads), environment, timing, run)
    }
}

@RequiresApi(33)
private suspend fun runBackend(
    context: Context,
    key: InferenceKey,
    environment: OrtEnvironment,
    timing: SmartLensMeasurement?,
    run: suspend (OrtEnvironment, OrtSession) -> Unit,
) {
    timing?.backend = key.backend
    val profiling = timing?.profile == true
    val reuseAllowed = (timing == null || timing.reuseSession) && !profiling &&
        checkSmartLensResources(context).allowsIdleSession
    val existing = retainedSession?.takeIf { reuseAllowed && it.key == key }
    val inference = if (existing != null) {
        idleClose?.cancel()
        idleClose = null
        retainedSession = null
        timing?.reusedSession = true
        existing
    } else {
        releaseSmartLensInference()
        if (key.backend.provider !in OrtEnvironment.getAvailableProviders()) {
            throw OrtException("${key.backend} is unavailable in this ORT build")
        }
        val file = timing.measure(SmartLensStage.ModelPreparation) { prepareSmartLensModel(context, key.model) }
        currentCoroutineContext().ensureActive()
        checkSmartLensResources(context)
        timing.measure(SmartLensStage.SessionCreation) { createInference(context, file, key, environment, profiling) }
    }
    var keep = false
    try {
        run(environment, inference.session)
        currentCoroutineContext().ensureActive()
        viewerEnhancementMetric("smart_lens_backend_${key.backend.name}", 1)
        if (timing?.profile == true) timing.profilePath = inference.session.endProfiling()
        keep = reuseAllowed && smartLensResources(context).allowsIdleSession
    } finally {
        if (keep) {
            retainedSession = inference
            idleClose = cleanupScope.launch {
                delay(SessionIdleMillis)
                viewerInferenceLock.withLock {
                    if (retainedSession === inference) {
                        // Clear the job before closing so it does not cancel itself.
                        idleClose = null
                        releaseSmartLensInference()
                    }
                }
            }
        } else {
            timing.measure(SmartLensStage.SessionClose, inference::close)
        }
    }
}

private fun createInference(
    context: Context,
    file: File,
    key: InferenceKey,
    environment: OrtEnvironment,
    profiling: Boolean,
): SmartLensInference {
    val options = OrtSession.SessionOptions()
    try {
        options.setExecutionMode(OrtSession.SessionOptions.ExecutionMode.SEQUENTIAL)
        options.setIntraOpNumThreads(if (key.backend == SmartLensBackend.Cpu) key.threads else 1)
        options.setInterOpNumThreads(1)
        options.setCPUArenaAllocator(false)
        options.setMemoryPatternOptimization(false)
        options.addConfigEntry("session.intra_op.allow_spinning", "0")
        when (key.backend) {
            SmartLensBackend.Cpu -> Unit
            SmartLensBackend.Xnnpack -> options.addXnnpack(mapOf("intra_op_num_threads" to key.threads.toString()))
            SmartLensBackend.Nnapi -> {
                // Select a hardware driver. An unsupported graph retries with ORT's CPU path.
                options.addConfigEntry("session.disable_cpu_ep_fallback", "1")
                options.addNnapi(EnumSet.of(NNAPIFlags.CPU_DISABLED))
            }
            SmartLensBackend.QnnHtp -> {
                if (!BuildConfig.SMART_LENS_QNN_PROBE) throw OrtException("QNN requires the probe build")
                val fileName = "libQnnHtp.so"
                val library = File(context.applicationInfo.nativeLibraryDir, fileName)
                if (!library.isFile) throw OrtException("$fileName is missing on this device")
                val providerOptions = mutableMapOf("backend_path" to library.absolutePath)
                // FastRPC needs the extracted APK directory to locate its DSP skeleton.
                val directory = requireNotNull(library.parent)
                val inherited = Os.getenv("ADSP_LIBRARY_PATH").orEmpty()
                val searchPath = (listOf(directory) + inherited.split(';'))
                    .filter(String::isNotBlank).distinct().joinToString(";")
                try {
                    Os.setenv("ADSP_LIBRARY_PATH", searchPath, true)
                } catch (error: ErrnoException) {
                    throw OrtException("Cannot configure the DSP library path: ${error.message}")
                }
                providerOptions["offload_graph_io_quantization"] = "0"
                providerOptions["enable_htp_fp16_precision"] = "1"
                // Make a successful probe distinguishable from a silent mixed/CPU run.
                options.addConfigEntry("session.disable_cpu_ep_fallback", "1")
                options.addQnn(providerOptions)
            }
        }
        if (profiling) {
            val prefix = "smart-lens-fast-${key.backend}-${SystemClock.elapsedRealtimeNanos()}"
            options.enableProfiling(File(context.cacheDir, prefix).absolutePath)
        }
        val session = environment.createSession(file.absolutePath, options)
        try {
            validateSession(session, key.model)
        } catch (error: Throwable) {
            session.close()
            throw error
        }
        return SmartLensInference(key, session, options)
    } catch (error: Throwable) {
        options.close()
        throw error
    }
}

private fun validateSession(session: OrtSession, model: SmartLensModel) {
    fun validate(info: TensorInfo, edge: Int, type: OnnxJavaType) {
        val expected = longArrayOf(1, 3, edge.toLong(), edge.toLong())
        require(info.type == type && info.shape.contentEquals(expected))
    }
    require(session.inputNames == setOf(model.input) && session.outputNames == setOf(model.output))
    validate(session.inputInfo.getValue(model.input).info as TensorInfo, model.edge, model.inputType)
    validate(session.outputInfo.getValue(model.output).info as TensorInfo, model.edge * model.scale, model.outputType)
}
