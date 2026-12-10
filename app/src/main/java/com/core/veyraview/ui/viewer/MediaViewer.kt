package com.core.veyraview.ui.viewer

import android.app.Activity
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.drawable.Animatable as DrawableAnimatable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.util.Size as AndroidSize
import android.view.Window
import android.widget.ImageView
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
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
import com.core.veyraview.data.MotionPhotoVideo
import com.core.veyraview.data.canContainMotionPhoto
import com.core.veyraview.data.hasHdrEncoding
import com.core.veyraview.data.readMotionPhotoVideo
import com.core.veyraview.ui.MotionIconButton
import com.core.veyraview.ui.rememberMediaThumbnail
import com.core.veyraview.ui.theme.GalleryBackground
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val DefaultViewerTransform = ViewerTransform()

internal data class ViewerReturnTarget(val bounds: Rect?)

private class ViewerGesture {
    var transform by mutableStateOf(DefaultViewerTransform)
    var transforming by mutableStateOf(false)
    var zoomTarget by mutableStateOf<Float?>(null)
    var zoomJob: Job? = null

    fun cancelZoom() {
        zoomJob?.cancel()
        zoomJob = null
        zoomTarget = null
    }
}

@Composable
internal fun MediaViewer(
    count: Int,
    itemAt: (Int) -> AlbumMedia?,
    startIndex: Int,
    preview: Bitmap?,
    sourceBounds: ViewerEntryBounds?,
    onPage: (Int, Int, String?) -> Unit,
    onEntrySourceHiddenChange: (Boolean) -> Unit,
    returnTarget: ViewerReturnTarget?,
    onBack: (Int, String?) -> Unit,
    onClosed: () -> Unit,
    photoLocationAllowed: Boolean = false,
) {
    val pager = rememberPagerState(initialPage = startIndex) { count }
    val openedAt = remember { startIndex }
    val latestItemAt by rememberUpdatedState(itemAt)
    val onPageChanged by rememberUpdatedState(onPage)
    val settledUri by remember(pager) {
        derivedStateOf { latestItemAt(pager.settledPage)?.cover?.uri }
    }
    LaunchedEffect(pager) {
        var previous = pager.currentPage
        snapshotFlow { pager.currentPage.let { it to latestItemAt(it)?.cover?.uri?.toString() } }
            .collect { (rank, uri) ->
                onPageChanged(rank, rank.compareTo(previous), uri)
                previous = rank
            }
    }
    val gesture = remember(settledUri) { ViewerGesture() }
    var controlsVisible by rememberSaveable {
        mutableStateOf(itemAt(startIndex)?.cover?.isVideo == true)
    }
    var muted by rememberSaveable { mutableStateOf(false) }
    val adjustments = remember { ViewerAdjustmentState() }
    var adjustmentOpen by remember { mutableStateOf(false) }
    var adjustmentDragging by remember { mutableStateOf(false) }
    val adjustmentAvailable = Build.VERSION.SDK_INT >= 33 && LocalView.current.isHardwareAccelerated
    val infoScope = rememberCoroutineScope()
    var infoProgress by remember { mutableFloatStateOf(0f) }
    var infoEngaged by remember { mutableStateOf(false) }
    var infoAnimation by remember { mutableStateOf<Job?>(null) }
    fun settleInfo(open: Boolean) {
        infoAnimation?.cancel()
        infoEngaged = true
        infoAnimation = infoScope.launch {
            animate(infoProgress, if (open) 1f else 0f, animationSpec = tween(250, easing = FastOutSlowInEasing)) { value, _ ->
                infoProgress = value
            }
            infoEngaged = open
        }
    }
    var closingUri by remember { mutableStateOf<String?>(null) }
    var closingRank by remember { mutableStateOf<Int?>(null) }
    var closing by remember { mutableStateOf(false) }
    val close = {
        if (infoEngaged || infoProgress > 0f) {
            settleInfo(false)
        } else if (adjustmentOpen) {
            adjustmentOpen = false
        } else if (!closing) {
            val rank = pager.currentPage
            val uri = itemAt(rank)?.cover?.uri?.toString()
            closing = true
            closingUri = uri
            closingRank = rank
            gesture.cancelZoom()
            onBack(rank, uri)
        }
    }
    BackHandler(onBack = close)
    val currentClose by rememberUpdatedState(close)

    var rootOrigin by remember { mutableStateOf<Offset?>(null) }
    val entry = remember { Animatable(if (sourceBounds != null && preview != null) 0f else 1f) }
    val entering by remember { derivedStateOf { entry.value < 1f } }
    val canSwipeMedia = !infoEngaged && !entering && !closing && !adjustmentOpen && !gesture.transform.isZoomed &&
        !gesture.transforming && gesture.zoomTarget == null
    val onEntryVisibilityChanged by rememberUpdatedState(onEntrySourceHiddenChange)
    val showControls = (controlsVisible || adjustmentOpen) && !entering && !closing
    ViewerSystemBars(navigationVisible = showControls || infoEngaged)
    val latestSettleInfo by rememberUpdatedState<(Boolean) -> Unit> { settleInfo(it) }
    val currentMedia by remember(pager) { derivedStateOf { latestItemAt(pager.settledPage) } }

    val exit = remember { Animatable(0f) }
    val onExitFinished by rememberUpdatedState(onClosed)
    LaunchedEffect(returnTarget, entering) {
        if (returnTarget != null && !entering) {
            val destinationPage = closingRank
            if (destinationPage != null && (pager.isScrollInProgress || pager.settledPage != destinationPage)) {
                pager.scrollToPage(destinationPage)
            }
            exit.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
            onExitFinished()
        }
    }
    val entryReady = rootOrigin != null
    LaunchedEffect(entryReady) {
        if (entryReady && entry.value < 1f) {
            onEntryVisibilityChanged(true)
            try {
                withFrameNanos { }
                entry.animateTo(1f, tween(360, easing = CubicBezierEasing(0.55f, 0f, 0.18f, 1f)))
            } finally {
                onEntryVisibilityChanged(false)
            }
        }
    }
    BoxWithConstraints(
        Modifier.fillMaxSize().clipToBounds()
            .onGloballyPositioned { rootOrigin = it.positionInRoot() }
            .drawBehind { drawRect(GalleryBackground, alpha = entry.value * (1f - exit.value)) },
    ) {
        val panelHeight = maxHeight * 0.74f
        val panelHeightPx = with(LocalDensity.current) { panelHeight.toPx().coerceAtLeast(1f) }
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize(),
            pageSpacing = 24.dp,
            key = { it },
            userScrollEnabled = canSwipeMedia,
        ) { page ->
            val active = page == pager.settledPage
            val loaded by remember(page) { derivedStateOf { latestItemAt(page) } }
            val item = loaded
            val canSwipeVertically = active && canSwipeMedia && !pager.isScrollInProgress
            val canOpenInfo = item != null
            val pageModifier = Modifier.pointerInput(canSwipeVertically, canOpenInfo, panelHeightPx) {
                if (!canSwipeVertically) return@pointerInput
                val closeDistance = 96.dp.toPx()
                val openDistance = 72.dp.toPx()
                val fastSwipe = 700.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val velocity = VelocityTracker()
                    velocity.addPosition(down.uptimeMillis, down.position)
                    var verticalDirection = 0
                    var released = false
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes.singleOrNull() ?: break
                            if (change.id != down.id || change.isConsumed) break
                            val displacement = change.position - down.position
                            velocity.addPosition(change.uptimeMillis, change.position)
                            if (!change.pressed) {
                                when {
                                    verticalDirection > 0 && displacement.y >= closeDistance &&
                                        displacement.y > abs(displacement.x) -> {
                                        change.consume()
                                        currentClose()
                                    }
                                    verticalDirection < 0 -> {
                                        change.consume()
                                        released = true
                                        val speed = velocity.calculateVelocity().y
                                        latestSettleInfo(
                                            speed < -fastSwipe || (speed < fastSwipe && -displacement.y >= openDistance),
                                        )
                                    }
                                }
                                break
                            }
                            if (verticalDirection == 0) {
                                val vertical = abs(displacement.y)
                                val horizontal = abs(displacement.x)
                                val slop = viewConfiguration.touchSlop
                                if (maxOf(vertical, horizontal) <= slop) continue
                                if (vertical <= horizontal || (displacement.y < 0 && !canOpenInfo)) break
                                verticalDirection = if (displacement.y < 0) -1 else 1
                            }
                            if (change.positionChanged()) change.consume()
                            if (verticalDirection < 0) {
                                infoProgress = ((-displacement.y - viewConfiguration.touchSlop) / panelHeightPx).coerceIn(0f, 1f)
                            }
                        }
                    } finally {
                        if (verticalDirection < 0 && !released && infoProgress > 0f) latestSettleInfo(false)
                    }
                }
            }
            if (item == null) {
                Box(pageModifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White)
                }
            } else key(item.cover.uri) {
                ViewerPage(
                    item = item,
                    modifier = pageModifier.graphicsLayer {
                        translationY = -size.height * 0.27f * infoProgress
                    },
                    preview = preview.takeIf { page == openedAt },
                    active = active,
                    canTransform = active && !infoEngaged && !entering && !closing && !pager.isScrollInProgress,
                    gesture = gesture,
                    entering = entering,
                    exitBounds = if (closing && item.cover.uri.toString() == closingUri) {
                        rootOrigin?.let { returnTarget?.bounds?.translate(-it) }
                    } else null,
                    exitProgress = { exit.value },
                    swipeScale = {
                        if (canSwipeMedia) {
                            viewerSwipeScale(pager.getOffsetDistanceInPages(page))
                        } else 1f
                    },
                    showOverlays = !entering && !closing && !infoEngaged,
                    controlsVisible = controlsVisible,
                    adjustments = adjustments,
                    adjustmentOpen = adjustmentOpen,
                    adjustmentAvailable = adjustmentAvailable,
                    onOpenAdjustment = { adjustmentOpen = true },
                    onCloseAdjustment = {
                        adjustmentOpen = false
                        adjustmentDragging = false
                    },
                    onAdjustmentDrag = { adjustmentDragging = it },
                    muted = muted,
                    onToggleMute = { muted = !muted },
                    onShowControls = { controlsVisible = true },
                    onTap = { controlsVisible = !controlsVisible },
                )
            }
        }
        val origin = rootOrigin
        if (entering && origin != null && preview != null && sourceBounds != null) {
            ViewerEntryImage(preview, sourceBounds.relativeTo(origin)) { entry.value }
        }
        if (showControls && !infoEngaged && infoProgress == 0f) {
            ViewerToolbar(
                pager.currentPage + 1,
                count,
                close,
                onInfo = if (currentMedia != null && !adjustmentOpen && !pager.isScrollInProgress) {
                    {
                        gesture.cancelZoom()
                        settleInfo(true)
                    }
                } else null,
                modifier = Modifier.align(Alignment.TopCenter).graphicsLayer {
                    alpha = if (adjustmentOpen && adjustmentDragging) 0.3f else 1f
                },
            )
        }
        val infoMedia = currentMedia
        if (infoMedia != null && (infoProgress > 0f || infoEngaged)) {
            val dismissSpeed = with(LocalDensity.current) { 700.dp.toPx() }
            ViewerMediaInfo(
                media = infoMedia,
                photoLocationAllowed = photoLocationAllowed,
                readyForMapPreview = infoProgress == 1f,
                adjustments = adjustments,
                onDrag = { distance ->
                    infoAnimation?.cancel()
                    infoProgress = (infoProgress - distance / panelHeightPx).coerceIn(0f, 1f)
                },
                onDragStopped = { speed -> settleInfo(speed < -dismissSpeed || (speed < dismissSpeed && infoProgress > 0.72f)) },
                onDismiss = { settleInfo(false) },
                modifier = Modifier.align(Alignment.BottomCenter)
                    .fillMaxWidth().height(panelHeight)
                    .offset { IntOffset(0, ((1f - infoProgress) * panelHeightPx).roundToInt()) },
            )
        }
    }
}

