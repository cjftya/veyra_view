package com.core.veyraview

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OrtEnvironment
import android.app.ActivityManager
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.Debug
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.Display
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.core.veyraview.ui.viewer.SmartLensArea
import com.core.veyraview.ui.viewer.SmartLensBackend
import com.core.veyraview.ui.viewer.SmartLensCircle
import com.core.veyraview.ui.viewer.SmartLensMeasurement
import com.core.veyraview.ui.viewer.SmartLensMode
import com.core.veyraview.ui.viewer.SmartLensModel
import com.core.veyraview.ui.viewer.SmartLensPhoto
import com.core.veyraview.ui.viewer.SmartLensResult
import com.core.veyraview.ui.viewer.SmartLensStage
import com.core.veyraview.ui.viewer.readSmartLensModels
import com.core.veyraview.ui.viewer.runSmartLens
import com.core.veyraview.ui.viewer.smartLensThreadCandidates
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONArray

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 33)
class SmartLensThreadBenchmark {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val args get() = InstrumentationRegistry.getArguments()
    private val processors get() = Runtime.getRuntime().availableProcessors()
    private val candidates get() = smartLensThreadCandidates.filter { it <= processors }
    private val modes get() = listOf(SmartLensMode.Fast, SmartLensMode.Ultra).filter {
        args.getString("smartLensMode")?.equals(it.name, ignoreCase = true) ?: true
    }

    private val benchmarkBackend get() = SmartLensBackend.entries.first {
        it.name.equals(args.getString("smartLensBackend") ?: "Cpu", ignoreCase = true)
    }
    private val reuseSession get() = args.getString("smartLensWarmSession") == "true"
    private fun modelFor(mode: SmartLensMode): SmartLensModel {
        val filename = args.getString("smartLensCandidate")
        if (mode != SmartLensMode.Fast || filename == null) return readSmartLensModels(context).getValue(mode)
        require(filename.matches(Regex("[a-zA-Z0-9_.-]+\\.onnx")))
        val file = File(context.cacheDir, filename)
        val sha256 = requireNotNull(args.getString("smartLensCandidateSha256"))
        require(sha256.matches(Regex("[a-f0-9]{64}")) && file.length() in 1..40_000_000)
        val edge = args.getString("smartLensCandidateEdge")?.toInt() ?: 128
        require(edge in listOf(64, 128, 192, 256))
        return SmartLensModel(
            mode, edge, 16, 4, "image", "upscaled_image", OnnxJavaType.FLOAT, OnnxJavaType.FLOAT,
            file.length(), sha256, file,
        )
    }

    @Before
    fun requireOptIn() {
        assumeTrue(args.getString("smartLensBenchmark") == "true")
        require(modes.isNotEmpty())
        Log.i(Tag, "${Build.MODEL} Android=${Build.VERSION.RELEASE} ABI=${Build.SUPPORTED_ABIS.first()} " +
            "ORT=${OrtEnvironment.getEnvironment().version} probe=${BuildConfig.SMART_LENS_QNN_PROBE} " +
            "processors=$processors thermal=${thermal()}")
    }

    @Test
    fun compareLatency() = runBlocking {
        val repetitions = args.getString("smartLensRepetitions")?.toInt() ?: 5
        require(repetitions > 0)
        val sampleMemory = args.getString("smartLensSampleMemory") == "true"
        val scenarios = Scenario.entries.filter { args.getString("smartLensScenario") == null ||
            args.getString("smartLensScenario", "").equals(it.name, ignoreCase = true) }
        require(scenarios.isNotEmpty())
        for (mode in modes) {
            val model = modelFor(mode)
            val requested = args.getString("smartLensThreads")?.toInt()
            val threadCounts = when {
                requested != null -> listOf(requested).also { require(requested in candidates) }
                reuseSession -> listOf(candidates.first())
                else -> candidates
            }
            for (scenario in scenarios) {
                val jobs = threadCounts.associateWith { mutableListOf<SmartLensMeasurement>() }
                val coolDown = args.getString("smartLensCoolDownMs")?.toLong() ?: 0L
                require(coolDown >= 0)
                val input = createInput(model, scenario)
                try {
                    // Prime each candidate once. The measurement records whether reuse occurred.
                    for (threads in threadCounts) {
                        measureJob(input, model, threads, sampleMemory = false)
                        delay(coolDown)
                    }
                    repeat(repetitions) { round ->
                        for (i in threadCounts.indices) {
                            val threads = threadCounts[(round + i) % threadCounts.size]
                            jobs.getValue(threads).add(measureJob(input, model, threads, sampleMemory))
                            delay(coolDown)
                        }
                    }
                } finally {
                    input.file.delete()
                }
                for ((threads, runs) in jobs) {
                    val plan = requireNotNull(runs.first().plan)
                    val stages = SmartLensStage.entries.joinToString { stage ->
                        "${stage.name}=${stats(runs.map { it.stageNanos[stage.ordinal] })}"
                    }
                    Log.i(Tag, "$mode $scenario intra=$threads inter=1 backend=$benchmarkBackend hash=${model.sha256} " +
                        "runs=${runs.size} reused=${runs.count { it.reusedSession }} " +
                        "tiles=${plan.tiles.size} sample=${plan.sample} output=${plan.output} " +
                        "ms p50/p95[min,max] total=${stats(runs.map { it.totalNanos })} " +
                        "first=${stats(runs.map { it.tileRunNanos.first() })} " +
                        "warm=${stats(runs.flatMap { it.tileRunNanos.drop(1) })} $stages")
                }
            }
        }
    }

