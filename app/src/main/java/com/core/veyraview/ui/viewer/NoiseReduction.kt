package com.core.veyraview.ui.viewer

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.RenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.media3.common.Player
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import com.core.veyraview.BuildConfig
import com.core.veyraview.R
import com.core.veyraview.data.AlbumMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

// Amplification is reserved for quality comparisons until it has been validated on real media.
internal const val NoiseReductionMaxStrength = 1f

internal class NoiseReductionControl {
    private val generations = SmartLensGeneration()
    val generation get() = generations.current
    var requested by mutableStateOf(false)
        private set
    var status by mutableStateOf<SmartLensStatus>(SmartLensStatus.Idle)
        private set
    var strength by mutableFloatStateOf(0f)
        private set
    var result by mutableStateOf<SmartLensResult?>(null)
        private set
    private var activated = false

    fun select() {
        if (activated) return
        activated = true
        changeStrength(1f)
    }

    fun changeStrength(value: Float) {
        strength = value.coerceIn(0f, NoiseReductionMaxStrength)
        if (strength > 0f) activated = true
        if (strength > 0f && result == null && !requested) {
            generations.advance()
            requested = true
            status = SmartLensStatus.Preparing
        } else if (result != null) {
            status = if (strength > 0f) SmartLensStatus.Completed else SmartLensStatus.Idle
        }
    }

    fun cancel() {
        stop(SmartLensStatus.Cancelled)
        activated = false
    }

    fun reset() {
        stop(SmartLensStatus.Idle)
        activated = false
        // Leave the reusable result attached to this media until it is invalidated.
    }

    fun invalidate(reason: SmartLensStatus = SmartLensStatus.Idle) {
        reset()
        result = null
        status = reason
    }

    private fun stop(reason: SmartLensStatus) {
        generations.advance()
        requested = false
        strength = 0f
        status = reason
    }

    fun update(expected: Long, state: SmartLensStatus) {
        if (generations.accepts(expected)) status = state
    }

    fun fail(expected: Long, reason: SmartLensStatus) {
        if (generations.accepts(expected)) {
            stop(reason)
            activated = false
        }
    }

    fun publish(expected: Long, value: SmartLensResult): Boolean {
        if (!requested || !generations.accepts(expected)) return false
        result = value
        requested = false
        status = if (strength > 0f) SmartLensStatus.Completed else SmartLensStatus.Idle
        return true
    }
}

internal data class NoiseReductionUi(val control: NoiseReductionControl, val unavailable: Int?)

private data class NoiseVideoFrame(val timestamp: Long, val seekGeneration: Long)

@RequiresApi(33)
private fun ViewerVideoState.noiseFrame(): NoiseVideoFrame? {
    val player = player ?: return null
    if (!stableSmartLensVideo(!scrubbing, ready, rendered, playing || player.playWhenReady, sdr == true) ||
        failed || finished || player.playbackState != Player.STATE_READY
    ) return null
    val timestamp = texture?.takeIf { it.isAvailable }?.surfaceTexture?.timestamp?.takeIf { it != 0L } ?: return null
    if (timestamp == invalidNoiseTimestamp) return null
    return NoiseVideoFrame(timestamp, analysisPosition.generation)
}

@RequiresApi(33)
private fun ViewerVideoState.captureNoiseFrame(frame: NoiseVideoFrame, fit: Size): Bitmap? {
    val view = texture ?: return null
    val source = sourceFrameSize ?: return null
    if (noiseFrame() != frame || view.width <= 0 || view.height <= 0 || fit.isEmpty()) return null
    val aspect = fit.width / fit.height
    if (kotlin.math.abs(view.width.toFloat() / view.height - aspect) > aspect * 0.02f) return null
    val capture = viewerFit(Size(minOf(view.width, source.width).toFloat(), minOf(view.height, source.height).toFloat()), aspect)
    val size = viewerDecodeSize(capture.width.roundToInt().coerceAtLeast(1), capture.height.roundToInt().coerceAtLeast(1), 524_288)
    val bitmap = view.getBitmap(size.width, size.height) ?: return null
    if (noiseFrame() == frame) return bitmap
    bitmap.recycle()
    return null
}

