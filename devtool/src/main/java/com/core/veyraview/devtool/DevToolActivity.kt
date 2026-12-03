package com.core.veyraview.devtool

import android.app.Activity
import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.Size
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

@UnstableApi
class DevToolActivity : Activity() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var frames: WindowFrames
    private lateinit var media: FrameLayout
    private lateinit var image: ImageView
    private lateinit var imageRenderer: ImageRenderer
    private lateinit var playerView: PlayerView
    private lateinit var status: TextView
    private lateinit var diagnostics: TextView
    private lateinit var position: TextView
    private lateinit var transport: LinearLayout
    private lateinit var timeline: SeekBar
    private lateinit var playPause: Button
    private lateinit var loop: CheckBox
    private lateinit var enabled: CheckBox
    private lateinit var auto: Button
    private lateinit var brightness: Slider
    private lateinit var contrast: Slider
    private lateinit var gamma: Slider

    private var video: VideoProbe? = null
    private var selected: Uri? = null
    private var selectedVideo = false
    private var videoPosition = 0L
    private var current: DecodedImage? = null
    private var load: Job? = null
    private var analysis: Job? = null
    private var stress: Job? = null
    private var mediaGeneration = 0
    private var manualParams = AdjustmentParams.Identity
    private var autoParams: AdjustmentParams? = null
    private var autoMode = false
    private var imageAutoResult: AdjustmentParams? = null
    private var updatingSliders = false
    private var scrubbing = false
    private var players = 0
    private var decodingCalls = 0

    private val tick = object : Runnable {
        override fun run() {
            refreshTransport()
            handler.postDelayed(this, 250)
        }
    }

    private var lastMetrics = "Logcat · ${ProbeLog.TAG}"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.colorMode = ActivityInfo.COLOR_MODE_DEFAULT
        frames = WindowFrames(window, handler)
        selected = savedInstanceState?.getParcelable("selected", Uri::class.java)
        selectedVideo = savedInstanceState?.getBoolean("video") ?: false
        videoPosition = savedInstanceState?.getLong("position") ?: 0L
        manualParams = savedInstanceState?.getFloatArray("manual")?.let {
            AdjustmentParams(it[0], it[1], it[2])
        } ?: AdjustmentParams.Identity
        buildUi(savedInstanceState?.getBoolean("enabled") ?: true)
        Log.i(ProbeLog.TAG, "device=${android.os.Build.MODEL} api=${android.os.Build.VERSION.SDK_INT} " +
            "soc=${android.os.Build.SOC_MODEL} refreshHz=${display?.refreshRate}")
    }

    override fun onStart() {
        super.onStart()
        frames.start()
        handler.post(tick)
        if (selected != null && load?.isActive != true && current == null) showSelection(play = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable("selected", selected)
        outState.putBoolean("video", selectedVideo)
        outState.putLong("position", video?.player?.currentPosition ?: videoPosition)
        outState.putBoolean("enabled", enabled.isChecked)
        outState.putFloatArray("manual", floatArrayOf(manualParams.brightness, manualParams.contrast, manualParams.gamma))
    }

    override fun onStop() {
        handler.removeCallbacks(tick)
        frames.stop()
        videoPosition = video?.player?.currentPosition ?: videoPosition
        clearMedia()
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun buildUi(effectEnabled: Boolean) {
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(root)
        scroll.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            view.setPadding(bars.left + dp(8), bars.top, bars.right + dp(8), bars.bottom + dp(8))
            insets
        }
        setContentView(scroll)
        root.addView(row().apply {
            action("Image") { pick(IMAGE, "image/*") }
            action("Video") { pick(VIDEO, "video/*") }
            action("100 × 3") { pick(STRESS, "image/*", multiple = true) }
            action("Cancel") { clearSelection("Media closed / work cancelled") }
        })
        image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
        imageRenderer = ImageRenderer(image)
        media = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        playerView = layoutInflater.inflate(R.layout.devtool_player, media, false) as PlayerView
        media.addView(image, FrameLayout.LayoutParams(-1, -1))
        media.addView(playerView)
        playerView.visibility = View.GONE
        root.addView(media, LinearLayout.LayoutParams(-1, dp(if (resources.configuration.screenWidthDp > 600) 440 else 245)))

        status = TextView(this).apply { text = "Select a local SDR image or video" }
        root.addView(status)
        transport = row().apply {
            playPause = action("Play") {
                video?.player?.let { if (it.playWhenReady) it.pause() else it.play() }
                refreshTransport()
            }
            loop = CheckBox(this@DevToolActivity).apply {
                text = "Loop"
                isChecked = true
                setOnCheckedChangeListener { _, checked ->
                    video?.player?.repeatMode = if (checked) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                }
            }
            addView(loop)
            position = TextView(this@DevToolActivity)
            addView(position)
        }
        root.addView(transport)
        timeline = SeekBar(this).apply {
            max = 1000
            contentDescription = "Video seek"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) { scrubbing = true }
                override fun onStopTrackingTouch(bar: SeekBar) {
                    scrubbing = false
                    video?.player?.let {
                        if (it.duration > 0 && it.isCurrentMediaItemSeekable) it.seekTo(it.duration * bar.progress / bar.max)
                    }
                }
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) = Unit
            })
        }
        root.addView(timeline)
        showTransport(false)

        root.addView(row().apply {
            enabled = CheckBox(this@DevToolActivity).apply {
                text = "Effect"
                isChecked = effectEnabled
                setOnCheckedChangeListener { _, _ -> applyAdjustment() }
            }
            addView(enabled)
            auto = action("Auto") { toggleAuto() }
            action("Reset") {
                clearAuto()
                manualParams = AdjustmentParams.Identity
                updateSliders()
                applyAdjustment()
            }
            action("Measure") { measure() }
        })
        brightness = Slider(root, "Brightness", R.id.devtool_brightness, -50, 50)
        contrast = Slider(root, "Contrast", R.id.devtool_contrast, 50, 200)
        gamma = Slider(root, "Gamma", R.id.devtool_gamma, 50, 250)
        updateSliders()
        diagnostics = TextView(this).apply { text = lastMetrics }
        root.addView(diagnostics)
    }

    private fun row() = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL }

    private fun LinearLayout.action(label: String, click: () -> Unit): Button =
        Button(this@DevToolActivity).apply {
            text = label
            isAllCaps = false
            setOnClickListener { click() }
            addView(this)
        }

    private fun dp(value: Int) = (resources.displayMetrics.density * value).roundToInt()

    private inner class Slider(parent: LinearLayout, name: String, viewId: Int, val min: Int, upper: Int) {
        private val label = TextView(this@DevToolActivity)
        val bar = SeekBar(this@DevToolActivity).apply {
            id = viewId
            max = upper - this@Slider.min
            contentDescription = name
        }
        val value get() = (bar.progress + min) / 100f

        init {
            parent.addView(row().apply {
                addView(label, LinearLayout.LayoutParams(dp(115), -2))
                addView(bar, LinearLayout.LayoutParams(0, -2, 1f))
            })
            bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    label.text = String.format(Locale.US, "%s %.2f", name, value)
                    if (!fromUser || updatingSliders) return
                    val newValue = value
                    clearAuto()
                    manualParams = when (viewId) {
                        R.id.devtool_brightness -> manualParams.copy(brightness = newValue)
                        R.id.devtool_contrast -> manualParams.copy(contrast = newValue)
                        else -> manualParams.copy(gamma = newValue)
                    }
                    updateSliders()
                    applyAdjustment()
                }
                override fun onStartTrackingTouch(bar: SeekBar) = Unit
                override fun onStopTrackingTouch(bar: SeekBar) = Unit
            })
            label.text = String.format(Locale.US, "%s %.2f", name, value)
        }

        fun set(value: Float) {
            bar.progress = (value * 100).roundToInt() - min
        }
    }

    private fun updateSliders() {
        val params = autoParams ?: manualParams
        updatingSliders = true
        brightness.set(params.brightness)
        contrast.set(params.contrast)
        gamma.set(params.gamma)
        updatingSliders = false
    }

    private fun applyAdjustment() {
        val params = if (enabled.isChecked) autoParams ?: manualParams else AdjustmentParams.Identity
        video?.apply(params)
        if (current != null) {
            try {
                imageRenderer.apply(params)
            } catch (e: RuntimeException) {
                reportError("Image shader", e)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun pick(request: Int, mime: String, multiple: Boolean = false) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            type = mime
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivityForResult(intent, request)
        } catch (e: RuntimeException) {
            reportError("Document picker", e)
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        val uris = buildList {
            data.data?.let { add(it) }
            data.clipData?.let { clips ->
                for (i in 0 until clips.itemCount) clips.getItemAt(i).uri?.let { add(it) }
            }
        }.filter { it.scheme == "content" }.distinct()
        if (uris.isEmpty()) return
        if (requestCode == STRESS && uris.size < STRESS_COUNT) {
            status.text = "Select 100 distinct image URIs · received ${uris.size}"
            return
        }
        clearMedia()
        selected = null
        if (requestCode == STRESS) {
            startStress(uris.take(STRESS_COUNT))
            return
        }
        selected = uris.first()
        selectedVideo = requestCode == VIDEO
        videoPosition = 0
        showSelection(play = selectedVideo)
    }

    private fun showSelection(play: Boolean) {
        val uri = selected ?: return
        load?.cancel()
        if (selectedVideo) {
            if (video != null) return
            status.text = "Opening video · SDR only"
            image.visibility = View.GONE
            playerView.visibility = View.VISIBLE
            showTransport(true)
            try {
                val probe = VideoProbe(this, playerView, handler) { status.text = it }
                video = probe
                players++
                probe.player.repeatMode = if (loop.isChecked) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
                applyAdjustment()
                probe.load(uri, videoPosition, play)
            } catch (e: RuntimeException) {
                video?.release()
                video = null
                reportError("Open video", e)
            }
        } else {
            image.visibility = View.VISIBLE
            status.text = "Decoding image"
            load = scope.launch {
                try {
                    val decoded = decode(uri)
                    showImage(decoded)
                    status.text = imageInfo(decoded)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    reportError("Open image", e)
                }
            }
        }
    }

    private suspend fun decode(uri: Uri): DecodedImage {
        val viewport = Size(media.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels,
            media.height.takeIf { it > 0 } ?: dp(245))
        decodingCalls++
        return withContext(Dispatchers.IO) {
            decodeGate.withLock {
                val active = activeDecodes.incrementAndGet()
                peakDecodes.updateAndGet { maxOf(it, active) }
                try {
                    decodeImage(contentResolver, uri, viewport)
                } finally {
                    activeDecodes.decrementAndGet()
                }
            }
        }
    }

    private fun showImage(decoded: DecodedImage) {
        current = decoded
        image.setImageBitmap(decoded.bitmap)
        applyAdjustment()
    }

    private fun imageInfo(decoded: DecodedImage) =
        "Image · AGSL · ${decoded.source.width}×${decoded.source.height} → ${decoded.bitmap.width}×${decoded.bitmap.height}"

    private fun toggleAuto() {
        if (autoMode || analysis?.isActive == true) {
            clearAuto()
            updateSliders()
            applyAdjustment()
            return
        }
        if (stress?.isActive == true) return
        val bitmap = current?.bitmap
        val uri = selected?.takeIf { selectedVideo }
        val at = video?.player?.currentPosition ?: 0
        if (bitmap == null && uri == null) return
        if (bitmap != null) {
            val cached = imageAutoResult
            if (cached != null) {
                showAutoResult(cached, stillVideo = false)
                return
            }
        }
        auto.text = "Scanning…"
        analysis = scope.launch {
            try {
                val params = withContext(Dispatchers.IO) {
                    decodeGate.withLock {
                        if (bitmap != null) imageAuto(bitmap)
                        else videoStillAuto(this@DevToolActivity, checkNotNull(uri), at)
                    }
                }
                if (bitmap != null) imageAutoResult = params
                showAutoResult(params, stillVideo = bitmap == null)
                Log.i(ProbeLog.TAG, "auto mode=${if (bitmap != null) "image" else "video-keyframe-fixed"} posMs=$at params=$params")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                clearAuto()
                reportError("Auto", e)
            }
        }
    }

    private fun showAutoResult(params: AdjustmentParams, stillVideo: Boolean) {
        autoParams = params
        autoMode = true
        auto.text = if (stillVideo) "Still auto on" else "Auto on"
        updateSliders()
        applyAdjustment()
    }

    private fun clearAuto() {
        analysis?.cancel()
        analysis = null
        autoMode = false
        autoParams = null
        auto.text = "Auto"
    }

    private fun startStress(uris: List<Uri>) {
        image.visibility = View.VISIBLE
        val generation = mediaGeneration
        stress = scope.launch {
            Log.i(ProbeLog.TAG, "stressStart count=${uris.size} repeats=3 distinctUris=true")
            measureMemory("stress-before")
            var point = "setup"
            try {
                for (pass in 1..3) {
                    for ((index, uri) in uris.withIndex()) {
                        val number = index + 1
                        point = "pass-$pass-image-$number"
                        current = null
                        image.setImageDrawable(null)
                        val decoded = decode(uri)
                        showImage(decoded)
                        status.text = "Pass $pass/3 · $number/${uris.size} · ${imageInfo(decoded)}"
                        awaitFrameCommit()
                        if (number in CHECKPOINTS) measureMemory(point)
                    }
                    measureMemory("pass-$pass-end")
                }
                status.text = "Completed · 100 distinct URIs × 3"
                Log.i(ProbeLog.TAG, "stressComplete count=300")
            } catch (e: CancellationException) {
                Log.i(ProbeLog.TAG, "stressCancelled point=$point")
                throw e
            } catch (e: Exception) {
                reportError("Stress $point", e)
            } finally {
                if (generation == mediaGeneration) {
                    current = null
                    imageRenderer.clear()
                    measureMemory("stress-cleared")
                    handler.postDelayed({
                        if (generation == mediaGeneration) measureMemory("stress-cleared-after-3s")
                    }, 3000)
                }
            }
        }
    }

    private suspend fun awaitFrameCommit() {
        check(withTimeoutOrNull(3000) { waitForFrameCommit() } != null) { "Frame commit timed out" }
    }

    private suspend fun waitForFrameCommit() {
        check(image.isHardwareAccelerated) { "Frame commit needs a hardware accelerated window" }
        suspendCancellableCoroutine { continuation ->
            val observer = image.viewTreeObserver
            val callback = Runnable { if (continuation.isActive) continuation.resume(Unit) }
            observer.registerFrameCommitCallback(callback)
            continuation.invokeOnCancellation {
                handler.post { if (observer.isAlive) observer.unregisterFrameCommitCallback(callback) }
            }
            image.invalidate()
        }
    }

    private fun showTransport(show: Boolean) {
        val visibility = if (show) View.VISIBLE else View.GONE
        transport.visibility = visibility
        timeline.visibility = visibility
    }

    private fun refreshTransport() {
        val player = video?.player ?: return
        val duration = player.duration
        val at = player.currentPosition
        playPause.text = if (player.playWhenReady) "Pause" else "Play"
        position.text = if (duration == C.TIME_UNSET) "${at}ms" else "${at} / ${duration}ms"
        timeline.isEnabled = duration > 0 && player.isCurrentMediaItemSeekable
        if (!scrubbing) timeline.progress = if (duration > 0) ((at * timeline.max) / duration).toInt() else 0
    }

    private fun clearSelection(message: String) {
        clearMedia()
        selected = null
        selectedVideo = false
        videoPosition = 0
        status.text = message
        val generation = mediaGeneration
        handler.postDelayed({
            if (generation == mediaGeneration) measureMemory("closed-after-3s")
        }, 3000)
    }

    private fun clearMedia() {
        mediaGeneration++
        stress?.cancel()
        stress = null
        load?.cancel()
        load = null
        imageAutoResult = null
        clearAuto()
        updateSliders()
        video?.release()
        video = null
        showTransport(false)
        playerView.visibility = View.GONE
        current = null
        imageRenderer.clear()
    }

    private fun measure() {
        val path = video?.stats() ?: "image shaderPrograms=${imageRenderer.shaderCount}"
        lastMetrics = "${frames.take()} players=$players decodeCalls=$decodingCalls $path"
        diagnostics.text = lastMetrics
        Log.i(ProbeLog.TAG, "metrics effect=${enabled.isChecked} $lastMetrics")
        measureMemory("manual")
    }

    private fun measureMemory(point: String) =
        ProbeLog.memory(point, current?.bitmap?.allocationByteCount ?: 0, activeDecodes.get(), peakDecodes.get(), decodingCalls)

    private fun reportError(work: String, error: Exception) {
        status.text = "$work · ${error.javaClass.simpleName} · ${error.message}"
        Log.e(ProbeLog.TAG, work, error)
    }

    private companion object {
        const val IMAGE = 11
        const val VIDEO = 12
        const val STRESS = 13
        const val STRESS_COUNT = 100
        val CHECKPOINTS = setOf(1, 10, 25, 50, 100)
        val decodeGate = Mutex()
        val activeDecodes = AtomicInteger()
        val peakDecodes = AtomicInteger()
    }
}
