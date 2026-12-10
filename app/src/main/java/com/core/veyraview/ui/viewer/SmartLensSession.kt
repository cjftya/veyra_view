package com.core.veyraview.ui.viewer

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AnimatedImageDrawable
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import com.core.veyraview.BuildConfig
import com.core.veyraview.R
import com.core.veyraview.data.AlbumMedia
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal enum class SmartLensScope { Lens, Viewport }

internal val SmartLensRadiusRange = 0.08f..0.40f

internal data class SmartLensVideoFrame(val timestamp: Long, val seekGeneration: Long)
internal data class SmartLensApplication(val area: SmartLensArea, val frame: SmartLensVideoFrame?)

internal data class SmartLensProbeResult(
    val backend: SmartLensBackend,
    val usedFallback: Boolean,
    val elapsedMillis: Long,
)

internal class SmartLensControl {
    var animationWork: Job? = null
    private val generations = SmartLensGeneration()
    val generation get() = generations.current

    var mode by mutableStateOf(SmartLensMode.Off)
        private set
    var probeBackend by mutableStateOf(SmartLensBackend.Cpu)
        private set
    var probeResult by mutableStateOf<SmartLensProbeResult?>(null)
        private set
    var scope by mutableStateOf(SmartLensScope.Lens)
        private set
    var center by mutableStateOf(Offset(0.5f, 0.38f))
        private set
    var radius by mutableStateOf(0.22f)
        private set
    var request by mutableStateOf<SmartLensApplication?>(null)
        private set
    var status by mutableStateOf<SmartLensStatus>(SmartLensStatus.Idle)
        private set
    var result by mutableStateOf<Pair<SmartLensApplication, SmartLensResult>?>(null)
        private set

    fun selectMode(value: SmartLensMode) {
        if (value == mode) return
        clear()
        mode = value
    }

    fun selectProbeBackend(value: SmartLensBackend) {
        if (value == probeBackend) return
        clear()
        requestSmartLensInferenceRelease()
        probeBackend = value
    }

    fun recordProbeResult(expected: Long, measurement: SmartLensMeasurement) {
        if (generations.accepts(expected) && status == SmartLensStatus.Completed) {
            probeResult = SmartLensProbeResult(
                measurement.backend,
                measurement.fallbackReason != null,
                measurement.totalNanos / 1_000_000,
            )
        }
    }

    fun selectScope(value: SmartLensScope) {
        if (value == scope) return
        clear()
        scope = value
    }

    fun resize(value: Float) {
        val next = value.coerceIn(SmartLensRadiusRange)
        if (next == radius) return
        if (status.isWorking()) cancel()
        radius = next
    }

    fun move(delta: Offset, viewport: Size) {
        val next = Offset(
            (center.x + delta.x / viewport.width).coerceIn(0f, 1f),
            (center.y + delta.y / viewport.height).coerceIn(0f, 1f),
        )
        if (next == center) return
        if (status.isWorking()) cancel()
        center = next
    }

    fun apply(application: SmartLensApplication) {
        generations.advance()
        request = application
        probeResult = null
        status = SmartLensStatus.Preparing
    }

    fun cancel() {
        generations.advance()
        request = null
        status = SmartLensStatus.Cancelled
    }

    fun clear() {
        generations.advance()
        request = null
        result = null
        probeResult = null
        status = SmartLensStatus.Idle
    }

    fun update(expected: Long, state: SmartLensStatus) {
        if (generations.accepts(expected)) status = state
    }

    fun publish(expected: Long, application: SmartLensApplication, value: SmartLensResult): Boolean {
        if (!generations.accepts(expected)) return false
        result = application to value
        status = SmartLensStatus.Completed
        return true
    }
}

@RequiresApi(33)
private fun ViewerVideoState.frameKey(): SmartLensVideoFrame? {
    val player = player ?: return null
    if (!stableSmartLensVideo(userPausedForSmartLens, ready, rendered, playing || player.playWhenReady, sdr != null) ||
        failed || finished
    ) return null
    val timestamp = texture?.takeIf { it.isAvailable }?.surfaceTexture?.timestamp?.takeIf { it != 0L } ?: return null
    return SmartLensVideoFrame(timestamp, analysisPosition.generation)
}

@RequiresApi(33)
private fun ViewerVideoState.captureFrame(key: SmartLensVideoFrame, aspect: Float): Bitmap? {
    val view = texture ?: return null
    if (frameKey() != key || view.width <= 0 || view.height <= 0 ||
        kotlin.math.abs(view.width.toFloat() / view.height - aspect) > aspect * 0.02f
    ) return null
    val source = sourceFrameSize ?: return null
    val capture = viewerFit(
        Size(minOf(view.width, source.width).toFloat(), minOf(view.height, source.height).toFloat()),
        aspect,
    )
    val size = viewerDecodeSize(
        capture.width.roundToInt().coerceAtLeast(1),
        capture.height.roundToInt().coerceAtLeast(1),
        524_288,
    )
    val bitmap = view.getBitmap(size.width, size.height) ?: return null
    if (frameKey() == key) return bitmap
    bitmap.recycle()
    return null
}