    @Test
    fun compareTensorsAndCompositedPixels() = runBlocking {
        for (mode in modes) {
            val model = modelFor(mode)
            val input = createInput(model, Scenario.Multiple)
            val baseline = mutableMapOf<Int, FloatArray>()
            try {
                var referencePixels: IntArray? = null
                for (threads in candidates) {
                    var maxError = 0f
                    var sumError = 0.0
                    var count = 0L
                    val measurement = SmartLensMeasurement(threads, compareTensor = { index, values ->
                        assertTrue(values.all(Float::isFinite))
                        if (threads == 1) baseline[index] = values
                        val reference = baseline.getValue(index)
                        assertEquals(reference.size, values.size)
                        for (i in values.indices) {
                            val error = abs(reference[i] - values[i])
                            maxError = maxOf(maxError, error)
                            sumError += error
                        }
                        count += values.size
                    })
                    execute(input, model, measurement) { result ->
                        val bitmap = result.bitmap
                        val output = requireNotNull(measurement.plan).output
                        assertEquals(output.width.toInt(), bitmap.width)
                        assertEquals(output.height.toInt(), bitmap.height)
                        val pixels = IntArray(bitmap.width * bitmap.height)
                        bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                        val reference = referencePixels
                        if (reference == null) {
                            referencePixels = pixels
                        } else {
                            assertEquals(reference.size, pixels.size)
                            for (i in pixels.indices) {
                                val a = reference[i]
                                val b = pixels[i]
                                assertEquals(Color.alpha(a), Color.alpha(b))
                                assertTrue(abs(Color.red(a) - Color.red(b)) <= 1)
                                assertTrue(abs(Color.green(a) - Color.green(b)) <= 1)
                                assertTrue(abs(Color.blue(a) - Color.blue(b)) <= 1)
                            }
                        }
                        false
                    }
                    assertTrue(count > 0)
                    val mae = sumError / count
                    // One 8-bit level is 1/255. The raw tensor limits are tighter than that.
                    assertTrue("$mode $threads max=$maxError MAE=$mae", maxError <= 0.001f && mae <= 0.0001)
                    Log.i(Tag, "$mode quality intra=$threads samples=$count maxAbs=$maxError MAE=$mae")
                }
            } finally {
                input.file.delete()
            }
        }
    }

    @Test
    fun measureInFlightUltraCancellation() = runBlocking {
        assumeTrue(SmartLensMode.Ultra in modes)
        val model = readSmartLensModels(context).getValue(SmartLensMode.Ultra)
        val input = createInput(model, Scenario.Single)
        try {
            for (threads in candidates) {
                val started = CompletableDeferred<Unit>()
                val measurement = SmartLensMeasurement(threads, onFirstNativeRun = { started.complete(Unit) })
                var published = false
                val task = launch {
                    execute(input, model, measurement) { published = true; false }
                }
                withTimeout(60_000) { started.await() }
                // Let the worker enter the synchronous call after signaling the test.
                delay(10)
                assertEquals(threads, measurement.intraOpThreads)
                val cancelled = SystemClock.elapsedRealtimeNanos()
                measurement.markCancellationRequested()
                task.cancelAndJoin()
                val joined = SystemClock.elapsedRealtimeNanos() - cancelled
                assertFalse(published)
                val returned = requireNotNull(measurement.cancellationNanos) { "Native run finished before cancellation" }
                assertTrue(File(context.cacheDir, "smart-lens-models").listFiles().orEmpty().none { it.extension == "pending" })
                Log.i(Tag, "Ultra intra=$threads cancel-to-native-ms=${ms(returned)} cancel-to-join-ms=${ms(joined)}")
            }
        } finally {
            input.file.delete()
        }
    }