@RequiresApi(33)
private fun captureNoiseAnimation(drawable: AnimatedImageDrawable): Bitmap {
    val bounds = drawable.bounds
    check(!drawable.isRunning && !bounds.isEmpty)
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

@Composable
@RequiresApi(33)
internal fun rememberNoiseReduction(
    item: AlbumMedia,
    video: ViewerVideoState?,
    photo: Bitmap?,
    photoSupported: Boolean,
    animation: AnimatedImageDrawable?,
    animationPaused: Boolean,
    fit: Size,
): NoiseReductionUi {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalView.current.findViewTreeLifecycleOwner()?.lifecycle
    var model by remember(context) { mutableStateOf<SmartLensModel?>(null) }
    var foreground by remember(lifecycle) {
        mutableStateOf(lifecycle == null || lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    val paused = video != null && !video.playing && !video.scrubbing && video.ready && video.rendered && !video.failed
    val frameGeneration = video?.analysisPosition?.generation
    var stableFrame by remember(video, foreground, frameGeneration, paused) { mutableStateOf<NoiseVideoFrame?>(null) }
    LaunchedEffect(context) { model = withContext(Dispatchers.IO) { readSmartLensModel(context) } }
    LaunchedEffect(video, foreground, frameGeneration, paused, video?.texture, video?.sdr) {
        if (video == null || !foreground || !paused || video.sdr != true) return@LaunchedEffect
        var previous: NoiseVideoFrame? = null
        while (true) {
            val frame = video.noiseFrame()
            stableFrame = frame?.takeIf { it == previous }
            previous = frame
            delay(100)
        }
    }
    val frame = stableFrame.takeIf { paused && it?.seekGeneration == frameGeneration }
    val control = remember(item.cover, photo, video, frame, foreground, animation, animationPaused) { NoiseReductionControl() }
    val unavailable = when {
        model == null -> R.string.viewer_sr_models_missing
        video != null && video.sdr == false -> R.string.viewer_sr_media_unsupported
        (video != null || item.cover.isVideo) && frame == null -> R.string.viewer_sr_pause
        video == null && animation != null && !animationPaused -> R.string.viewer_sr_pause
        video == null && animation == null && !photoSupported -> R.string.viewer_sr_media_unsupported
        fit.isEmpty() || !foreground -> R.string.viewer_sr_media_unsupported
        else -> null
    }
    val currentControl by rememberUpdatedState(control)
    val currentAnimationPaused by rememberUpdatedState(animationPaused)
    DisposableEffect(context, item.cover, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) foreground = true
            if (event == Lifecycle.Event.ON_PAUSE) {
                currentControl.invalidate()
                foreground = false
                requestSmartLensInferenceRelease()
            }
        }
        fun constrained() {
            currentControl.invalidate(SmartLensStatus.Constrained)
            requestSmartLensInferenceRelease()
        }
        val memory = object : ComponentCallbacks2 {
            @Suppress("DEPRECATION")
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) constrained()
            }
            override fun onLowMemory() = constrained()
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        }
        val power = context.getSystemService(PowerManager::class.java)
        val thermal = PowerManager.OnThermalStatusChangedListener { status ->
            if (status >= PowerManager.THERMAL_STATUS_SEVERE) constrained()
            else if (status > PowerManager.THERMAL_STATUS_LIGHT) requestSmartLensInferenceRelease()
        }
        power?.addThermalStatusListener(context.mainExecutor, thermal)
        lifecycle?.addObserver(observer)
        context.registerComponentCallbacks(memory)
        onDispose {
            power?.removeThermalStatusListener(thermal)
            lifecycle?.removeObserver(observer)
            context.unregisterComponentCallbacks(memory)
            requestSmartLensInferenceRelease()
        }
    }
    val request = control.generation.takeIf { control.requested && unavailable == null }
    val currentModel = model
    LaunchedEffect(control, request, currentModel) {
        if (request == null || currentModel == null) return@LaunchedEffect
        val work = currentCoroutineContext()[Job]
        var snapshot: Bitmap? = null
        try {
            withContext(Dispatchers.IO) { checkSmartLensResources(context) }
            if (video != null) {
                snapshot = frame?.let { video.captureNoiseFrame(it, fit) }
                checkNotNull(snapshot)
                video.smartLensWork = work
            } else if (animation != null) {
                snapshot = captureNoiseAnimation(animation)
            }
            val captured = snapshot
            val probe = if (BuildConfig.SMART_LENS_QNN_PROBE) {
                SmartLensMeasurement(null, requestedBackend = SmartLensBackend.QnnHtp, reuseSession = true, allowFallback = true)
            } else null
            runSmartLens(
                context, currentModel, fit,
                openSource = {
                    if (captured != null) SmartLensFrame(captured)
                    else openSmartLensStill(context.contentResolver, item.cover.uri, item.mimeType)
                },
                progress = { progress ->
                    withContext(Dispatchers.Main.immediate) {
                        if (video != null && video.noiseFrame() != frame ||
                            video == null && animation != null && (!currentAnimationPaused || animation.isRunning)
                        ) throw CancellationException("Frame changed")
                        control.update(request, progress)
                    }
                },
                measurement = probe,
                publish = { value ->
                    work?.isActive == true && currentControl === control &&
                        (video == null || video.noiseFrame() == frame) &&
                        (animation == null || video != null || currentAnimationPaused && !animation.isRunning) &&
                        control.publish(request, value)
                },
            )
        } catch (cancelled: CancellationException) {
            control.fail(request, SmartLensStatus.Cancelled)
            throw cancelled
        } catch (_: SmartLensResourcesUnavailable) {
            control.fail(request, SmartLensStatus.Constrained)
        } catch (error: Exception) {
            viewerEnhancementFailure(error)
            control.fail(request, SmartLensStatus.Failed)
        } catch (error: OutOfMemoryError) {
            viewerEnhancementFailure(error)
            control.fail(request, SmartLensStatus.Constrained)
        } finally {
            snapshot?.recycle()
            if (video != null && video.smartLensWork === work) video.smartLensWork = null
        }
    }
    return NoiseReductionUi(control, unavailable)
}