@RequiresApi(33)
private fun captureSmartLensAnimation(drawable: AnimatedImageDrawable): Bitmap {
    check(!drawable.isRunning)
    val bounds = drawable.bounds
    check(!bounds.isEmpty)
    val size = viewerDecodeSize(drawable.intrinsicWidth, drawable.intrinsicHeight, 524_288)
    val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(bitmap)
        canvas.scale(size.width.toFloat() / bounds.width(), size.height.toFloat() / bounds.height())
        canvas.translate(-bounds.left.toFloat(), -bounds.top.toFloat())
        drawable.draw(canvas)
        return bitmap
    } catch (error: Throwable) {
        bitmap.recycle()
        throw error
    }
}

internal data class SmartLensUi(
    val control: SmartLensControl,
    val models: Set<SmartLensMode>,
    val availability: Int?,
    val area: SmartLensArea?,
    val circle: SmartLensCircle?,
    val result: SmartLensResult?,
    val selectionApplied: Boolean,
    val showProgressOnCircle: Boolean,
    val apply: () -> Unit,
)

@Composable
@RequiresApi(33)
internal fun rememberSmartLens(
    item: AlbumMedia,
    video: ViewerVideoState?,
    photo: Bitmap?,
    animation: AnimatedImageDrawable?,
    animationPaused: Boolean,
    detailOnly: Boolean,
    viewport: Size,
    fit: Size,
    transform: ViewerTransform,
    transforming: Boolean,
    compareOriginal: Boolean,
): SmartLensUi {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalView.current.findViewTreeLifecycleOwner()?.lifecycle
    val control = remember(item.cover, video, animation) { SmartLensControl() }
    var models by remember(context) { mutableStateOf<Map<SmartLensMode, SmartLensModel>>(emptyMap()) }
    var foreground by remember(lifecycle) { mutableStateOf(lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true) }
    var stableFrame by remember(video) { mutableStateOf<SmartLensVideoFrame?>(null) }
    // No model data is read here. The small descriptors let the panel reflect APK availability.
    LaunchedEffect(context) { models = withContext(Dispatchers.IO) { readSmartLensModels(context) } }
    LaunchedEffect(video, foreground, control.mode, video?.userPausedForSmartLens, video?.ready, video?.analysisPosition) {
        stableFrame = null
        val currentVideo = video ?: return@LaunchedEffect
        if (!foreground || !currentVideo.userPausedForSmartLens || control.mode == SmartLensMode.Off) return@LaunchedEffect
        // Require the paused texture timestamp to remain stable while the last submitted frame settles.
        while (true) {
            val previous = withContext(Dispatchers.Main.immediate) { currentVideo.frameKey() }
            delay(100)
            val current = withContext(Dispatchers.Main.immediate) { currentVideo.frameKey() }
            if (current != stableFrame) stableFrame = current?.takeIf { it == previous }
        }
    }
    DisposableEffect(control, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) foreground = true
            if (event == Lifecycle.Event.ON_PAUSE) {
                foreground = false
                control.clear()
                requestSmartLensInferenceRelease()
            }
        }
        val memory = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                    control.clear()
                    requestSmartLensInferenceRelease()
                }
            }
            override fun onLowMemory() {
                control.clear()
                requestSmartLensInferenceRelease()
            }
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        }
        val power = if (Build.VERSION.SDK_INT >= 33) context.getSystemService(PowerManager::class.java) else null
        val thermalListener = if (Build.VERSION.SDK_INT >= 33) {
            PowerManager.OnThermalStatusChangedListener { status ->
                if (status >= PowerManager.THERMAL_STATUS_SEVERE) control.clear()
                if (status > PowerManager.THERMAL_STATUS_LIGHT) requestSmartLensInferenceRelease()
            }.also { power?.addThermalStatusListener(context.mainExecutor, it) }
        } else null
        lifecycle?.addObserver(observer)
        context.registerComponentCallbacks(memory)
        onDispose {
            if (Build.VERSION.SDK_INT >= 33 && thermalListener != null) {
                power?.removeThermalStatusListener(thermalListener)
            }
            context.unregisterComponentCallbacks(memory)
            lifecycle?.removeObserver(observer)
            control.clear()
            requestSmartLensInferenceRelease()
        }
    }
    val circle = if (control.scope == SmartLensScope.Lens && control.mode != SmartLensMode.Off && !viewport.isEmpty()) {
        SmartLensCircle(
            Offset(viewport.width * control.center.x, viewport.height * control.center.y),
            minOf(viewport.width, viewport.height) * control.radius,
        )
    } else null
    val frame = stableFrame?.takeIf {
        video?.userPausedForSmartLens == true && video.ready && !video.playing &&
            video.analysisPosition.generation == it.seekGeneration
    }
    val availability = when {
        models.isEmpty() -> R.string.viewer_sr_models_missing
        (video != null || item.cover.isVideo) && frame == null -> R.string.viewer_sr_pause
        video == null && animation != null && !animationPaused -> R.string.viewer_sr_pause
        video == null && animation == null && photo == null -> R.string.viewer_sr_media_unsupported
        else -> null
    }
    val area = smartLensArea(viewport, fit, transform, circle)
    val request = control.request
    val completed = control.result
    val generation = control.generation
    val model = models[control.mode]
    val canRun = availability == null && foreground
    val viewportScope = control.scope == SmartLensScope.Viewport
    val requestedArea = if (viewportScope) area else request?.area
    val target = requestedArea?.takeIf { canRun && request != null && request.frame == frame }
    val waitForTransform = transforming
    val currentTarget by rememberUpdatedState(target)
    val currentCanRun by rememberUpdatedState(canRun)
    val currentWaitForTransform by rememberUpdatedState(waitForTransform)
    val currentFrame by rememberUpdatedState(frame)
    val currentAnimationPaused by rememberUpdatedState(animationPaused)
    LaunchedEffect(request, completed?.first, canRun, frame) {
        if ((request != null && (!canRun || request.frame != frame)) ||
            (completed != null && (!canRun || completed.first.frame != frame))
        ) control.clear()
    }
    LaunchedEffect(generation, target, waitForTransform, frame, model, detailOnly, animationPaused, video) {
        if (!viewportScope && waitForTransform && request != null && control.status.isWorking()) control.cancel()
        if (target == null || model == null || waitForTransform) return@LaunchedEffect
        control.update(generation, SmartLensStatus.Preparing)
        val work = currentCoroutineContext()[Job]
        var snapshot: Bitmap? = null
        try {
            if (viewportScope) delay(180)
            withContext(Dispatchers.IO) { checkSmartLensResources(context) }
            if (video != null || animation != null) {
                withContext(Dispatchers.Main.immediate) {
                    snapshot = if (video != null) {
                        frame?.let { video.captureFrame(it, fit.width / fit.height) }?.also { video.smartLensWork = work }
                    }
                    else animation?.let(::captureSmartLensAnimation)?.also { control.animationWork = work }
                }
                checkNotNull(snapshot)
            }
            val captured = snapshot
            val screen = Size(
                target.bounds.width * fit.width.roundToInt() * transform.scale,
                target.bounds.height * fit.height.roundToInt() * transform.scale,
            )
            val probe = if (BuildConfig.SMART_LENS_QNN_PROBE) {
                SmartLensMeasurement(null, requestedBackend = control.probeBackend, reuseSession = true, allowFallback = true)
            } else null
            runSmartLens(
                context, model, target, screen,
                measurement = probe,
                detailOnly = detailOnly,
                openSource = { if (captured != null) SmartLensFrame(captured) else
                    openSmartLensStill(context.contentResolver, item.cover.uri, item.mimeType) },
                progress = { value ->
                    withContext(Dispatchers.Main.immediate) {
                        if (video != null && video.frameKey() != frame) {
                            throw CancellationException("Paused video frame changed")
                        }
                        if (animation != null && video == null && (!currentAnimationPaused || animation.isRunning)) {
                            throw CancellationException("Animation resumed")
                        }
                        control.update(generation, value)
                    }
                },
                publish = { result ->
                    currentCanRun && !currentWaitForTransform && currentTarget == target &&
                        currentFrame == frame && (video == null || video.frameKey() == frame) &&
                        (animation == null || video != null || currentAnimationPaused && !animation.isRunning) &&
                        control.publish(generation, SmartLensApplication(target, frame), result)
                },
            )
            if (probe != null) control.recordProbeResult(generation, probe)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: SmartLensResourcesUnavailable) {
            control.update(generation, SmartLensStatus.Constrained)
        } catch (error: Exception) {
            viewerEnhancementFailure(error)
            control.update(generation, SmartLensStatus.Failed)
        } catch (error: OutOfMemoryError) {
            viewerEnhancementFailure(error)
            control.update(generation, SmartLensStatus.Constrained)
        } finally {
            snapshot?.recycle()
            if (video != null || animation != null) withContext(NonCancellable + Dispatchers.Main.immediate) {
                if (video != null && video.smartLensWork === work) video.smartLensWork = null
                if (control.animationWork === work) control.animationWork = null
            }
        }
    }
    val visible = completed?.takeIf { canRun && !compareOriginal && it.first.frame == frame }
    val reticle = circle?.takeIf { availability == null && !compareOriginal }
    return SmartLensUi(
        control, models.keys, availability, area, reticle, visible?.second,
        selectionApplied = visible != null && visible.first.area == area,
        showProgressOnCircle = reticle != null && target != null && target == area,
        apply = { if (canRun && area != null && (!transforming || viewportScope)) control.apply(SmartLensApplication(area, frame)) },
    )
}

internal fun SmartLensStatus.isWorking() = this == SmartLensStatus.Preparing || this == SmartLensStatus.Loading ||
    this is SmartLensStatus.Running || this == SmartLensStatus.Compositing
