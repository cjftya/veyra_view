package com.core.veyraview.ui.gallery

import android.content.Context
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.platform.LocalContext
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
import com.core.veyraview.data.MediaAccess
import com.core.veyraview.data.MediaFolder
import com.core.veyraview.data.MediaRecency
import com.core.veyraview.data.readAlbumMedia
import com.core.veyraview.ui.viewer.MediaViewer
import com.core.veyraview.ui.viewer.ViewerEntryBounds
import com.core.veyraview.ui.viewer.ViewerReturnTarget
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val AlbumCardShape = RoundedCornerShape(12.dp)
private val AlbumGap = 12.dp
private val AlbumSidePadding = 16.dp
private val AlbumToolbarHeight = 64.dp
private val AlbumFastScrollHeight = 60.dp
private const val FastScrollMinimumItems = 12
private const val AlbumScrollOverlayHoldMillis = 1200L
internal const val AlbumScrollOverlayFadeInMillis = 140
internal const val AlbumScrollOverlayFadeOutMillis = 180

@Composable
internal fun AlbumScreen(
    folder: MediaFolder,
    access: MediaAccess,
    refreshToken: Int,
    coverPreview: Bitmap?,
    preparedResult: Result<List<AlbumMedia>>?,
    entered: Boolean,
    active: Boolean,
    sharedCard: @Composable (String, Modifier) -> Modifier,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    var retry by rememberSaveable(folder.id) { mutableIntStateOf(0) }
    var selectedUri by rememberSaveable(folder.id) { mutableStateOf<String?>(null) }
    var viewerUri by rememberSaveable(folder.id) { mutableStateOf<String?>(null) }
    var viewerPreview by remember(folder.id) { mutableStateOf<Bitmap?>(null) }
    var viewerSourceBounds by remember(folder.id) { mutableStateOf<ViewerEntryBounds?>(null) }
    var viewerEntrySourceHidden by remember(folder.id) { mutableStateOf(false) }
    var returnToUri by remember(folder.id) { mutableStateOf<String?>(null) }
    var returnTarget by remember(folder.id) { mutableStateOf<ViewerReturnTarget?>(null) }
    val closeViewer = {
        viewerUri = null
        viewerPreview = null
        viewerSourceBounds = null
        viewerEntrySourceHidden = false
        returnToUri = null
        returnTarget = null
    }
    val result = key(folder.id, access, refreshToken.takeUnless { access.full }) {
        produceState<Result<List<AlbumMedia>>?>(preparedResult, refreshToken, preparedResult, retry) {
            value = if (retry == 0 && preparedResult != null) preparedResult else loadAlbumResult(context, access, folder.id)
        }.value
    }

    val title = folder.name.ifBlank { stringResource(R.string.gallery_root_folder) }
    val showAlbum = result?.isSuccess == true
    val media = when {
        showAlbum -> result?.getOrNull().orEmpty()
        !access.canRead || (entered && result?.isFailure == true) -> emptyList()
        else -> listOf(AlbumMedia(folder.cover, title))
    }
    val viewerIndex = remember(media, viewerUri) {
        viewerUri?.let { uri -> media.indexOfFirst { it.cover.uri.toString() == uri } } ?: -1
    }
    val viewerOpen = showAlbum && viewerIndex >= 0
    LaunchedEffect(showAlbum, viewerIndex, access.canRead) {
        if ((showAlbum && viewerIndex < 0) || !access.canRead) {
            closeViewer()
        }
    }
    if (media.isNotEmpty()) {
        Box(Modifier.fillMaxSize()) {
            key(showAlbum) {
                AlbumMosaic(
                    folder = folder,
                    title = title,
                    media = media,
                    coverPreview = coverPreview,
                    entered = entered,
                    active = active && !viewerOpen,
                    showPosition = showAlbum,
                    selectedUri = selectedUri,
                    onSelection = { selectedUri = it },
                    sharedCard = sharedCard,
                    onOpenMedia = { item, thumbnail, sourceBounds ->
                        viewerPreview = thumbnail
                        viewerSourceBounds = sourceBounds
                        viewerUri = item.cover.uri.toString()
                    },
                    returnToUri = returnToUri,
                    openingUri = viewerUri,
                    hideOpeningCard = viewerEntrySourceHidden,
                    onReturnPositioned = { returnTarget = ViewerReturnTarget(it) },
                    onBack = onBack,
                )
            }
            if (viewerOpen) {
                MediaViewer(
                    media = media,
                    startIndex = viewerIndex,
                    preview = viewerPreview,
                    sourceBounds = viewerSourceBounds,
                    onEntrySourceHiddenChange = { viewerEntrySourceHidden = it },
                    returnTarget = returnTarget,
                    onBack = { visibleUri ->
                        if (visibleUri == null) {
                            returnTarget = ViewerReturnTarget(bounds = null)
                        } else {
                            returnToUri = visibleUri
                        }
                    },
                    onClosed = closeViewer,
                )
            }
        }
    } else {
        BackHandler(enabled = active, onBack = onBack)
        Column(Modifier.fillMaxSize().galleryParallax(horizontal = true) { 0L }.safeDrawingPadding()) {
            AlbumToolbar(title = title, position = "", onBack = onBack)
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                when {
                    result?.isFailure == true -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(stringResource(R.string.album_load_error), color = Color.White)
                        TextButton(onClick = { retry++ }) { Text(stringResource(R.string.gallery_retry)) }
                    }
                    result == null -> CircularProgressIndicator(color = Color.White)
                    else -> Text(stringResource(R.string.album_empty), color = Color.White)
                }
            }
        }
    }
}

