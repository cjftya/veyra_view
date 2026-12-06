package com.core.veyraview.ui.viewer

import android.content.ComponentCallbacks2
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AnimatedImageDrawable
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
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

private val SmartLensRadiusRange = 0.08f..0.40f

internal data class SmartLensVideoFrame(val timestamp: Long, val seekGeneration: Long)
internal data class SmartLensApplication(val area: SmartLensArea, val frame: SmartLensVideoFrame?)

internal class SmartLensControl {
    var animationWork: Job? = null
    private val generations = SmartLensGeneration()
    val generation get() = generations.current

    var mode by mutableStateOf(SmartLensMode.Off)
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

    fun selectScope(value: SmartLensScope) {
        if (value == scope) return
        clear()
        scope = value
    }

    fun resize(value: Float) {
        val next = value.coerceIn(SmartLensRadiusRange)
        if (next == radius) return
        radius = next
    }

    fun move(delta: Offset, viewport: Size) {
        val next = Offset(
            (center.x + delta.x / viewport.width).coerceIn(0f, 1f),
            (center.y + delta.y / viewport.height).coerceIn(0f, 1f),
        )
        if (next == center) return
        center = next
    }

    fun apply(application: SmartLensApplication) {
        generations.advance()
        request = application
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
            }
        }
        val memory = object : ComponentCallbacks2 {
            override fun onTrimMemory(level: Int) {
                if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) control.clear()
            }
            override fun onLowMemory() { control.clear() }
            override fun onConfigurationChanged(newConfig: Configuration) = Unit
        }
        lifecycle?.addObserver(observer)
        context.registerComponentCallbacks(memory)
        onDispose {
            context.unregisterComponentCallbacks(memory)
            lifecycle?.removeObserver(observer)
            control.clear()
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
    val waitForTransform = viewportScope && transforming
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
            runSmartLens(
                context, model, target, screen,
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
        apply = { if (canRun && area != null) control.apply(SmartLensApplication(area, frame)) },
    )
}

@Composable
internal fun SmartLensControls(ui: SmartLensUi) {
    val state = ui.control
    var expanded by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) { Text(stringResource(R.string.viewer_sr_title)) }
    if (!expanded) return
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        SmartLensMode.entries.forEach { mode ->
            val label = when (mode) {
                SmartLensMode.Off -> R.string.viewer_sr_off
                SmartLensMode.Fast -> R.string.viewer_sr_fast
                SmartLensMode.Ultra -> R.string.viewer_sr_ultra
            }
            FilterChip(
                selected = mode == state.mode,
                enabled = mode == SmartLensMode.Off || mode in ui.models,
                onClick = { state.selectMode(mode) },
                label = { Text(stringResource(label)) },
            )
        }
    }
    val description = when (state.mode) {
        SmartLensMode.Fast -> R.string.viewer_sr_fast_description
        SmartLensMode.Ultra -> R.string.viewer_sr_ultra_description
        SmartLensMode.Off -> null
    }
    description?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
    if (ui.availability != null) Text(stringResource(ui.availability), style = MaterialTheme.typography.bodySmall)
    if (state.mode == SmartLensMode.Off) return
    Row {
        TextButton(enabled = state.scope != SmartLensScope.Lens, onClick = { state.selectScope(SmartLensScope.Lens) }) {
            Text(stringResource(R.string.viewer_sr_lens))
        }
        TextButton(enabled = state.scope != SmartLensScope.Viewport, onClick = { state.selectScope(SmartLensScope.Viewport) }) {
            Text(stringResource(R.string.viewer_sr_full))
        }
        TextButton(
            enabled = ui.area != null && ui.availability == null && !state.status.isWorking(),
            onClick = ui.apply,
        ) { Text(stringResource(R.string.viewer_sr_apply)) }
    }
}

internal fun SmartLensStatus.isWorking() = this == SmartLensStatus.Preparing || this == SmartLensStatus.Loading ||
    this is SmartLensStatus.Running || this == SmartLensStatus.Compositing

