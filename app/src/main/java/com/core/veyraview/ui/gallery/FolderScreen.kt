package com.core.veyraview.ui.gallery

import android.graphics.Bitmap
import android.util.Size
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.core.veyraview.R
import com.core.veyraview.data.FolderCover
import com.core.veyraview.data.MediaAccess
import com.core.veyraview.data.MediaFolder
import com.core.veyraview.data.loadFolderCover
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val CardBackground = Color(0xFF242427)
private val FolderCardShape = RoundedCornerShape(8.dp)
private val FolderCardShadow = Shadow(
    radius = 7.dp,
    color = Color(0xFF4E4E52).copy(alpha = 0.24f),
    offset = DpOffset(x = 4.dp, y = 3.dp),
)
private val TileGap = 16.dp
private val GridHorizontalPadding = 16.dp
private val MaxGalleryWidth = 480.dp
private val ToolbarHeight = 64.dp
private val ToolbarLogoMonochrome = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.102f, 0.343f, 0.035f, 0f, 132f,
            0.102f, 0.343f, 0.035f, 0f, 132f,
            0.102f, 0.343f, 0.035f, 0f, 132f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)
internal val FolderCoverDispatcher = Dispatchers.IO.limitedParallelism(2)

@Composable
internal fun FolderScreen(
    result: Result<List<MediaFolder>>?,
    gridState: LazyListState,
    previousColumnCount: Int,
    onColumnCountChanged: (Int) -> Unit,
    layoutSeed: Int,
    access: MediaAccess,
    onRequestAccess: () -> Unit,
    onOpenSettings: () -> Unit,
    onRefresh: () -> Unit,
    sharedCard: @Composable (String, Modifier) -> Modifier,
    onOpenFolder: (MediaFolder, Bitmap?) -> Unit,
) {
    val folders = result?.getOrNull().orEmpty()
    val safePadding = WindowInsets.safeDrawing.asPaddingValues()
    val layoutDirection = LocalLayoutDirection.current
    val toolbar: @Composable () -> Unit = {
        FolderToolbar(access, onRequestAccess, onOpenSettings, onRefresh)
    }

    BoxWithConstraints(
        Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        val availableWidth = (maxWidth - safePadding.calculateLeftPadding(layoutDirection) -
            safePadding.calculateRightPadding(layoutDirection)).coerceAtLeast(0.dp)
        val availableHeight = (maxHeight - safePadding.calculateTopPadding() -
            safePadding.calculateBottomPadding()).coerceAtLeast(0.dp)
        val twoColumnWidth = minOf(availableWidth, MaxGalleryWidth, availableHeight)
        val cell = ((twoColumnWidth - GridHorizontalPadding * 2 - TileGap) / 2).coerceAtLeast(0.dp)
        val columnCount = with(LocalDensity.current) {
            folderColumnCount(
                availableWidth = availableWidth.roundToPx(),
                twoColumnWidth = twoColumnWidth.roundToPx(),
                cell = cell.roundToPx(),
                gap = TileGap.roundToPx(),
                folderCount = folders.size,
            )
        }
        val galleryWidth = if (columnCount == 3) twoColumnWidth + cell + TileGap else twoColumnWidth
        if (folders.isNotEmpty()) {
            FolderGrid(
                folders,
                layoutSeed,
                gridState,
                galleryWidth = galleryWidth,
                columnCount = columnCount,
                previousColumnCount = previousColumnCount,
                onColumnCountChanged = onColumnCountChanged,
                contentPadding = PaddingValues(
                    top = safePadding.calculateTopPadding(),
                    bottom = safePadding.calculateBottomPadding() + 16.dp,
                ),
                toolbar = toolbar,
                sharedCard = sharedCard,
                onOpenFolder = onOpenFolder,
            )
        } else {
            Spacer(Modifier.matchParentSize().galleryParallax(horizontal = false) { 0L })
            Column(
                Modifier.windowInsetsPadding(WindowInsets.safeDrawing).widthIn(max = galleryWidth).fillMaxSize(),
            ) {
                toolbar()
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    when {
                        !access.canRead -> FolderMessage(R.string.gallery_permission, R.string.gallery_allow, onRequestAccess)
                        result == null -> CircularProgressIndicator(color = Color.White)
                        result.isFailure -> FolderMessage(R.string.gallery_load_error, R.string.gallery_retry, onRefresh)
                        else -> FolderMessage(if (access.full) R.string.gallery_empty else R.string.gallery_empty_selected)
                    }
                }
            }
        }
        if (folders.isNotEmpty()) {
            Spacer(
                Modifier.fillMaxWidth().height(safePadding.calculateTopPadding() + 28.dp).drawWithCache {
                    val fadeDistance = 56.dp.toPx()
                    val gradient = Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.82f),
                        0.18f to Color.Black.copy(alpha = 0.75f),
                        0.38f to Color.Black.copy(alpha = 0.54f),
                        0.58f to Color.Black.copy(alpha = 0.30f),
                        0.80f to Color.Black.copy(alpha = 0.08f),
                        1f to Color.Transparent,
                    )
                    onDrawBehind {
                        val progress = if (gridState.firstVisibleItemIndex == 0) {
                            (gridState.firstVisibleItemScrollOffset / fadeDistance).coerceIn(0f, 1f)
                        } else {
                            1f
                        }
                        if (progress > 0f) {
                            val alpha = progress * progress * (3f - 2f * progress)
                            drawRect(gradient, alpha = alpha)
                        }
                    }
                },
            )
        }
    }
}

