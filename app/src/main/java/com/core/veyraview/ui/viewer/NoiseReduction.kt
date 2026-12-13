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
import com.core.veyraview.R
import com.core.veyraview.data.AlbumMedia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal class NoiseReductionControl {
    private val generations = QualityEnhancementGeneration()
    val generation get() = generations.current
    var requested by mutableStateOf(false)
        private set
    var status by mutableStateOf<QualityEnhancementStatus>(QualityEnhancementStatus.Idle)
        private set
    var result by mutableStateOf<QualityEnhancementResult?>(null)
        private set

    fun start() {
        if (requested) return
        generations.advance()
        result = null
        requested = true
        status = QualityEnhancementStatus.Preparing
    }

    fun cancel() = invalidate(QualityEnhancementStatus.Cancelled)

    fun reset() = invalidate()

    fun invalidate(reason: QualityEnhancementStatus = QualityEnhancementStatus.Idle) {
        generations.advance()
        requested = false
        result = null
        status = reason
    }

    fun update(expected: Long, state: QualityEnhancementStatus) {
        if (requested && generations.accepts(expected)) status = state
    }

    fun fail(expected: Long, reason: QualityEnhancementStatus) {
        if (requested && generations.accepts(expected)) invalidate(reason)
    }

    fun publish(expected: Long, value: QualityEnhancementResult): Boolean {
        if (!requested || !generations.accepts(expected)) return false
        result = value
        requested = false
        status = QualityEnhancementStatus.Completed
        return true
    }
}

internal data class NoiseReductionUi(val control: NoiseReductionControl, val unavailable: Int?)

private data class NoiseVideoFrame(val timestamp: Long, val seekGeneration: Long)

@RequiresApi(33)
private fun ViewerVideoState.noiseFrame(): NoiseVideoFrame? {
    val player = player ?: return null
    if (!stableQualityEnhancementVideo(!scrubbing, ready, rendered, playing || player.playWhenReady, sdr == true) ||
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
    var model by remember(context) { mutableStateOf<QualityEnhancementModel?>(null) }
    var foreground by remember(lifecycle) {
        mutableStateOf(lifecycle == null || lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    val paused = video != null && !video.playing && !video.scrubbing && video.ready && video.rendered && !video.failed
    val frameGeneration = video?.analysisPosition?.generation
    var stableFrame by remember(video, foreground, frameGeneration, paused) { mutableStateOf<NoiseVideoFrame?>(null) }
    LaunchedEffect(context) { model = withContext(Dispatchers.IO) { readQualityEnhancementModel(context) } }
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
                requestQualityEnhancementInferenceRelease()
            }
        }
        fun constrained() {
            currentControl.invalidate(QualityEnhancementStatus.Constrained)
            requestQualityEnhancementInferenceRelease()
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
            else if (status > PowerManager.THERMAL_STATUS_LIGHT) requestQualityEnhancementInferenceRelease()
        }
        power?.addThermalStatusListener(context.mainExecutor, thermal)
        lifecycle?.addObserver(observer)
        context.registerComponentCallbacks(memory)
        onDispose {
            power?.removeThermalStatusListener(thermal)
            lifecycle?.removeObserver(observer)
            context.unregisterComponentCallbacks(memory)
            requestQualityEnhancementInferenceRelease()
        }
    }
    val request = control.generation.takeIf { control.requested && unavailable == null }
    val currentModel = model
    LaunchedEffect(control, request, currentModel) {
        if (request == null || currentModel == null) return@LaunchedEffect
        val work = currentCoroutineContext()[Job]
        var snapshot: Bitmap? = null
        try {
            withContext(Dispatchers.IO) { checkQualityEnhancementResources(context) }
            if (video != null) {
                snapshot = frame?.let { video.captureNoiseFrame(it, fit) }
                checkNotNull(snapshot)
                video.qualityEnhancementWork = work
            } else if (animation != null) {
                snapshot = captureNoiseAnimation(animation)
            }
            val captured = snapshot
            runQualityEnhancement(
                context, currentModel, fit,
                openSource = {
                    if (captured != null) QualityEnhancementFrame(captured)
                    else openQualityEnhancementStill(context.contentResolver, item.cover.uri, item.mimeType)
                },
                progress = { progress ->
                    withContext(Dispatchers.Main.immediate) {
                        if (video != null && video.noiseFrame() != frame ||
                            video == null && animation != null && (!currentAnimationPaused || animation.isRunning)
                        ) throw CancellationException("Frame changed")
                        control.update(request, progress)
                    }
                },
                preferAccelerator = true,
                publish = { value ->
                    work?.isActive == true && currentControl === control &&
                        (video == null || video.noiseFrame() == frame) &&
                        (animation == null || video != null || currentAnimationPaused && !animation.isRunning) &&
                        control.publish(request, value)
                },
            )
        } catch (cancelled: CancellationException) {
            control.fail(request, QualityEnhancementStatus.Cancelled)
            throw cancelled
        } catch (_: QualityEnhancementResourcesUnavailable) {
            control.fail(request, QualityEnhancementStatus.Constrained)
        } catch (error: Exception) {
            viewerEnhancementFailure(error)
            control.fail(request, QualityEnhancementStatus.Failed)
        } catch (error: OutOfMemoryError) {
            viewerEnhancementFailure(error)
            control.fail(request, QualityEnhancementStatus.Constrained)
        } finally {
            snapshot?.recycle()
            if (video != null && video.qualityEnhancementWork === work) video.qualityEnhancementWork = null
        }
    }
    return NoiseReductionUi(control, unavailable)
}

internal fun QualityEnhancementStatus.isWorking() = this == QualityEnhancementStatus.Preparing || this == QualityEnhancementStatus.Loading ||
    this is QualityEnhancementStatus.Running || this == QualityEnhancementStatus.Compositing

@RequiresApi(33)
internal class NoiseReductionRenderer(bitmap: Bitmap) {
    private var lastWidth = 0
    private var lastHeight = 0
    private var lastAdjustment: RenderEffect? = null
    private var lastEffect: RenderEffect? = null
    private val shader = RuntimeShader(NoiseShader).apply {
        setInputShader("enhanced", BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
        })
        setFloatUniform("textureSize", bitmap.width.toFloat(), bitmap.height.toFloat())
    }

    fun effect(width: Int, height: Int, adjustment: RenderEffect?): RenderEffect? {
        if (width <= 0 || height <= 0) return adjustment
        if (width == lastWidth && height == lastHeight && adjustment === lastAdjustment) {
            return lastEffect
        }
        shader.setFloatUniform("sourceSize", width.toFloat(), height.toFloat())
        val noise = AndroidRenderEffect.createRuntimeShaderEffect(shader, "source")
        val combined = if (adjustment == null) noise else
            AndroidRenderEffect.createChainEffect(adjustment.asAndroidRenderEffect(), noise)
        lastWidth = width
        lastHeight = height
        lastAdjustment = adjustment
        return combined.asComposeRenderEffect().also { lastEffect = it }
    }
}

private const val NoiseShader = """
    uniform shader source;
    uniform shader enhanced;
    uniform float2 sourceSize;
    uniform float2 textureSize;

    half4 main(float2 p) {
        half4 original = source.eval(p);
        half4 ai = enhanced.eval(p / sourceSize * textureSize);
        if (original.a <= 0.0 || ai.a <= 0.0) return original;
        float3 restored = clamp(float3(ai.rgb) / float(ai.a), 0.0, 1.0);
        return half4(half3(restored * float(original.a)), original.a);
    }
"""
