package com.core.veyraview.ui.viewer

import android.app.Activity
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.drawable.Animatable as DrawableAnimatable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.util.Size as AndroidSize
import android.widget.ImageView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import com.core.veyraview.R
import com.core.veyraview.data.AlbumMedia
import com.core.veyraview.ui.gallery.GalleryBackground
import com.core.veyraview.ui.gallery.rememberGalleryThumbnail
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val DefaultViewerTransform = ViewerTransform()

internal data class ViewerReturnTarget(val bounds: Rect?)

private class ViewerGesture {
    var transform by mutableStateOf(DefaultViewerTransform)
    var transforming by mutableStateOf(false)
    var zoomTarget by mutableStateOf<Float?>(null)
    var zoomJob: Job? = null

    fun cancelZoom() {
        zoomJob?.cancel()
        zoomTarget = null
    }
}

@Composable
internal fun MediaViewer(
    media: List<AlbumMedia>,
    startIndex: Int,
    preview: Bitmap?,
    sourceBounds: Rect?,
    returnTarget: ViewerReturnTarget?,
    onBack: (String?) -> Unit,
    onClosed: () -> Unit,
) {
    val pager = rememberPagerState(initialPage = startIndex) { media.size }
    val settledUri = media.getOrNull(pager.settledPage)?.cover?.uri
    val gesture = remember(settledUri) { ViewerGesture() }
    var controlsVisible by rememberSaveable { mutableStateOf(false) }
    var closingUri by remember { mutableStateOf<String?>(null) }
    var closing by remember { mutableStateOf(false) }
    val close = {
        if (!closing) {
            val uri = media.getOrNull(pager.currentPage)?.cover?.uri?.toString()
            closing = true
            closingUri = uri
            gesture.cancelZoom()
            onBack(uri)
        }
    }
    BackHandler(onBack = close)

    var rootOrigin by remember { mutableStateOf<Offset?>(null) }
    val entry = remember { Animatable(if (sourceBounds == null) 1f else 0f) }
    val entering by remember { derivedStateOf { entry.value < 1f } }
    val showControls = controlsVisible && !entering && !closing
    ViewerSystemBars(navigationVisible = showControls)

    val exit = remember { Animatable(0f) }
    val onExitFinished by rememberUpdatedState(onClosed)
    LaunchedEffect(returnTarget, entering) {
        if (returnTarget != null && !entering) {
            val destinationPage = media.indexOfFirst { it.cover.uri.toString() == closingUri }
            if (destinationPage >= 0 && (pager.isScrollInProgress || pager.settledPage != destinationPage)) {
                pager.scrollToPage(destinationPage)
            }
            exit.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
            onExitFinished()
        }
    }
    LaunchedEffect(rootOrigin) {
        if (rootOrigin != null && entry.value < 1f) {
            entry.animateTo(1f, tween(360, easing = CubicBezierEasing(0.55f, 0f, 0.18f, 1f)))
        }
    }
    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned { rootOrigin = it.positionInRoot() }
            .drawBehind { drawRect(GalleryBackground, alpha = entry.value * (1f - exit.value)) },
    ) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize(),
            key = { media[it].cover.uri.toString() },
            userScrollEnabled = !entering && !closing && !gesture.transform.isZoomed &&
                !gesture.transforming && gesture.zoomTarget == null,
        ) { page ->
            val active = page == pager.settledPage
            val item = media[page]
            ViewerPage(
                item = item,
                preview = preview.takeIf { page == startIndex },
                active = active,
                canTransform = active && !entering && !closing && !pager.isScrollInProgress,
                gesture = gesture,
                entryBounds = if (entering && page == startIndex) {
                    rootOrigin?.let { sourceBounds?.translate(-it) }
                } else null,
                entryProgress = { entry.value },
                exitBounds = if (closing && item.cover.uri.toString() == closingUri) {
                    rootOrigin?.let { returnTarget?.bounds?.translate(-it) }
                } else null,
                exitProgress = { exit.value },
                entryPending = entering && rootOrigin == null,
                showOverlays = !entering && !closing,
                controlsVisible = controlsVisible,
                onTap = { controlsVisible = !controlsVisible },
            )
        }
        if (showControls) {
            ViewerToolbar(pager.currentPage + 1, media.size, close, Modifier.align(Alignment.TopCenter))
        }
    }
}

