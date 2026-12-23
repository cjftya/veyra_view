package com.core.veyraview.ui.gallery

import android.graphics.Bitmap
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.stopScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.core.veyraview.R
import com.core.veyraview.data.AlbumMedia
import com.core.veyraview.data.AlbumPageSize
import com.core.veyraview.data.MediaFolder
import com.core.veyraview.data.MediaRecency
import com.core.veyraview.ui.MotionIconButton
import com.core.veyraview.ui.rememberAlbumThumbnail
import com.core.veyraview.ui.viewer.ViewerEntryBounds
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

private val AlbumCardShape = RoundedCornerShape(12.dp)
private val AlbumGap = 12.dp
private val AlbumSidePadding = 16.dp
private val AlbumToolbarHeight = 64.dp
private val AlbumFastScrollHeight = 60.dp
private const val FastScrollMinimumItems = 12
private const val FastScrollPageRequestIntervalMillis = 100L
private const val FastScrollThumbnailDelayMillis = 64L
private const val AlbumScrollOverlayHoldMillis = 1200L
internal const val AlbumScrollOverlayFadeInMillis = 140
internal const val AlbumScrollOverlayFadeOutMillis = 180

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlbumMosaic(
    folder: MediaFolder,
    title: String,
    window: AlbumWindow,
    mediaCount: Int,
    coverPreview: Bitmap?,
    ambient: GalleryAmbientController,
    entered: Boolean,
    photoLocationAllowed: Boolean,
    active: Boolean,
    initialRank: Int,
    initialOffset: Int,
    onAnchor: (Int, String?, Int) -> Unit,
    sharedCard: @Composable (String, Modifier) -> Modifier,
    onOpenMedia: (Int, AlbumMedia, Bitmap?, ViewerEntryBounds?) -> Unit,
    returnRank: Int?,
    returnUri: String?,
    openingUri: String?,
    hideOpeningCard: Boolean,
    onReturnPositioned: (ViewerEntryBounds?) -> Unit,
    onBack: () -> Unit,
) {
    val firstItem by remember(window) { derivedStateOf(structuralEqualityPolicy()) { window.item(0) } }
    val coverIndex = if (firstItem?.cover?.uri == folder.cover.uri) 0 else -1
    val albumInsets = WindowInsets.safeDrawing.union(WindowInsets.systemBarsIgnoringVisibility)
    val insetPadding = albumInsets.asPaddingValues()
    val layoutDirection = LocalLayoutDirection.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val availableWidth = (maxWidth - insetPadding.calculateLeftPadding(layoutDirection) -
            insetPadding.calculateRightPadding(layoutDirection)).coerceAtLeast(0.dp)
        val availableHeight = (maxHeight - insetPadding.calculateTopPadding() -
            insetPadding.calculateBottomPadding()).coerceAtLeast(0.dp)
        val showFastScroll = mediaCount >= FastScrollMinimumItems && availableHeight >= 212.dp
        val footerHeight = if (showFastScroll) AlbumFastScrollHeight else 0.dp
        val bodyHeight = availableHeight - AlbumToolbarHeight - footerHeight
        val preferredEdge = minOf(availableWidth * 0.42f, (bodyHeight * 0.84f - AlbumGap) / 2, 248.dp)
            .coerceAtLeast(0.dp)
        val density = LocalDensity.current
        val edgePx = with(density) { preferredEdge.roundToPx() }
        val gapPx = with(density) { AlbumGap.roundToPx() }
        val rows = with(density) {
            albumRowCount((availableHeight - AlbumToolbarHeight).roundToPx(), footerHeight.roundToPx(), edgePx, gapPx, mediaCount)
        }
        val firstPage = if (mediaCount <= AlbumPageSize) window.state.pages[0] else null
        val groups = remember(mediaCount, firstPage, rows) {
            if (firstPage != null) albumTileGroups(firstPage.items.map { it.aspectRatio }, rows)
            else PagedAlbumGroups(mediaCount, rows)
        }
        val anchor = remember(groups) { initialRank.coerceIn(0, mediaCount - 1) }
        val pitchPx = edgePx + gapPx
        val pitch = with(density) { pitchPx.toDp() }
        val gap = with(density) { gapPx.toDp() }
        val gridHeight = with(density) { (rows * pitchPx - gapPx).toDp() }
        val paddingPx = with(density) { AlbumSidePadding.roundToPx() }
        val viewportWidth = with(density) { availableWidth.roundToPx() }
        val positions = remember(groups, pitchPx, gapPx, paddingPx, viewportWidth) {
            AlbumScrollPositions(groups, pitchPx, gapPx, paddingPx, viewportWidth)
        }
        val entryGroup = positions.groupFor(anchor)
        val maximumOffset = (groups[entryGroup].columnCount * pitchPx - 1).coerceAtLeast(0)
        val listState = key(rows) { rememberLazyListState(entryGroup, initialOffset.coerceIn(0, maximumOffset)) }
        var rowBounds by remember(listState) { mutableStateOf<Rect?>(null) }
        val cardCoordinates = remember(listState) { mutableMapOf<String, LayoutCoordinates>() }
        val readyThumbnails = remember(listState) { mutableSetOf<String>() }
        fun targetBounds(uri: String): ViewerEntryBounds? {
            val bounds = cardCoordinates[uri].entryBounds() ?: return null
            val row = rowBounds ?: return null
            val visible = bounds.visible.intersect(row)
            return bounds.copy(visible = visible).takeUnless { visible.isEmpty }
        }
        LaunchedEffect(returnRank, returnUri, listState, positions) {
            val index = returnRank?.coerceIn(0, mediaCount - 1) ?: return@LaunchedEffect
            listState.stopScroll(MutatePriority.PreventUserInput)
            window.request(index, direction = 0)
            val originalBounds = returnUri?.let(::targetBounds)
            // Only the actual entry card may retain the original scroll position.
            if (returnUri != null && returnUri == openingUri && originalBounds != null) {
                val first = groups.getOrNull(listState.firstVisibleItemIndex)?.startIndex ?: index
                onAnchor(first, window.item(first)?.cover?.uri?.toString(), listState.firstVisibleItemScrollOffset)
                onReturnPositioned(originalBounds)
                return@LaunchedEffect
            }
            val (group, offset) = positions.startFor(index)
            listState.scrollToItem(group, offset)
            // Wait for the requested media AND its LazyRow card to be laid out.
            // LayoutCoordinates are not snapshot state; poll at frame boundaries.
            val bounds = withTimeoutOrNull(2_000L) {
                var target: ViewerEntryBounds? = null
                while (target == null) {
                    withFrameNanos { }
                    val actualUri = window.item(index)?.cover?.uri?.toString()
                    if (actualUri != null && (returnUri == null || returnUri == actualUri)) {
                        target = targetBounds(actualUri)
                    }
                }
                target
            }
            // The destination should contain its bitmap before the viewer fades away.
            if (bounds != null) withTimeoutOrNull(600L) {
                while (window.item(index)?.cover?.uri?.toString()?.let { it in readyThumbnails } != true) {
                    withFrameNanos { }
                }
            }
            val first = groups.getOrNull(listState.firstVisibleItemIndex)?.startIndex ?: index
            onAnchor(first, window.item(first)?.cover?.uri?.toString(), listState.firstVisibleItemScrollOffset)
            onReturnPositioned(bounds)
        }
        val visible by remember(listState, groups, pitchPx, gapPx, anchor) {
            derivedStateOf { albumVisibleItems(listState.layoutInfo, groups, pitchPx, gapPx, anchor) }
        }
        val scope = rememberCoroutineScope()
        var closingViewport by remember { mutableStateOf<AlbumVisibleItems?>(null) }
        val requestBack: () -> Unit = {
            if (active && closingViewport == null) {
                val sharedIndex = if (entered || coverIndex < 0) visible.closest else coverIndex
                closingViewport = visible.copy(closest = sharedIndex)
                scope.launch {
                    listState.stopScroll(MutatePriority.PreventUserInput)
                    onBack()
                }
            }
        }
        BackHandler(enabled = active, onBack = requestBack)
        val displayedItems = closingViewport ?: visible
        var scrubValue by remember(listState) { mutableStateOf<Float?>(null) }
        var pendingSeek by remember(listState) { mutableStateOf<Int?>(null) }
        LaunchedEffect(pendingSeek) {
            if (pendingSeek != null) {
                repeat(2) { withFrameNanos { } }
                pendingSeek = null
            }
        }
        val fastScrollTouching = scrubValue != null
        val previewRank = scrubValue?.let(positions::previewIndex)
        val scrollOverlaysEnabled = entered && active && closingViewport == null
        val scrolling = listState.isScrollInProgress ||
            (showFastScroll && positions.canScroll && fastScrollTouching)
        var showScrollOverlays by remember(listState) { mutableStateOf(false) }
        LaunchedEffect(listState, scrollOverlaysEnabled, scrolling) {
            when {
                !scrollOverlaysEnabled -> showScrollOverlays = false
                scrolling -> showScrollOverlays = true
                showScrollOverlays -> {
                    delay(AlbumScrollOverlayHoldMillis)
                    showScrollOverlays = false
                }
            }
        }
        val scrollOverlaysVisible = scrollOverlaysEnabled && showScrollOverlays
        val sharedIndex = closingViewport?.closest ?: if (entered) visible.closest else coverIndex
        val otherCardAlpha = animateFloatAsState(
            targetValue = if (closingViewport == null) 1f else 0f,
            animationSpec = tween(durationMillis = 100),
            label = "Album cards on return",
        )
        LaunchedEffect(listState, window, entered, active) {
            if (entered && active) {
                var previous = visible.closest
                snapshotFlow {
                    val viewport = visible
                    val first = groups.getOrNull(listState.firstVisibleItemIndex)?.startIndex ?: viewport.first
                    val uri = window.item(first)?.cover?.uri?.toString()
                    AlbumViewport(viewport, first, listState.firstVisibleItemScrollOffset, uri, scrubValue != null, pendingSeek)
                }.collect { (viewport, first, offset, uri, scrubbing, seeking) ->
                    if (closingViewport != null) return@collect
                    if (scrubbing) {
                        window.request(viewport.closest, 0, viewport.first, viewport.last)
                        // In between requests, snapshotFlow keeps track of the latest viewport.
                        delay(FastScrollPageRequestIntervalMillis)
                        return@collect
                    }
                    if (seeking != null && seeking !in viewport.first..viewport.last) return@collect
                    if (seeking != null) pendingSeek = null
                    val direction = viewport.closest.compareTo(previous)
                    window.request(viewport.closest, direction, viewport.first, viewport.last)
                    if (uri != null) onAnchor(first, uri, offset)
                    previous = viewport.closest
                }
            }
        }

        val backgroundScrollOffset = remember(listState, positions) {
            { positions.scrollOffsetAt(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) }
        }
        ObserveGalleryAmbient(ambient) {
            if (!entered || !active || closingViewport != null || scrubValue != null || pendingSeek != null) {
                null
            } else {
                ambient.viewport(
                    layout = listState.layoutInfo,
                    groups = groups,
                    horizontal = true,
                    pitch = pitchPx.toFloat(),
                    gap = gapPx.toFloat(),
                    scrollOffset = backgroundScrollOffset(),
                    scrolling = listState.isScrollInProgress,
                    density = density.density,
                    keyAt = { window.item(it)?.cover?.paletteKey() },
                )
            }
        }
        Spacer(
            Modifier.matchParentSize().galleryParallax(
                horizontal = true,
                ambient = ambient,
                scrollOffset = backgroundScrollOffset,
            ),
        )
        Column(Modifier.fillMaxSize().windowInsetsPadding(albumInsets)) {
            AlbumToolbar(
                title = title,
                position = when {
                    previewRank != null -> stringResource(R.string.album_position, previewRank + 1, mediaCount)
                    displayedItems.first == displayedItems.last -> {
                        stringResource(R.string.album_position, displayedItems.first + 1, mediaCount)
                    }
                    else -> stringResource(
                        R.string.album_visible_range, displayedItems.first + 1, displayedItems.last + 1, mediaCount,
                    )
                },
                onBack = requestBack,
            )
            Box(
                Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.Center,
            ) {
                LazyRow(
                    state = listState,
                    modifier = Modifier.fillMaxWidth().height(gridHeight).onGloballyPositioned { rowBounds = it.boundsInRoot() },
                    contentPadding = PaddingValues(horizontal = AlbumSidePadding),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    userScrollEnabled = entered && active && closingViewport == null && !fastScrollTouching,
                ) {
                    items(groups.size, key = { it }) { groupIndex ->
                        val group = groups[groupIndex]
                        Box(Modifier.size(pitch * group.columnCount - gap, gridHeight)) {
                            group.tiles.forEachIndexed { offset, tile ->
                                val index = group.startIndex + offset
                                val loaded by remember(window, index) {
                                    derivedStateOf(structuralEqualityPolicy()) { window.item(index) }
                                }
                                val item = loaded
                                val width = pitch * tile.columns - gap
                                val height = pitch * tile.rows - gap
                                val size = with(density) { Size(width.roundToPx(), height.roundToPx()) }
                                val placement = Modifier.offset(pitch * tile.column, pitch * tile.row)
                                val card = if (index == sharedIndex) {
                                    sharedCard(folder.id, placement)
                                } else {
                                    placement.graphicsLayer { alpha = otherCardAlpha.value }
                                }.size(width, height)
                                if (item == null) {
                                    Box(card.clip(AlbumCardShape).background(Color(0xFF222225)))
                                } else key(item.cover.uri) {
                                    val uri = remember(item.cover.uri) { item.cover.uri.toString() }
                                    val visibility = if (hideOpeningCard && uri == openingUri) {
                                        Modifier.graphicsLayer { alpha = 0f }
                                    } else Modifier
                                    DisposableEffect(cardCoordinates, uri) {
                                        onDispose {
                                            cardCoordinates.remove(uri)
                                            readyThumbnails.remove(uri)
                                        }
                                    }
                                    AlbumCard(
                                        media = item,
                                        ambient = ambient,
                                        rank = index,
                                        size = size,
                                        preview = coverPreview.takeIf { index == coverIndex },
                                        usePreviewFirst = !entered,
                                        fastScrolling = fastScrollTouching,
                                        photoLocationAllowed = photoLocationAllowed,
                                        modifier = card.then(visibility),
                                        onPositioned = { cardCoordinates[uri] = it },
                                        onThumbnailReady = { ready ->
                                            if (ready) readyThumbnails.add(uri) else readyThumbnails.remove(uri)
                                        },
                                        onOpen = if (entered && active && closingViewport == null) {
                                            { thumbnail, bounds -> onOpenMedia(index, item, thumbnail, bounds) }
                                        } else null,
                                    )
                                }
                            }
                        }
                    }
                }
                val displayedRank = previewRank ?: displayedItems.closest
                val date by remember(window, displayedRank) {
                    derivedStateOf(structuralEqualityPolicy()) {
                        val recency = window.item(displayedRank)?.cover?.recency
                        val bucket = window.state.index?.locate(displayedRank.toLong())?.bucket
                        AlbumDatePreview(recency, bucket?.first?.date, bucket?.last?.date)
                    }
                }
                AlbumScrollDate(
                    preview = date,
                    visible = scrollOverlaysVisible,
                    modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (showFastScroll) {
                Box(
                    Modifier.fillMaxWidth().height(footerHeight).padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (entered && positions.canScroll) {
                        key(listState) {
                            AlbumFastScrollFooter(
                                listState = listState,
                                positions = positions,
                                visible = scrollOverlaysVisible,
                                enabled = scrollOverlaysEnabled,
                                onScrub = { progress -> scrubValue = progress },
                                onSeek = { progress ->
                                    val rank = positions.previewIndex(progress)
                                    val (group, offset) = positions.positionFor(progress)
                                    pendingSeek = rank
                                    val first = groups[group].startIndex
                                    onAnchor(first, window.item(first)?.cover?.uri?.toString(), offset)
                                    window.request(rank, rank.compareTo(visible.closest))
                                    listState.requestScrollToItem(group, offset)
                                },
                                modifier = Modifier.graphicsLayer { alpha = otherCardAlpha.value },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AlbumScrollDate(preview: AlbumDatePreview, visible: Boolean, modifier: Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    val formatter = remember(locale) { AlbumDateFormatter(locale) }
    val date = remember(preview, formatter) {
        val recency = preview.recency
        if (recency != null) formatter.date(recency.albumDateMillis)
        else formatter.date(preview.firstDate ?: 0L)?.takeIf { it == formatter.date(preview.lastDate ?: 0L) }
    }
    val time = remember(preview.recency, formatter) { formatter.time(preview.recency?.takenAtMillis ?: 0L) }
    if (date == null) return
    AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = fadeIn(tween(AlbumScrollOverlayFadeInMillis)),
        exit = fadeOut(tween(AlbumScrollOverlayFadeOutMillis)),
    ) {
        Text(
            text = buildAnnotatedString {
                append(date)
                if (time != null) {
                    withStyle(SpanStyle(color = Color.White.copy(alpha = 0.72f))) { append("  ·  $time") }
                }
            },
            modifier = Modifier.background(Color(0xEB212127), CircleShape).padding(horizontal = 14.dp, vertical = 7.dp),
            color = Color.White,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AlbumFastScrollFooter(
    listState: LazyListState,
    positions: AlbumScrollPositions,
    visible: Boolean,
    enabled: Boolean,
    onScrub: (Float?) -> Unit,
    onSeek: (Float) -> Unit,
    modifier: Modifier,
) {
    val scope = rememberCoroutineScope()
    var scrubValue by remember { mutableStateOf<Float?>(null) }
    var finishDrag by remember { mutableStateOf<Job?>(null) }
    val scrollProgress by remember(listState, positions) {
        derivedStateOf { positions.progressAt(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) }
    }
    AlbumFastScrollBar(
        value = scrubValue ?: scrollProgress,
        visible = visible,
        enabled = enabled,
        onTouchChange = { touching ->
            finishDrag?.cancel()
            if (touching) {
                scrubValue = scrollProgress
                onScrub(scrollProgress)
            } else {
                finishDrag = scope.launch {
                    // Slider delivers its final value separately from the pointer ending.
                    withFrameNanos { }
                    scrubValue = null
                    onScrub(null)
                }
            }
        },
        onValueChange = { value ->
            finishDrag?.cancel()
            scrubValue = value
            onScrub(value)
            val (group, offset) = positions.positionFor(value)
            listState.requestScrollToItem(group, offset)
        },
        onValueChangeFinished = {
            finishDrag?.cancel()
            val target = scrubValue
            scrubValue = null
            onScrub(null)
            if (target != null) onSeek(target)
        },
        modifier = modifier,
    )
}

private data class AlbumVisibleItems(val first: Int, val last: Int, val closest: Int)
private data class AlbumViewport(
    val items: AlbumVisibleItems,
    val firstGroupRank: Int,
    val offset: Int,
    val uri: String?,
    val scrubbing: Boolean,
    val seeking: Int?,
)
private data class AlbumDatePreview(val recency: MediaRecency?, val firstDate: Long?, val lastDate: Long?)

private fun albumVisibleItems(
    layout: LazyListLayoutInfo,
    groups: List<GalleryTileGroup>,
    pitch: Int,
    gap: Int,
    anchor: Int,
): AlbumVisibleItems {
    val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2f
    var first = Int.MAX_VALUE
    var last = -1
    var closest = anchor
    var closestDistance = Float.POSITIVE_INFINITY
    for (item in layout.visibleItemsInfo) {
        val group = groups.getOrNull(item.index) ?: continue
        group.tiles.forEachIndexed { offset, tile ->
            val start = item.offset + tile.column * pitch
            val end = start + tile.columns * pitch - gap
            if (start < layout.viewportEndOffset && end > layout.viewportStartOffset) {
                val index = group.startIndex + offset
                val distance = abs((start + end) / 2f - center)
                first = minOf(first, index)
                last = maxOf(last, index)
                if (distance < closestDistance || (distance == closestDistance && index == anchor)) {
                    closest = index
                    closestDistance = distance
                }
            }
        }
    }
    return if (last >= 0) AlbumVisibleItems(first, last, closest) else AlbumVisibleItems(anchor, anchor, anchor)
}

@Composable
internal fun AlbumToolbar(title: String, position: String, onBack: () -> Unit) {
    val backLabel = stringResource(R.string.album_back)
    Row(
        modifier = Modifier.fillMaxWidth().height(AlbumToolbarHeight).padding(start = 4.dp, end = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MotionIconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = backLabel }) {
            Canvas(Modifier.size(24.dp)) {
                val start = size.width * 0.17f
                val end = size.width * 0.83f
                val tip = if (layoutDirection == LayoutDirection.Ltr) start else end
                val wing = if (layoutDirection == LayoutDirection.Ltr) end * 0.65f else size.width - end * 0.65f
                val stroke = 2.dp.toPx()
                drawLine(Color.White, Offset(start, center.y), Offset(end, center.y), stroke, StrokeCap.Round)
                drawLine(Color.White, Offset(tip, center.y), Offset(wing, size.height * 0.25f), stroke, StrokeCap.Round)
                drawLine(Color.White, Offset(tip, center.y), Offset(wing, size.height * 0.75f), stroke, StrokeCap.Round)
            }
        }
        Text(
            title,
            modifier = Modifier.weight(1f).semantics { heading() },
            color = Color.White,
            style = MaterialTheme.typography.headlineSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (position.isNotEmpty()) {
            Text(position, color = Color.White, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun AlbumCard(
    media: AlbumMedia,
    ambient: GalleryAmbientController,
    rank: Int,
    size: Size,
    preview: Bitmap?,
    usePreviewFirst: Boolean,
    fastScrolling: Boolean,
    photoLocationAllowed: Boolean,
    modifier: Modifier,
    onPositioned: (LayoutCoordinates) -> Unit,
    onThumbnailReady: (Boolean) -> Unit,
    onOpen: ((Bitmap?, ViewerEntryBounds?) -> Unit)?,
) {
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val decoded = rememberAlbumThumbnail(media.cover, size, if (fastScrolling) FastScrollThumbnailDelayMillis else 0L)
    RegisterGalleryThumbnail(ambient, rank, media.cover, decoded?.bitmap)
    val thumbnail = if (usePreviewFirst) preview ?: decoded?.bitmap else decoded?.bitmap ?: preview
    SideEffect { onThumbnailReady(thumbnail != null) }
    val reveal = if (preview != null) {
        animateFloatAsState(
            targetValue = if (thumbnail !== preview) 1f else 0f,
            animationSpec = tween(120),
            label = "Album cover handoff",
        )
    } else null
    val showPreview by remember(reveal) { derivedStateOf { reveal != null && reveal.value < 1f } }
    val card = modifier.clip(AlbumCardShape).background(Color(0xFF222225)).onGloballyPositioned {
        coordinates = it
        onPositioned(it)
    }
    Box(if (onOpen == null) card else card.clickable { onOpen(thumbnail, coordinates.entryBounds()) }) {
        if (preview != null && thumbnail !== preview && showPreview) {
            Image(preview.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        if (thumbnail != null) {
            val imageModifier = Modifier.fillMaxSize()
            Image(
                thumbnail.asImageBitmap(),
                contentDescription = media.name,
                modifier = if (reveal != null && thumbnail !== preview && showPreview) {
                    imageModifier.graphicsLayer { alpha = reveal.value }
                } else imageModifier,
                contentScale = ContentScale.Crop,
            )
        }
        AlbumThumbnailBadges(
            media, decoded,
            Modifier.align(Alignment.BottomEnd).padding(8.dp),
            loadMetadata = !fastScrolling,
            photoLocationAllowed = photoLocationAllowed,
        )
    }
}

private fun LayoutCoordinates?.visibleBounds(): Rect? =
    this?.takeIf { it.isAttached }?.boundsInRoot()?.takeUnless { it.isEmpty }

private fun LayoutCoordinates?.entryBounds(): ViewerEntryBounds? {
    val coordinates = this ?: return null
    val visible = coordinates.visibleBounds() ?: return null
    val origin = coordinates.localToRoot(Offset.Zero)
    val size = coordinates.size
    return ViewerEntryBounds(Rect(origin.x, origin.y, origin.x + size.width, origin.y + size.height), visible)
}