@Composable
private fun ViewerPage(
    item: AlbumMedia,
    modifier: Modifier,
    preview: Bitmap?,
    active: Boolean,
    canTransform: Boolean,
    gesture: ViewerGesture,
    entering: Boolean,
    exitBounds: Rect?,
    exitProgress: () -> Float,
    swipeScale: () -> Float,
    showOverlays: Boolean,
    controlsVisible: Boolean,
    adjustments: ViewerAdjustmentState,
    adjustmentOpen: Boolean,
    adjustmentAvailable: Boolean,
    onOpenAdjustment: () -> Unit,
    onCloseAdjustment: () -> Unit,
    onAdjustmentDrag: (Boolean) -> Unit,
    muted: Boolean,
    onToggleMute: () -> Unit,
    onShowControls: () -> Unit,
    onTap: () -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize().clipToBounds()) {
        val context = LocalContext.current
        val viewport = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        val previewSize = remember(viewport) {
            AndroidSize(constraints.maxWidth.coerceIn(1, 720), constraints.maxHeight.coerceIn(1, 720))
        }
        val thumbnail = preview ?: rememberMediaThumbnail(item.cover, previewSize)
        val original = if (active && !item.cover.isVideo) {
            key(item.cover) {
                produceState<Result<Drawable>?>(null) {
                    val started = SystemClock.elapsedRealtime()
                    val decoded = decodeViewerImage(context.contentResolver, item.cover.uri)
                    viewerEnhancementMetric("photo_ready_ms", SystemClock.elapsedRealtime() - started)
                    value = if (decoded != null) Result.success(decoded) else Result.failure(IllegalStateException())
                }.value
            }
        } else null
        val drawable = original?.getOrNull()
        val video = if (active && item.cover.isVideo) rememberViewerVideo(item.cover.uri, muted) else null
        val motion = if (active && showOverlays && !item.cover.isVideo && canContainMotionPhoto(item.mimeType)) {
            key(item.cover, item.mimeType) {
                produceState<MotionPhotoVideo?>(null) {
                    value = withContext(Dispatchers.IO) { readMotionPhotoVideo(context, item) }
                }.value
            }
        } else null
        var playMotion by remember(item.cover, active, showOverlays) { mutableStateOf(false) }
        var motionError by remember(item.cover, active, showOverlays) { mutableStateOf(false) }
        val motionVideo = if (playMotion && motion != null) rememberViewerVideo(item.cover.uri, muted, motion) else null
        val motionEnded = motionVideo?.finished == true
        val motionFailed = motionVideo?.failed == true
        LaunchedEffect(motionEnded, motionFailed) {
            if (motionEnded || motionFailed) {
                playMotion = false
                motionError = motionFailed
            }
        }
        val viewedVideo = video ?: motionVideo
        val animation = if (Build.VERSION.SDK_INT >= 28) drawable as? AnimatedImageDrawable else null
        var animationPaused by remember(animation) { mutableStateOf(false) }
        val photo = (drawable as? BitmapDrawable)?.bitmap
        val displayedBitmap = photo ?: thumbnail
        val hdrPhoto = photo?.hdrPhotoSource().takeIf { viewedVideo == null }
        val hdr = if (viewedVideo != null) {
            viewedVideo.hdr
        } else {
            Build.VERSION.SDK_INT >= 34 && displayedBitmap?.hasHdrEncoding() == true
        }
        val colorMode = when {
            hdr -> ActivityInfo.COLOR_MODE_HDR
            Build.VERSION.SDK_INT >= 26 && photo?.colorSpace?.isWideGamut == true && viewedVideo == null ->
                ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
            else -> ActivityInfo.COLOR_MODE_DEFAULT
        }
        if (active && !entering && colorMode != ActivityInfo.COLOR_MODE_DEFAULT) ViewerColorWindow(colorMode)
        val colorKnown = if (item.cover.isVideo) video?.sdr != null else original != null
        val sdr = if (item.cover.isVideo) video?.sdr == true else
            !hdr && displayedBitmap?.isEnhancementSrgb() == true && drawable is BitmapDrawable
        val compatibleColor = sdr || hdrPhoto != null || !colorKnown
        val unavailable = adjustments.algorithm.unavailable(item.cover.isVideo, compatibleColor)
        var spatialFailure by remember(item.cover, adjustments.algorithm, adjustments.automatic) {
            mutableStateOf<Throwable?>(null)
        }
        val onSpatialFailure: (Throwable) -> Unit = { error ->
            if (spatialFailure == null) viewerEnhancementFailure(error)
            spatialFailure = error
        }
        val analyzed = if (active && adjustmentAvailable) {
            rememberEnhancementAnalysis(
                uri = item.cover.uri,
                video = video,
                state = adjustments,
                hdrPhoto = hdrPhoto,
                enabled = adjustments.automatic && unavailable == null && spatialFailure == null &&
                    (colorKnown || adjustments.algorithm == EnhancementAlgorithm.Legacy),
            )
        } else null
        val automaticResult = spatialFailure?.let { Result.failure<EnhancementResult>(it) }
            ?: analyzed?.result.takeUnless { adjustments.algorithm.spatial && video?.scrubbing == true }
        val originalOpacity by animateFloatAsState(
            if (preview == null || !entering && (drawable != null || video?.rendered == true)) 1f else 0f,
            animationSpec = tween(120),
            label = "Viewer original handoff",
        )
        val videoAspect = viewedVideo?.aspectRatio
        val aspect = when {
            preview != null && originalOpacity < 1f -> preview.width.toFloat() / preview.height
            videoAspect != null -> videoAspect
            drawable != null && drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0 ->
                drawable.intrinsicWidth.toFloat() / drawable.intrinsicHeight
            thumbnail != null -> thumbnail.width.toFloat() / thumbnail.height
            else -> item.aspectRatio
        }.takeIf { it.isFinite() && it > 0f } ?: 1f
        val fitted = viewerFit(viewport, aspect)
        val originalVisible = originalOpacity >= 1f && (drawable != null || video?.rendered == true)
        // Keep the shared thumbnail/original fade and special media on their existing path.
        val directBitmap = photo?.takeIf { (sdr || hdrPhoto != null) && originalVisible }
        val adjustment = if (active && adjustmentAvailable) {
            val adjustment = adjustments.rememberDisplayedAdjustment(item.cover, automaticResult?.getOrNull())
            ViewerEnhancementMetrics(
                video,
                when {
                    adjustment.auto != null -> adjustments.algorithm.name
                    adjustment.manual != ViewerAdjustments.Original -> "Manual"
                    else -> "Original"
                },
            )
            adjustment
        } else null
        var compareOriginal by remember(item.cover, adjustmentOpen) { mutableStateOf(false) }
        val motionFit = viewerFit(fitted, motionVideo?.aspectRatio ?: aspect)
        val noise = if (Build.VERSION.SDK_INT >= 33 && active && adjustmentAvailable) {
            rememberNoiseReduction(
                item, viewedVideo, photo,
                photoSupported = sdr && originalVisible,
                animation = animation,
                animationPaused = animationPaused,
                fit = if (motionVideo != null) motionFit else fitted,
            )
        } else null
        val noiseControl = noise?.control
        val noiseBitmap = noiseControl?.result?.bitmap
        val noiseRenderer = if (Build.VERSION.SDK_INT >= 33 && noiseBitmap != null) {
            remember(noiseBitmap) { NoiseReductionRenderer(noiseBitmap) }
        } else null
        val useDirectBitmap = directBitmap != null && (noiseRenderer == null || motionVideo != null)
        val baseEffect = if (adjustment != null && !useDirectBitmap) {
            key(item.cover.uri) {
                rememberViewerAdjustmentEffect(
                    adjustment, hdr, adjustments.algorithm.takeIf { video != null && !it.spatial },
                    fitted.width, fitted.height,
                    viewedVideo?.sourceFrameSize ?: photo?.let { android.util.Size(it.width, it.height) },
                    onSpatialFailure,
                )
            }
        } else null
        val compare = adjustmentOpen && compareOriginal
        val currentTap by rememberUpdatedState<(Offset) -> Unit> { origin ->
            if (adjustmentOpen) {
                val transform = gesture.transform
                val halfSize = Offset(fitted.width, fitted.height) * (transform.scale / 2f)
                val center = Offset(viewport.width, viewport.height) / 2f + transform.offset
                if (!Rect(center - halfSize, center + halfSize).contains(origin)) onCloseAdjustment()
            } else onTap()
        }
        val density = LocalDensity.current
        val currentViewport by rememberUpdatedState(viewport)
        val currentFit by rememberUpdatedState(fitted)
        val scope = rememberCoroutineScope()
        val exitTransform = remember(exitBounds, viewport, fitted) {
            exitBounds?.let { viewerThumbnailTransform(it, viewport, fitted) }
        }

        LaunchedEffect(active, fitted, viewport) {
            if (active && gesture.transform.isZoomed) {
                val transform = gesture.transform
                gesture.transform = transform.move(transform.scale, Offset(viewport.width / 2, viewport.height / 2), Offset.Zero, viewport, fitted)
            }
        }
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.fillMaxSize()
                    .pointerInput(canTransform, gesture) {
                        if (!canTransform) return@pointerInput
                        detectTapGestures(
                            onTap = { currentTap(it) },
                            onDoubleTap = zoom@ { origin ->
                                val intendedScale = gesture.zoomTarget ?: gesture.transform.scale
                                val target = if (intendedScale > ViewerBaseScale) ViewerBaseScale else ViewerDoubleTapScale
                                val initial = gesture.transform
                                val destination = initial.move(target, origin, Offset.Zero, currentViewport, currentFit)
                                gesture.cancelZoom()
                                if (initial == destination) return@zoom
                                gesture.zoomTarget = target
                                gesture.zoomJob = scope.launch {
                                    animate(
                                        0f,
                                        1f,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMedium,
                                            visibilityThreshold = 0.002f,
                                        ),
                                    ) { fraction, _ ->
                                        gesture.transform = initial.interpolate(destination, fraction.coerceIn(0f, 1f))
                                            .bounded(currentViewport, currentFit)
                                    }
                                    gesture.transform = destination.bounded(currentViewport, currentFit)
                                    gesture.zoomJob = null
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
                            val colorEffect = baseEffect.takeUnless { compare || motionVideo?.rendered == true }
                            renderEffect = if (Build.VERSION.SDK_INT >= 33 && noiseRenderer != null && !compare && motionVideo == null) {
                                noiseRenderer.effect(size.width.roundToInt(), size.height.roundToInt(), noiseControl?.strength ?: 0f, colorEffect)
                            } else colorEffect
                            if (useDirectBitmap && renderEffect == null) {
                                // There is a single bitmap draw, so fading needs no intermediate layer.
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                            }
                            val current = if (active) gesture.transform else DefaultViewerTransform
                            val closingProgress = exitProgress()
                            val transform = exitTransform?.let { current.interpolate(it, closingProgress) } ?: current
                            alpha = when {
                                entering -> 0f
                                exitTransform != null -> ((1f - closingProgress) / 0.25f).coerceAtMost(1f)
                                else -> 1f - closingProgress
                            }
                            val scale = transform.scale * swipeScale()
                            scaleX = scale
                            scaleY = scale
                            translationX = transform.offset.x
                            translationY = transform.offset.y
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (Build.VERSION.SDK_INT >= 33 && useDirectBitmap && adjustment != null && !compare) {
                        DirectViewerBitmap(directBitmap, item.name, adjustment, onSpatialFailure, hdrPhoto)
                    } else {
                        if (thumbnail != null && !originalVisible) ViewerBitmap(thumbnail, item.name)
                        if (drawable != null) {
                            Box(Modifier.fillMaxSize().graphicsLayer { alpha = originalOpacity }) {
                                if (drawable is BitmapDrawable) ViewerBitmap(drawable.bitmap, item.name)
                                else AnimatedViewerImage(drawable, item.name, animationPaused)
                            }
                        }
                        if (video != null) ViewerVideoSurface(video) { originalOpacity }
                    }
                    if (motionVideo != null) {
                        Box(
                            Modifier.fillMaxSize().drawBehind {
                                if (motionVideo.rendered) drawRect(Color.Black)
                            },
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                with(density) { Modifier.size(motionFit.width.toDp(), motionFit.height.toDp()) }
                                    .graphicsLayer {
                                        renderEffect = if (Build.VERSION.SDK_INT >= 33 && noiseRenderer != null && !compare) {
                                            noiseRenderer.effect(size.width.roundToInt(), size.height.roundToInt(), noiseControl?.strength ?: 0f, null)
                                        } else null
                                    },
                            ) {
                                ViewerVideoSurface(motionVideo) { 1f }
                            }
                        }
                    }
                }
            }
            if (showOverlays) {
                if (!adjustmentOpen) {
                    if (viewedVideo != null) {
                        ViewerVideoControls(
                            viewedVideo, controlsVisible || playMotion, muted, onToggleMute, onShowControls,
                            onOpenAdjustment.takeIf { adjustmentAvailable },
                        )
                    } else if (active && !item.cover.isVideo && controlsVisible && adjustmentAvailable && !playMotion) {
                        PhotoAdjustmentTrigger(onOpenAdjustment, Modifier.align(Alignment.BottomCenter))
                    }
                    if (Build.VERSION.SDK_INT >= 28 && active && controlsVisible && animation != null && adjustmentAvailable) {
                        VideoPlayButton(
                            playing = !animationPaused,
                            onClick = {
                                if (!animationPaused) animation.stop()
                                animationPaused = !animationPaused
                            },
                            modifier = Modifier.align(Alignment.BottomEnd)
                                .windowInsetsPadding(WindowInsets.safeDrawing)
                                .padding(16.dp).size(48.dp).viewerControlBackground(),
                        )
                    }
                    if (motion != null) {
                        MotionPhotoButton(
                            playing = playMotion,
                            onClick = {
                                motionError = false
                                playMotion = !playMotion
                            },
                            modifier = Modifier.align(if (playMotion) Alignment.TopEnd else Alignment.BottomEnd)
                                .windowInsetsPadding(WindowInsets.safeDrawing.only(
                                    WindowInsetsSides.Vertical + WindowInsetsSides.Horizontal,
                                ))
                                .padding(end = 16.dp, bottom = 16.dp, top = if (playMotion) 56.dp else 0.dp),
                        )
                    }
                }
                if (!adjustmentOpen && motionError) {
                    ViewerStatus(Modifier.align(Alignment.Center), R.string.viewer_motion_error)
                } else if (!adjustmentOpen && !playMotion && (original?.isFailure == true || video?.failed == true)) {
                    ViewerStatus(Modifier.align(Alignment.Center))
                } else if (active && original == null && thumbnail == null && !item.cover.isVideo &&
                    motionVideo?.rendered != true
                ) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(28.dp))
                }
            }
            AnimatedVisibility(
                visible = active && showOverlays && adjustmentOpen && adjustmentAvailable,
                modifier = Modifier.align(Alignment.BottomCenter),
                enter = slideInVertically { it / 3 } + fadeIn(),
                exit = slideOutVertically { it / 3 } + fadeOut(),
            ) {
                ViewerAdjustmentPanel(
                    adjustments, automaticResult, analyzed?.loadingModel == true, item.cover.isVideo, compatibleColor,
                    noise, onCloseAdjustment, onAdjustmentDrag, { compareOriginal = it },
                )
            }
        }
    }
}