@Composable
private fun ViewerPage(
    item: AlbumMedia,
    preview: Bitmap?,
    active: Boolean,
    canTransform: Boolean,
    gesture: ViewerGesture,
    entryBounds: Rect?,
    entryProgress: () -> Float,
    exitBounds: Rect?,
    exitProgress: () -> Float,
    entryPending: Boolean,
    showOverlays: Boolean,
    controlsVisible: Boolean,
    onTap: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val context = LocalContext.current
        val viewport = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val previewSize = remember(viewport) {
            AndroidSize(constraints.maxWidth.coerceIn(1, 720), constraints.maxHeight.coerceIn(1, 720))
        }
        val thumbnail = preview ?: rememberGalleryThumbnail(item.cover, previewSize)
        val original = if (active && !item.cover.isVideo) {
            key(item.cover) {
                produceState<Result<Drawable>?>(null) {
                    val decoded = decodeViewerImage(context.contentResolver, item.cover.uri)
                    value = if (decoded != null) Result.success(decoded) else Result.failure(IllegalStateException())
                }.value
            }
        } else null
        val drawable = original?.getOrNull()
        val video = if (active && item.cover.isVideo) rememberViewerVideo(item.cover.uri) else null
        val videoAspect = video?.aspectRatio
        val aspect = when {
            videoAspect != null -> videoAspect
            drawable != null && drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0 ->
                drawable.intrinsicWidth.toFloat() / drawable.intrinsicHeight
            thumbnail != null -> thumbnail.width.toFloat() / thumbnail.height
            else -> item.aspectRatio
        }.takeIf { it.isFinite() && it > 0f } ?: 1f
        val fitted = viewerFit(viewport, aspect)
        val density = LocalDensity.current
        val currentViewport by rememberUpdatedState(viewport)
        val currentFit by rememberUpdatedState(fitted)
        val currentOnTap by rememberUpdatedState(onTap)
        val scope = rememberCoroutineScope()
        val entryTransform = remember(entryBounds, viewport, fitted) {
            entryBounds?.let { viewerThumbnailTransform(it, viewport, fitted) } ?: DefaultViewerTransform
        }
        val exitTransform = remember(exitBounds, viewport, fitted) {
            exitBounds?.let { viewerThumbnailTransform(it, viewport, fitted) }
        }

        LaunchedEffect(active, fitted, viewport) {
            if (active && gesture.transform.isZoomed) {
                val transform = gesture.transform
                gesture.transform = transform.move(transform.scale, Offset(viewport.width / 2, viewport.height / 2), Offset.Zero, viewport, fitted)
            }
        }
        Box(
            Modifier.fillMaxSize()
                .pointerInput(canTransform, gesture) {
                    if (!canTransform) return@pointerInput
                    detectTapGestures(
                        onTap = { currentOnTap() },
                        onDoubleTap = { origin ->
                            val intendedScale = gesture.zoomTarget ?: gesture.transform.scale
                            val target = if (intendedScale > ViewerBaseScale) ViewerBaseScale else ViewerDoubleTapScale
                            val initial = gesture.transform
                            val destination = initial.move(target, origin, Offset.Zero, currentViewport, currentFit)
                            gesture.cancelZoom()
                            gesture.zoomTarget = target
                            gesture.zoomJob = scope.launch {
                                animate(0f, 1f, animationSpec = tween(240, easing = FastOutSlowInEasing)) { fraction, _ ->
                                    gesture.transform = initial.interpolate(destination, fraction)
                                        .bounded(currentViewport, currentFit)
                                }
                                gesture.zoomTarget = null
                            }
                        },
                    )
                }
                .pointerInput(canTransform, gesture) {
                    if (!canTransform) return@pointerInput
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var panDistance = Offset.Zero
                        try {
                            do {
                                val event = awaitPointerEvent()
                                if (event.changes.any { it.isConsumed && it.position != it.previousPosition }) break
                                val pointers = event.changes.count { it.pressed }
                                val pan = event.calculatePan()
                                panDistance += pan
                                val draggingZoomedImage = gesture.transform.isZoomed && panDistance.getDistance() > viewConfiguration.touchSlop
                                if (!gesture.transforming && (pointers > 1 || draggingZoomedImage)) {
                                    gesture.cancelZoom()
                                    gesture.transforming = true
                                }
                                if (gesture.transforming) {
                                    val anchor = event.calculateCentroid(useCurrent = false)
                                    if (anchor.isSpecified) {
                                        val zoom = gesture.transform.scale * event.calculateZoom()
                                        gesture.transform = gesture.transform.move(zoom, anchor, pan, currentViewport, currentFit)
                                    }
                                    event.changes.forEach {
                                        if (it.positionChanged() || (it.pressed && !it.previousPressed)) it.consume()
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                        } finally {
                            gesture.transforming = false
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                with(density) { Modifier.size(fitted.width.toDp(), fitted.height.toDp()) }
                    .graphicsLayer {
                        val current = if (active) gesture.transform else DefaultViewerTransform
                        val closingProgress = exitProgress()
                        val transform = when {
                            entryBounds != null -> entryTransform.interpolate(DefaultViewerTransform, entryProgress())
                            exitTransform != null -> current.interpolate(exitTransform, closingProgress)
                            else -> current
                        }
                        alpha = when {
                            entryPending -> 0f
                            exitTransform != null -> ((1f - closingProgress) / 0.25f).coerceAtMost(1f)
                            else -> 1f - closingProgress
                        }
                        scaleX = transform.scale
                        scaleY = transform.scale
                        translationX = transform.offset.x
                        translationY = transform.offset.y
                    },
                contentAlignment = Alignment.Center,
            ) {
                when (drawable) {
                    is BitmapDrawable -> ViewerBitmap(drawable.bitmap, item.name)
                    null -> if (thumbnail != null) ViewerBitmap(thumbnail, item.name)
                    else -> AnimatedViewerImage(drawable, item.name)
                }
                if (video != null) ViewerVideoSurface(video)
            }
            if (showOverlays) {
                if (video != null) ViewerVideoControls(video, controlsVisible)
                if (original?.isFailure == true || video?.failed == true) {
                    ViewerStatus(Modifier.align(Alignment.BottomCenter))
                } else if (active && original == null && thumbnail == null && !item.cover.isVideo) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp))
                }
            }
        }
    }
}