@Composable
private fun FolderGrid(
    folders: List<MediaFolder>,
    seed: Int,
    state: LazyListState,
    galleryWidth: Dp,
    columnCount: Int,
    previousColumnCount: Int,
    onColumnCountChanged: (Int) -> Unit,
    contentPadding: PaddingValues,
    toolbar: @Composable () -> Unit,
    sharedCard: @Composable (String, Modifier) -> Modifier,
    onOpenFolder: (MediaFolder, Bitmap?) -> Unit,
) {
    val groups = remember(folders.size, seed, columnCount) { folderTileGroups(folders.size, seed, columnCount) }
    val density = LocalDensity.current

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val cellSize = ((galleryWidth - GridHorizontalPadding * 2 - TileGap * (columnCount - 1)) / columnCount)
            .coerceAtLeast(0.dp)
        val pitch = cellSize + TileGap
        val scrollAnchor = remember(state, columnCount, previousColumnCount, folders.size, seed) {
            if (previousColumnCount > 0 && previousColumnCount != columnCount && state.firstVisibleItemIndex > 0) {
                val previousGroups = folderTileGroups(folders.size, seed, previousColumnCount)
                previousGroups.getOrNull(state.firstVisibleItemIndex - 1)?.let {
                    it.startIndex to state.firstVisibleItemScrollOffset
                }
            } else {
                null
            }
        }
        LaunchedEffect(columnCount, previousColumnCount, scrollAnchor) {
            if (previousColumnCount != columnCount) {
                scrollAnchor?.let { (folderIndex, offset) ->
                    val groupIndex = groups.indexOfLast { it.startIndex <= folderIndex }
                    val group = groups[groupIndex]
                    val tile = group.tiles[folderIndex - group.startIndex]
                    val tileTop = with(density) { (pitch * tile.row).roundToPx() }
                    val tileHeight = with(density) { (pitch * tile.rows - TileGap).roundToPx() }
                    state.requestScrollToItem(
                        index = groupIndex + 1,
                        scrollOffset = tileTop + offset.coerceAtMost((tileHeight - 1).coerceAtLeast(0)),
                    )
                }
                onColumnCountChanged(columnCount)
            }
        }
        val scrollStarts = remember(groups, pitch, density) {
            with(density) {
                folderScrollStarts(groups, ToolbarHeight.roundToPx(), TileGap.roundToPx()) { group ->
                    (pitch * group.rowCount - TileGap).roundToPx()
                }
            }
        }
        val backgroundScrollOffset = remember(state, scrollStarts) {
            { scrollStarts.getOrNull(state.firstVisibleItemIndex)?.plus(state.firstVisibleItemScrollOffset) ?: 0L }
        }
        Spacer(Modifier.matchParentSize().galleryParallax(horizontal = false, scrollOffset = backgroundScrollOffset))
        LazyColumn(
            state = state,
            modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .widthIn(max = galleryWidth).fillMaxSize(),
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(TileGap),
        ) {
            item(key = "folders_toolbar") { toolbar() }
            items(groups, key = { folders[it.startIndex].id }) { group ->
                Box(
                    Modifier.fillMaxWidth().padding(horizontal = GridHorizontalPadding)
                        .height(pitch * group.rowCount - TileGap),
                ) {
                    group.tiles.forEachIndexed { index, tile ->
                        val folder = folders[group.startIndex + index]
                        val width = pitch * tile.columns - TileGap
                        val height = pitch * tile.rows - TileGap
                        val coverSize = with(density) { Size(width.roundToPx(), height.roundToPx()) }
                        key(folder.id) {
                            FolderCard(
                                folder = folder,
                                wide = tile.columns > 1,
                                coverSize = coverSize,
                                modifier = sharedCard(folder.id, Modifier.offset(pitch * tile.column, pitch * tile.row))
                                    .size(width, height),
                                onOpen = { onOpenFolder(folder, it) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderToolbar(
    access: MediaAccess,
    onRequestAccess: () -> Unit,
    onOpenSettings: () -> Unit,
    onRefresh: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val optionsLabel = stringResource(R.string.gallery_options)
    Row(
        modifier = Modifier.fillMaxWidth().height(ToolbarHeight).padding(start = 20.dp, end = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(
            painter = painterResource(R.drawable.folder_toolbar_logo),
            contentDescription = stringResource(R.string.app_name),
            modifier = Modifier.size(width = 40.dp, height = 30.dp).semantics { heading() },
            contentScale = ContentScale.Fit,
            colorFilter = ToolbarLogoMonochrome,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (access.canRead) {
                IconButton(onClick = onRefresh) {
                    Icon(painterResource(R.drawable.ic_gallery_refresh), stringResource(R.string.gallery_refresh))
                }
            }
            Box {
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.semantics { contentDescription = optionsLabel },
                ) {
                    Canvas(Modifier.size(24.dp)) {
                        for (offset in -1..1) {
                            drawCircle(Color.White, 1.7.dp.toPx(), Offset(center.x, center.y + offset * 6.dp.toPx()))
                        }
                    }
                }
                DropdownMenu(
                    expanded = menuOpen,
                    onDismissRequest = { menuOpen = false },
                    shape = RoundedCornerShape(16.dp),
                ) {
                    if (access.selected && !access.full) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.gallery_change_selection)) }, onClick = {
                            menuOpen = false
                            onRequestAccess()
                        })
                    }
                    DropdownMenuItem(text = { Text(stringResource(R.string.gallery_settings)) }, onClick = {
                        menuOpen = false
                        onOpenSettings()
                    })
                }
            }
        }
    }
}

@Composable
private fun FolderCard(
    folder: MediaFolder,
    wide: Boolean,
    coverSize: Size,
    modifier: Modifier,
    onOpen: (Bitmap?) -> Unit,
) {
    val thumbnail = rememberGalleryThumbnail(folder.cover, coverSize)
    Box(
        modifier
            .dropShadow(shape = FolderCardShape, shadow = FolderCardShadow)
            .border(width = 1.dp, color = Color(0xFF68686E).copy(alpha = 0.16f), shape = FolderCardShape)
            .clip(FolderCardShape)
            .background(CardBackground)
            .clickable { onOpen(thumbnail) }
            .semantics(mergeDescendants = true) {},
    ) {
        if (thumbnail != null) {
            Image(
                bitmap = thumbnail.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                alignment = Alignment.Center,
                contentScale = ContentScale.Crop,
            )
        }
        Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.9f)),
            ),
        )
        Column(Modifier.align(Alignment.BottomStart).padding(if (wide) 16.dp else 12.dp)) {
            Text(
                text = folder.name.ifBlank { stringResource(R.string.gallery_root_folder) },
                color = Color.White,
                style = if (wide) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = pluralStringResource(R.plurals.gallery_item_count, folder.count, folder.count),
                modifier = Modifier.padding(top = 3.dp),
                color = Color.White.copy(alpha = 0.85f),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
internal fun rememberGalleryThumbnail(cover: FolderCover, size: Size): Bitmap? {
    val context = LocalContext.current
    return key(cover, size) {
        produceState<Bitmap?>(null) {
            if (size.width > 0 && size.height > 0) {
                value = withContext(FolderCoverDispatcher) {
                    runCatching { loadFolderCover(context, cover, size) }.getOrNull()
                }
            }
        }.value
    }
}

@Composable
private fun FolderMessage(message: Int, action: Int? = null, onAction: () -> Unit = {}) {
    Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(message), textAlign = TextAlign.Center, color = Color.White.copy(alpha = 0.8f))
            if (action != null) Button(onClick = onAction) { Text(stringResource(action)) }
        }
    }
}