    @Test
    fun profileBackendAndCompareToCpu() = runBlocking {
        for (mode in modes) {
            val model = modelFor(mode)
            val input = createInput(model, Scenario.Single)
            val baseline = mutableMapOf<Int, FloatArray>()
            try {
                execute(input, model, SmartLensMeasurement(1, compareTensor = { index, rgb -> baseline[index] = rgb }))
                var maxAbs = 0f
                val measurement = SmartLensMeasurement(
                    1,
                    compareTensor = { index, rgb ->
                        val expected = baseline.getValue(index)
                        assertEquals(expected.size, rgb.size)
                        for (i in rgb.indices) maxAbs = maxOf(maxAbs, abs(expected[i] - rgb[i]))
                    },
                    requestedBackend = benchmarkBackend,
                    profile = true,
                    allowFallback = args.getString("smartLensAllowFallback") == "true",
                )
                execute(input, model, measurement)
                val profile = requireNotNull(measurement.profilePath)
                val events = JSONArray(File(profile).readText())
                val nodes = mutableMapOf<String, MutableSet<String>>()
                for (i in 0 until events.length()) {
                    val event = events.getJSONObject(i)
                    val provider = event.optJSONObject("args")?.optString("provider").orEmpty()
                    if (event.optString("cat") == "Node" && provider.isNotEmpty()) {
                        nodes.getOrPut(provider) { mutableSetOf() }.add(event.getString("name"))
                    }
                }
                Log.i(Tag, "$mode hash=${model.sha256} requested=$benchmarkBackend actual=${measurement.backend} " +
                    "available=${measurement.availableProviders} nodes=${nodes.mapValues { it.value.size }} " +
                    "fallback=${measurement.fallbackReason} maxAbs=$maxAbs profile=$profile")
                assertTrue("CPU/candidate maxAbs=$maxAbs", maxAbs <= 0.001f)
                val provider = measurement.backend.profileName
                assertTrue("$provider executed no nodes", provider in nodes)
                if (measurement.backend.provider == ai.onnxruntime.OrtProvider.QNN) {
                    assertEquals("QNN probe must use one execution provider", setOf(provider), nodes.keys)
                }
            } finally {
                input.file.delete()
            }
        }
    }

    private suspend fun measureJob(
        input: Input, model: SmartLensModel, threads: Int, sampleMemory: Boolean,
    ): SmartLensMeasurement = coroutineScope {
        val measurement = SmartLensMeasurement(threads, requestedBackend = benchmarkBackend, reuseSession = reuseSession)
        val before = if (sampleMemory) memory() else null
        var peak = before
        val sampler = if (before != null) launch(Dispatchers.Default) {
            while (true) {
                delay(250)
                val previous = requireNotNull(peak)
                val current = memory()
                peak = current.copy(
                    nativeBytes = maxOf(previous.nativeBytes, current.nativeBytes),
                    pssKiB = maxOf(previous.pssKiB, current.pssKiB),
                    availableBytes = minOf(previous.availableBytes, current.availableBytes),
                    thermal = maxOf(previous.thermal, current.thermal),
                )
            }
        } else null
        val frames = if (sampleMemory) withContext(Dispatchers.Main) {
            val refreshRate = context.getSystemService(DisplayManager::class.java)
                .getDisplay(Display.DEFAULT_DISPLAY)?.refreshRate ?: 60f
            FrameProbe(1_000_000_000.0 / refreshRate).also { it.start() }
        } else null
        val thermalBefore = thermal()
        try {
            execute(input, model, measurement)
        } finally {
            withContext(NonCancellable) {
                sampler?.cancelAndJoin()
                if (frames != null) withContext(Dispatchers.Main) { frames.stop() }
            }
        }
        val thermalAfter = thermal()
        assertEquals("Candidate changed by resource policy", threads, measurement.intraOpThreads)
        Log.i(Tag, "${model.mode} intra=$threads thermalBefore=$thermalBefore thermalAfter=$thermalAfter " +
            if (before != null) "memoryBefore=$before sampledExtrema=$peak after=${memory()} $frames" else "")
        measurement
    }