internal fun SmartLensStatus.isWorking() = this == SmartLensStatus.Preparing || this == SmartLensStatus.Loading ||
    this is SmartLensStatus.Running || this == SmartLensStatus.Compositing

@RequiresApi(33)
internal class NoiseReductionRenderer(bitmap: Bitmap) {
    private var lastWidth = 0
    private var lastHeight = 0
    private var lastStrength = 0f
    private var lastAdjustment: RenderEffect? = null
    private var lastEffect: RenderEffect? = null
    private val shader = RuntimeShader(NoiseShader).apply {
        setInputShader("enhanced", BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
        })
        setFloatUniform("textureSize", bitmap.width.toFloat(), bitmap.height.toFloat())
    }

    fun effect(width: Int, height: Int, strength: Float, adjustment: RenderEffect?): RenderEffect? {
        if (width <= 0 || height <= 0 || strength == 0f) return adjustment
        if (width == lastWidth && height == lastHeight && strength == lastStrength && adjustment === lastAdjustment) {
            return lastEffect
        }
        shader.setFloatUniform("sourceSize", width.toFloat(), height.toFloat())
        shader.setFloatUniform("strength", strength)
        val noise = AndroidRenderEffect.createRuntimeShaderEffect(shader, "source")
        val combined = if (adjustment == null) noise else
            AndroidRenderEffect.createChainEffect(adjustment.asAndroidRenderEffect(), noise)
        lastWidth = width
        lastHeight = height
        lastStrength = strength
        lastAdjustment = adjustment
        return combined.asComposeRenderEffect().also { lastEffect = it }
    }
}

private const val NoiseShader = """
    uniform shader source;
    uniform shader enhanced;
    uniform float2 sourceSize;
    uniform float2 textureSize;
    uniform float strength;

    half4 main(float2 p) {
        half4 original = source.eval(p);
        half4 ai = enhanced.eval(p / sourceSize * textureSize);
        if (original.a <= 0.0 || ai.a <= 0.0) return original;
        float3 base = float3(original.rgb) / float(original.a);
        float3 restored = float3(ai.rgb) / float(ai.a);
        float3 result = clamp(base + (restored - base) * strength, 0.0, 1.0);
        return half4(half3(result * float(original.a)), original.a);
    }
"""