internal suspend fun loadAlbumResult(context: Context, access: MediaAccess, folderId: String): Result<List<AlbumMedia>> =
    withContext(Dispatchers.IO) {
        try {
            Result.success(if (access.canRead) readAlbumMedia(context, access, folderId) else emptyList())
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlbumMosaic(
    folder: MediaFolder,
    title: String,
    media: List<AlbumMedia>,
    coverPreview: Bitmap?,
    entered: Boolean,
    active: Boolean,
    showPosition: Boolean,
    selectedUri: String?,
    onSelection: (String) -> Unit,
    sharedCard: @Composable (String, Modifier) -> Modifier,
    onOpenMedia: (AlbumMedia, Bitmap?, ViewerEntryBounds?) -> Unit,
    returnToUri: String?,
    openingUri: String?,
    hideOpeningCard: Boolean,
    onReturnPositioned: (Rect?) -> Unit,
    onBack: () -> Unit,
) {
    val coverIndex = if (media.firstOrNull()?.cover?.uri == folder.cover.uri) 0 else -1
    val albumInsets = WindowInsets.safeDrawing.union(WindowInsets.systemBarsIgnoringVisibility)
    val insetPadding = albumInsets.asPaddingValues()
    val layoutDirection = LocalLayoutDirection.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val availableWidth = (maxWidth - insetPadding.calculateLeftPadding(layoutDirection) -
            insetPadding.calculateRightPadding(layoutDirection)).coerceAtLeast(0.dp)
        val availableHeight = (maxHeight - insetPadding.calculateTopPadding() -
            insetPadding.calculateBottomPadding()).coerceAtLeast(0.dp)
        val showFastScroll = showPosition && media.size >= FastScrollMinimumItems && availableHeight >= 212.dp
        val footerHeight = if (showFastScroll) AlbumFastScrollHeight else 0.dp
        val bodyHeight = availableHeight - AlbumToolbarHeight - footerHeight
        val preferredEdge = minOf(availableWidth * 0.42f, (bodyHeight * 0.84f - AlbumGap) / 2, 248.dp)
            .coerceAtLeast(0.dp)
        val density = LocalDensity.current
        val edgePx = with(density) { preferredEdge.roundToPx() }
        val gapPx = with(density) { AlbumGap.roundToPx() }
        val rows = with(density) {
            albumRowCount((availableHeight - AlbumToolbarHeight).roundToPx(), footerHeight.roundToPx(), edgePx, gapPx, media.size)
        }
        val groups = remember(media, rows) { albumTileGroups(media.map { it.aspectRatio }, rows) }
        val anchor = remember(media, rows) {
            media.indexOfFirst { it.cover.uri.toString() == selectedUri }.coerceAtLeast(0)
        }
        val pitchPx = edgePx + gapPx
        val pitch = with(density) { pitchPx.toDp() }
        val gap = with(density) { gapPx.toDp() }
        val gridHeight = with(density) { (rows * pitchPx - gapPx).toDp() }
        val paddingPx = with(density) { AlbumSidePadding.roundToPx() }
        val viewportWidth = with(density) { availableWidth.roundToPx() }
        val positions = remember(groups, pitchPx, gapPx, paddingPx, viewportWidth) {
            AlbumScrollPositions(groups, pitchPx, gapPx, paddingPx, viewportWidth)
        }
        val (firstGroup, firstOffset) = remember(positions, anchor) { positions.startFor(anchor) }
        val listState = key(rows) { rememberLazyListState(firstGroup, firstOffset) }
        val cardCoordinates = remember(listState) { mutableMapOf<String, LayoutCoordinates>() }
        LaunchedEffect(returnToUri, media, listState, positions) {
            val uri = returnToUri ?: return@LaunchedEffect
            val index = media.indexOfFirst { it.cover.uri.toString() == uri }
            if (index < 0) {
                onReturnPositioned(null)
                return@LaunchedEffect
            }

            val originalBounds = cardCoordinates[uri].visibleBounds()
            if (uri == openingUri && originalBounds != null) {
                onReturnPositioned(originalBounds)
                return@LaunchedEffect
            }

            val (group, offset) = positions.startFor(index)
            listState.scrollToItem(group, offset)
            onSelection(uri)
            var bounds = cardCoordinates[uri].visibleBounds()
            repeat(2) {
                if (bounds == null) {
                    withFrameNanos { }
                    bounds = cardCoordinates[uri].visibleBounds()
                }
            }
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
        var fastScrollTouching by remember(listState) { mutableStateOf(false) }
        val scrollOverlaysEnabled = entered && showPosition && active && closingViewport == null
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
        LaunchedEffect(listState, media, entered, showPosition) {
            if (entered && showPosition) {
                snapshotFlow { (closingViewport ?: visible).closest }
                    .collect { index -> media.getOrNull(index)?.let { onSelection(it.cover.uri.toString()) } }
            }
        }

        val backgroundScrollOffset = remember(listState, positions) {
            { positions.scrollOffsetAt(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) }
        }
        Spacer(Modifier.matchParentSize().galleryParallax(horizontal = true, scrollOffset = backgroundScrollOffset))
        Column(Modifier.fillMaxSize().windowInsetsPadding(albumInsets)) {
            AlbumToolbar(
                title = title,
                position = when {
                    !showPosition -> ""
                    displayedItems.first == displayedItems.last -> {
                        stringResource(R.string.album_position, displayedItems.first + 1, media.size)
                    }
                    else -> stringResource(
                        R.string.album_visible_range, displayedItems.first + 1, displayedItems.last + 1, media.size,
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
                    modifier = Modifier.fillMaxWidth().height(gridHeight),
                    contentPadding = PaddingValues(horizontal = AlbumSidePadding),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                    userScrollEnabled = entered && showPosition && active && closingViewport == null,
                ) {
                    items(groups, key = { media[it.startIndex].cover.uri }) { group ->
                        Box(Modifier.size(pitch * group.columnCount - gap, gridHeight)) {
                            group.tiles.forEachIndexed { offset, tile ->
                                val index = group.startIndex + offset
                                val item = media[index]
                                val width = pitch * tile.columns - gap
                                val height = pitch * tile.rows - gap
                                val size = with(density) { Size(width.roundToPx(), height.roundToPx()) }
                                val placement = Modifier.offset(pitch * tile.column, pitch * tile.row)
                                key(item.cover.uri) {
                                    val uri = remember(item.cover.uri) { item.cover.uri.toString() }
                                    val card = if (index == sharedIndex) {
                                        sharedCard(folder.id, placement)
                                    } else {
                                        placement.graphicsLayer { alpha = otherCardAlpha.value }
                                    }
                                    val visibility = if (hideOpeningCard && uri == openingUri) {
                                        Modifier.graphicsLayer { alpha = 0f }
                                    } else Modifier
                                    DisposableEffect(cardCoordinates, uri) {
                                        onDispose { cardCoordinates.remove(uri) }
                                    }
                                    AlbumCard(
                                        media = item,
                                        size = size,
                                        preview = coverPreview.takeIf { index == coverIndex },
                                        keepPreview = !entered,
                                        modifier = card.size(width, height).then(visibility),
                                        onPositioned = { cardCoordinates[uri] = it },
                                        onOpen = if (entered && showPosition && active && closingViewport == null) {
                                            { thumbnail, bounds -> onOpenMedia(item, thumbnail, bounds) }
                                        } else null,
                                    )
                                }
                            }
                        }
                    }
                }
                AlbumScrollDate(
                    recency = media.getOrNull(displayedItems.closest)?.cover?.recency,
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
                                media = media,
                                visible = scrollOverlaysVisible,
                                enabled = scrollOverlaysEnabled,
                                onTouchChange = { fastScrollTouching = it },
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
private fun AlbumScrollDate(recency: MediaRecency?, visible: Boolean, modifier: Modifier) {
    val locale = LocalConfiguration.current.locales[0]
    val formatter = remember(locale) { AlbumDateFormatter(locale) }
    val takenAt = recency?.takenAtMillis ?: 0L
    val albumDate = recency?.albumDateMillis ?: 0L
    val date = remember(albumDate, formatter) { formatter.date(albumDate) }
    val time = remember(takenAt, formatter) { formatter.time(takenAt) }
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
    media: List<AlbumMedia>,
    visible: Boolean,
    enabled: Boolean,
    onTouchChange: (Boolean) -> Unit,
    modifier: Modifier,
) {
    val scope = rememberCoroutineScope()
    var scrubValue by remember { mutableStateOf<Float?>(null) }
    var finishDrag by remember { mutableStateOf<Job?>(null) }
    val scrollProgress by remember(listState, positions) {
        derivedStateOf { positions.progressAt(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset) }
    }
    val finishSeek: () -> Unit = {
        finishDrag?.cancel()
        finishDrag = scope.launch {
            withFrameNanos { }
            scrubValue = null
        }
    }
    AlbumFastScrollBar(
        value = scrubValue ?: scrollProgress,
        visible = visible,
        enabled = enabled,
        previewAt = { progress -> media[positions.previewIndex(progress).coerceIn(media.indices)].cover },
        onTouchChange = { touching ->
            onTouchChange(touching)
            if (!touching) finishSeek()
        },
        onValueChange = { value ->
            finishDrag?.cancel()
            scrubValue = value
            val (group, offset) = positions.positionFor(value)
            listState.requestScrollToItem(group, offset)
        },
        onValueChangeFinished = finishSeek,
        modifier = modifier,
    )
}

private data class AlbumVisibleItems(val first: Int, val last: Int, val closest: Int)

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
private fun AlbumToolbar(title: String, position: String, onBack: () -> Unit) {
    val backLabel = stringResource(R.string.album_back)
    Row(
        modifier = Modifier.fillMaxWidth().height(AlbumToolbarHeight).padding(start = 4.dp, end = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = backLabel }) {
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
    size: Size,
    preview: Bitmap?,
    keepPreview: Boolean,
    modifier: Modifier,
    onPositioned: (LayoutCoordinates) -> Unit,
    onOpen: ((Bitmap?, ViewerEntryBounds?) -> Unit)?,
) {
    var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val decoded = rememberAlbumThumbnail(media.cover, size)
    val thumbnail = if (keepPreview) preview ?: decoded?.bitmap else decoded?.bitmap ?: preview
    val card = modifier.clip(AlbumCardShape).background(Color(0xFF222225)).onGloballyPositioned {
        coordinates = it
        onPositioned(it)
    }
    Box(if (onOpen == null) card else card.clickable { onOpen(thumbnail, coordinates.entryBounds()) }) {
        if (thumbnail != null) {
            Image(
                thumbnail.asImageBitmap(),
                contentDescription = media.name,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        }
        AlbumThumbnailBadges(media, decoded, Modifier.align(Alignment.BottomEnd).padding(8.dp))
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