@Composable
private fun ViewerEntryImage(bitmap: Bitmap, bounds: ViewerEntryBounds, progress: () -> Float) {
    val image = remember(bitmap) { bitmap.asImageBitmap() }
    val cardClip = remember { Path() }
    Canvas(Modifier.fillMaxSize()) {
        val fraction = progress()
        val frame = viewerEntryFrame(bounds, size, image.width.toFloat() / image.height, fraction)
        cardClip.reset()
        cardClip.addRoundRect(RoundRect(frame.cardClip, CornerRadius(12.dp.toPx() * (1f - fraction))))
        clipRect(frame.visibleClip.left, frame.visibleClip.top, frame.visibleClip.right, frame.visibleClip.bottom) {
            clipPath(cardClip) {
                drawImage(
                    image,
                    dstOffset = IntOffset(frame.image.left.roundToInt(), frame.image.top.roundToInt()),
                    dstSize = IntSize(frame.image.width.roundToInt().coerceAtLeast(1), frame.image.height.roundToInt().coerceAtLeast(1)),
                    filterQuality = FilterQuality.Low,
                )
            }
        }
    }
}

@Composable
private fun ViewerBitmap(bitmap: Bitmap, name: String) {
    Image(bitmap.asImageBitmap(), contentDescription = name, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
}

@Composable
private fun AnimatedViewerImage(drawable: Drawable, name: String, paused: Boolean) {
    val lifecycle = LocalView.current.findViewTreeLifecycleOwner()?.lifecycle
    DisposableEffect(drawable, lifecycle, paused) {
        val animation = drawable as? DrawableAnimatable
        fun sync() {
            if (!paused && (lifecycle == null || lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))) animation?.start()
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
internal fun ViewerStatus(
    modifier: Modifier = Modifier,
    @StringRes message: Int = R.string.viewer_load_error,
) {
    Text(
        stringResource(message),
        modifier = modifier.windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 20.dp)
            .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(12.dp))
            .padding(horizontal = 16.dp, vertical = 10.dp),
        color = Color.White,
        style = MaterialTheme.typography.bodyMedium,
        textAlign = TextAlign.Center,
    )
}

internal fun Modifier.viewerControlBackground(): Modifier =
    background(Color.Black.copy(alpha = 0.65f), CircleShape)

@Composable
private fun ViewerToolbar(position: Int, count: Int, onBack: () -> Unit, onInfo: (() -> Unit)?, modifier: Modifier) {
    val label = stringResource(R.string.viewer_back)
    val controlHeight = 36.dp
    Box(
        modifier.fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
            .padding(start = 8.dp, top = 8.dp, end = 8.dp),
    ) {
        MotionIconButton(
            onClick = onBack,
            modifier = Modifier.align(Alignment.CenterStart).size(48.dp)
                .semantics { contentDescription = label },
        ) {
            Box(Modifier.size(controlHeight).viewerControlBackground(), contentAlignment = Alignment.Center) {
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
        }
        Box(
            Modifier.align(Alignment.Center).heightIn(min = controlHeight).viewerControlBackground().padding(horizontal = 12.dp, vertical = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(stringResource(R.string.album_position, position, count), color = Color.White)
        }
        if (onInfo != null) {
            val infoLabel = stringResource(R.string.viewer_info)
            MotionIconButton(
                onClick = onInfo,
                modifier = Modifier.align(Alignment.CenterEnd).size(48.dp)
                    .semantics { contentDescription = infoLabel },
            ) {
                Box(Modifier.size(controlHeight).viewerControlBackground(), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(24.dp)) {
                        val stroke = 1.5.dp.toPx()
                        drawCircle(Color.White, radius = 8.dp.toPx(), style = Stroke(stroke))
                        drawCircle(Color.White, radius = 1.dp.toPx(), center = center.copy(y = center.y - 3.dp.toPx()))
                        drawLine(
                            Color.White,
                            start = center.copy(y = center.y),
                            end = center.copy(y = center.y + 4.dp.toPx()),
                            strokeWidth = stroke,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun ViewerSystemBars(navigationVisible: Boolean) {
    val view = LocalView.current
    val window = rememberViewerWindow()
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

@Composable
private fun ViewerColorWindow(colorMode: Int) {
    if (Build.VERSION.SDK_INT < 33) return
    val window = rememberViewerWindow() ?: return
    DisposableEffect(window, colorMode) {
        val previousColorMode = window.colorMode
        window.colorMode = colorMode
        onDispose { window.colorMode = previousColorMode }
    }
}

@Composable
private fun rememberViewerWindow(): Window? {
    val view = LocalView.current
    return remember(view) {
        generateSequence(view.context) { context ->
            (context as? ContextWrapper)?.baseContext?.takeUnless { it === context }
        }.filterIsInstance<Activity>().firstOrNull()?.window
    }
}