@Composable
internal fun SmartLensProgress(ui: SmartLensUi, modifier: Modifier = Modifier) {
    val status = ui.control.status
    val label = when (status) {
        SmartLensStatus.Preparing -> stringResource(R.string.viewer_sr_prepare)
        SmartLensStatus.Loading -> stringResource(R.string.viewer_sr_load)
        is SmartLensStatus.Running -> stringResource(R.string.viewer_sr_tiles, status.done, status.total)
        SmartLensStatus.Compositing -> stringResource(R.string.viewer_sr_compose)
        SmartLensStatus.Failed -> stringResource(R.string.viewer_sr_failed)
        SmartLensStatus.Constrained -> stringResource(R.string.viewer_sr_resources)
        else -> return
    }
    Column(modifier.viewerControlBackground().padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!ui.showProgressOnCircle && status.isWorking()) {
            if (status is SmartLensStatus.Running) {
                LinearProgressIndicator(progress = { status.done.toFloat() / status.total })
            } else LinearProgressIndicator()
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Text(label, color = Color.White, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = ui.control::cancel) {
                Text(stringResource(if (status.isWorking()) R.string.viewer_sr_cancel else R.string.viewer_adjust_close))
            }
        }
    }
}

@Composable
internal fun SmartLensReticle(ui: SmartLensUi, viewport: Size) {
    val circle = ui.circle ?: return
    val status = ui.control.status
    val running = status as? SmartLensStatus.Running
    val color = if (ui.selectionApplied) Color(0xFFB2D8FF) else Color.White
    val label = stringResource(R.string.viewer_sr_move)
    val sizeLabel = stringResource(R.string.viewer_sr_size)
    val applied = stringResource(R.string.viewer_sr_applied)
    val density = LocalDensity.current
    val handleRadius = with(density) { 20.dp.toPx() }
    val diameter = with(density) { (circle.radius * 2).toDp() }
    val resizeDirection = if (circle.center.x <= viewport.width / 2) 1f else -1f
    val insetX = minOf(handleRadius, viewport.width / 2)
    val insetY = minOf(handleRadius, viewport.height / 2)
    val handle = Offset(
        (circle.center.x + resizeDirection * circle.radius).coerceIn(insetX, viewport.width - insetX),
        circle.center.y.coerceIn(insetY, viewport.height - insetY),
    )
    val showProgress = ui.showProgressOnCircle && status.isWorking()
    val spinning = showProgress && running == null
    val startAngle = if (spinning) {
        val angle by rememberInfiniteTransition(label = "Lens loading").animateFloat(
            0f, 360f, infiniteRepeatable(tween(850, easing = LinearEasing)), label = "Lens arc",
        )
        angle
    } else 0f
    Box(Modifier.fillMaxSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = Stroke(width = 2.dp.toPx())
            drawCircle(Color.Black.copy(alpha = 0.6f), circle.radius, circle.center, style = Stroke(4.dp.toPx()))
            drawCircle(color.copy(alpha = 0.75f), circle.radius, circle.center, style = stroke)
            if (showProgress) {
                val sweep = running?.let { 360f * it.done / it.total } ?: 64f
                drawArc(
                    Color(0xFFB2D8FF), startAngle - 90f, sweep, false,
                    circle.center - Offset(circle.radius, circle.radius),
                    Size(circle.radius * 2, circle.radius * 2), style = Stroke(4.dp.toPx()),
                )
            }
            drawCircle(Color.Black.copy(alpha = 0.55f), 4.dp.toPx(), circle.center)
            drawCircle(color, 2.dp.toPx(), circle.center)
            drawCircle(Color.Black.copy(alpha = 0.75f), 9.dp.toPx(), handle)
            drawCircle(color, 7.dp.toPx(), handle, style = stroke)
            drawLine(color, handle - Offset(3.dp.toPx(), 0f), handle + Offset(3.dp.toPx(), 0f), stroke.width)
        }
        Box(
            Modifier.absoluteOffset {
                IntOffset((circle.center.x - circle.radius).roundToInt(), (circle.center.y - circle.radius).roundToInt())
            }.size(diameter).clip(CircleShape).semantics {
                contentDescription = label
                if (ui.selectionApplied) stateDescription = applied
            }.pointerInput(ui.control, viewport) {
                detectDragGestures { change, delta ->
                    change.consume()
                    ui.control.move(delta, viewport)
                }
            },
        )
        Box(
            Modifier.absoluteOffset {
                IntOffset((handle.x - handleRadius).roundToInt(), (handle.y - handleRadius).roundToInt())
            }.size(40.dp).semantics {
                contentDescription = sizeLabel
                progressBarRangeInfo = ProgressBarRangeInfo(ui.control.radius, SmartLensRadiusRange)
                setProgress { value ->
                    ui.control.resize(value)
                    true
                }
            }.pointerInput(ui.control, viewport, resizeDirection) {
                val shortEdge = minOf(viewport.width, viewport.height)
                detectDragGestures { change, delta ->
                    change.consume()
                    ui.control.resize(ui.control.radius + resizeDirection * delta.x / shortEdge)
                }
            },
        )
    }
}