@Composable
private fun ViewerBitmap(bitmap: Bitmap, name: String) {
    Image(bitmap.asImageBitmap(), contentDescription = name, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
}

@Composable
private fun AnimatedViewerImage(drawable: Drawable, name: String) {
    val lifecycle = LocalView.current.findViewTreeLifecycleOwner()?.lifecycle
    DisposableEffect(drawable, lifecycle) {
        val animation = drawable as? DrawableAnimatable
        fun sync() {
            if (lifecycle == null || lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) animation?.start()
            else animation?.stop()
        }
        val observer = LifecycleEventObserver { _, _ -> sync() }
        lifecycle?.addObserver(observer)
        sync()
        onDispose {
            lifecycle?.removeObserver(observer)
            animation?.stop()
        }
    }
    AndroidView(
        factory = { ImageView(it).apply { scaleType = ImageView.ScaleType.FIT_CENTER } },
        update = { view ->
            if (view.drawable !== drawable) view.setImageDrawable(drawable)
            view.contentDescription = name
        },
        modifier = Modifier.fillMaxSize(),
    )
}

@Composable
internal fun ViewerStatus(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.viewer_load_error),
        modifier = modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(20.dp),
        color = Color.White,
        style = MaterialTheme.typography.bodyMedium,
    )
}

@Composable
private fun ViewerToolbar(position: Int, count: Int, onBack: () -> Unit, modifier: Modifier) {
    val label = stringResource(R.string.viewer_back)
    Row(
        modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = label }) {
            Canvas(Modifier.size(24.dp)) {
                val rtl = layoutDirection == LayoutDirection.Rtl
                val left = size.width * 0.2f
                val right = size.width - left
                val tip = if (rtl) right else left
                val wing = if (rtl) size.width * 0.55f else size.width * 0.45f
                val stroke = 2.dp.toPx()
                drawLine(Color.White, Offset(left, center.y), Offset(right, center.y), stroke, StrokeCap.Round)
                drawLine(Color.White, Offset(tip, center.y), Offset(wing, size.height * 0.25f), stroke, StrokeCap.Round)
                drawLine(Color.White, Offset(tip, center.y), Offset(wing, size.height * 0.75f), stroke, StrokeCap.Round)
            }
        }
        Text(stringResource(R.string.album_position, position, count), Modifier.padding(end = 12.dp), color = Color.White)
    }
}

@Suppress("DEPRECATION")
@Composable
private fun ViewerSystemBars(navigationVisible: Boolean) {
    val view = LocalView.current
    val window = remember(view) {
        generateSequence(view.context) { context ->
            (context as? ContextWrapper)?.baseContext?.takeUnless { it === context }
        }.filterIsInstance<Activity>().firstOrNull()?.window
    }
    val status = WindowInsetsCompat.Type.statusBars()
    val nav = WindowInsetsCompat.Type.navigationBars()
    DisposableEffect(view, window) {
        val controller = ViewCompat.getWindowInsetsController(view) ?: return@DisposableEffect onDispose {}
        val original = ViewCompat.getRootWindowInsets(view)
        val previousBehavior = controller.systemBarsBehavior
        val previousContrast = if (Build.VERSION.SDK_INT >= 29) {
            window?.isNavigationBarContrastEnforced?.also { window.isNavigationBarContrastEnforced = false }
        } else null

        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(status)
        onDispose {
            if (Build.VERSION.SDK_INT >= 29 && window != null && previousContrast != null) {
                window.isNavigationBarContrastEnforced = previousContrast
            }
            controller.systemBarsBehavior = previousBehavior
            if (original?.isVisible(status) != false) controller.show(status) else controller.hide(status)
            if (original?.isVisible(nav) != false) controller.show(nav) else controller.hide(nav)
        }
    }
    LaunchedEffect(view, navigationVisible) {
        val controller = ViewCompat.getWindowInsetsController(view) ?: return@LaunchedEffect
        if (navigationVisible) controller.show(nav) else controller.hide(nav)
    }
}