    private suspend fun execute(
        input: Input,
        model: SmartLensModel,
        measurement: SmartLensMeasurement,
        publish: (SmartLensResult) -> Boolean = { false },
    ) = runSmartLens(
        context, model, input.area, input.display,
        openSource = { SmartLensPhoto.open(context.contentResolver, Uri.fromFile(input.file)) },
        progress = {},
        measurement = measurement,
        publish = publish,
    ).also { assertEquals("Candidate changed by resource policy", measurement.requestedThreads, measurement.intraOpThreads) }

    private enum class Scenario { Single, Multiple, Viewport }
    private data class Input(val file: File, val area: SmartLensArea, val display: Size)
    private data class Memory(val nativeBytes: Long, val pssKiB: Long, val availableBytes: Long, val thermal: Int)

    private class FrameProbe(private val refreshIntervalNanos: Double) : Choreographer.FrameCallback {
        private val choreographer = Choreographer.getInstance()
        private var previous = 0L
        private var count = 0
        private var delayed = 0
        private var maxGap = 0L

        fun start() = choreographer.postFrameCallback(this)
        fun stop() = choreographer.removeFrameCallback(this)

        override fun doFrame(frameTimeNanos: Long) {
            if (previous != 0L) {
                val gap = frameTimeNanos - previous
                count++
                if (gap > refreshIntervalNanos * 1.5) delayed++
                maxGap = maxOf(maxGap, gap)
            }
            previous = frameTimeNanos
            start()
        }

        override fun toString() = "uiCallbackIntervals=$count delayed=$delayed maxGapMs=${maxGap / 1_000_000.0}"
    }

    private fun createInput(model: SmartLensModel, scenario: Scenario): Input {
        val core = model.edge - 2 * model.halo
        val sourceEdge = args.getString("smartLensSourceEdge")?.toInt()?.also { require(it in 32..1024) }
        val displayEdge = args.getString("smartLensDisplayEdge")?.toInt()?.also { require(it in 32..2048) }
        val width = sourceEdge ?: when (scenario) {
            Scenario.Single -> core
            Scenario.Multiple -> core + 4
            Scenario.Viewport -> 3 * core
        }
        val height = if (scenario == Scenario.Viewport) 2 * core else width
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val file = File.createTempFile("lens-benchmark-", ".jpg", context.cacheDir)
        try {
            for (y in 0 until height) for (x in 0 until width) {
                val value = (13 * x + 7 * y + (x / 8 + y / 8) % 2 * 80) and 255
                bitmap.setPixel(x, y, Color.rgb(value, (value + 31) and 255, (value + 62) and 255))
            }
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 93, it)) }
        } finally {
            bitmap.recycle()
        }
        val size = Size(
            (displayEdge ?: (width * model.scale)).toFloat(),
            displayEdge?.let { it.toFloat() * height / width } ?: (height * model.scale).toFloat(),
        )
        val circle = if (scenario == Scenario.Viewport) null else SmartLensCircle(
            Offset(size.width / 2, size.height / 2), minOf(size.width, size.height) / 2,
        )
        return Input(file, SmartLensArea(Rect(0f, 0f, 1f, 1f), circle), size)
    }

    private fun thermal() = context.getSystemService(PowerManager::class.java).currentThermalStatus

    private fun memory(): Memory {
        val manager = context.getSystemService(ActivityManager::class.java)
        val info = ActivityManager.MemoryInfo().also(manager::getMemoryInfo)
        return Memory(Debug.getNativeHeapAllocatedSize(), Debug.getPss(), info.availMem, thermal())
    }

    private fun stats(samples: List<Long>): String {
        if (samples.isEmpty()) return "n/a"
        val sorted = samples.sorted()
        val median = sorted[(sorted.size - 1) / 2] / 2.0 + sorted[sorted.size / 2] / 2.0
        val p95 = if (sorted.size >= 10) ms(sorted[kotlin.math.ceil(sorted.size * .95).toInt() - 1]) else "n/a"
        return "${ms(median.toLong())}/$p95[${ms(sorted.first())},${ms(sorted.last())}]"
    }

    private fun ms(nanos: Long) = String.format(Locale.ROOT, "%.3f", nanos / 1_000_000.0)

    private companion object {
        const val Tag = "SmartLensBenchmark"
    }
}
