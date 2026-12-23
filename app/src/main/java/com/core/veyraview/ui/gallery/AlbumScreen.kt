package com.core.veyraview.ui.gallery

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBarsIgnoringVisibility
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.core.veyraview.R
import com.core.veyraview.data.MediaFolder
import com.core.veyraview.ui.viewer.MediaViewer
import com.core.veyraview.ui.viewer.ViewerEntryBounds
import com.core.veyraview.ui.viewer.ViewerReturnTarget

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlbumScreen(
    folder: MediaFolder,
    loadKey: AlbumLoadKey,
    photoLocationAllowed: Boolean = false,
    session: AlbumSession,
    coverPreview: Bitmap?,
    ambientCache: GalleryPaletteCache = remember { GalleryPaletteCache() },
    entered: Boolean,
    active: Boolean,
    sharedCard: @Composable (String, Modifier) -> Modifier,
    onBack: () -> Unit,
) {
    val ambient = remember(folder.id, ambientCache) { GalleryAmbientController(ambientCache) }
    var retry by rememberSaveable(folder.id) { mutableIntStateOf(0) }
    var albumRank by rememberSaveable(folder.id) { mutableIntStateOf(0) }
    var albumOffset by rememberSaveable(folder.id) { mutableIntStateOf(0) }
    var albumUri by rememberSaveable(folder.id) { mutableStateOf<String?>(null) }
    var viewerRank by rememberSaveable(folder.id) { mutableIntStateOf(-1) }
    var viewerUri by rememberSaveable(folder.id) { mutableStateOf<String?>(null) }
    var openingUri by remember(folder.id) { mutableStateOf<String?>(null) }
    var viewerPreview by remember(folder.id) { mutableStateOf<Bitmap?>(null) }
    var viewerSourceBounds by remember(folder.id) { mutableStateOf<ViewerEntryBounds?>(null) }
    var viewerEntrySourceHidden by remember(folder.id) { mutableStateOf(false) }
    var returnRank by remember(folder.id) { mutableStateOf<Int?>(null) }
    var returnUri by remember(folder.id) { mutableStateOf<String?>(null) }
    var returnTarget by remember(folder.id) { mutableStateOf<ViewerReturnTarget?>(null) }
    val closeViewer = {
        viewerRank = -1
        viewerUri = null
        openingUri = null
        viewerPreview = null
        viewerSourceBounds = null
        viewerEntrySourceHidden = false
        returnRank = null
        returnUri = null
        returnTarget = null
    }
    var previousLoadKey by remember(session) { mutableStateOf(loadKey) }
    val requestKey = loadKey.copy(retry = retry)
    LaunchedEffect(session, requestKey, active) {
        if (!active) return@LaunchedEffect
        if (previousLoadKey != loadKey) {
            if (returnRank != null || returnTarget != null) closeViewer()
            else {
                openingUri = null
                viewerPreview = null
                viewerSourceBounds = null
                viewerEntrySourceHidden = false
            }
            previousLoadKey = loadKey
        }
        val anchor = if (viewerRank >= 0) AlbumAnchor(viewerRank, viewerUri)
        else if (albumRank > 0 || albumUri != null) AlbumAnchor(albumRank, albumUri) else null
        session.request(requestKey, anchor)
    }

    val window = session.windowFor(requestKey)
    val status by remember(window) {
        derivedStateOf(structuralEqualityPolicy()) {
            window?.state?.copy(index = null, pages = emptyMap()) ?: AlbumWindowState()
        }
    }
    val title = folder.name.ifBlank { stringResource(R.string.gallery_root_folder) }
    val count = status.count ?: 0
    val showAlbum = status.ready && count > 0
    val viewerOpen = showAlbum && viewerRank >= 0
    var appliedRestore by remember(window) { mutableStateOf(false) }
    val restoreRank = status.restoredRank.takeUnless { appliedRestore }
    val entryRank = remember(window, showAlbum) { restoreRank ?: albumRank }
    val entryOffset = remember(window, showAlbum) { albumOffset }
    LaunchedEffect(window, showAlbum, status.ready, loadKey.access.canRead, restoreRank) {
        if (!loadKey.access.canRead || (status.ready && count == 0)) closeViewer()
        if (showAlbum && restoreRank != null) {
            if (viewerRank >= 0) viewerRank = restoreRank
            albumRank = restoreRank
            appliedRestore = true
        }
    }

    if (showAlbum && window != null) {
        Box(Modifier.fillMaxSize()) {
            key(window) {
                AlbumMosaic(
                    folder = folder,
                    title = title,
                    window = window,
                    mediaCount = count,
                    coverPreview = coverPreview,
                    ambient = ambient,
                    entered = entered,
                    photoLocationAllowed = photoLocationAllowed,
                    active = active && !viewerOpen,
                    initialRank = entryRank,
                    initialOffset = entryOffset,
                    onAnchor = { rank, uri, offset ->
                        albumRank = rank
                        albumUri = uri
                        albumOffset = offset
                    },
                    sharedCard = sharedCard,
                    onOpenMedia = { rank, item, thumbnail, sourceBounds ->
                        viewerPreview = thumbnail
                        viewerSourceBounds = sourceBounds
                        viewerUri = item.cover.uri.toString()
                        openingUri = viewerUri
                        viewerRank = rank
                    },
                    returnRank = returnRank,
                    returnUri = returnUri,
                    openingUri = openingUri,
                    hideOpeningCard = viewerEntrySourceHidden,
                    onReturnPositioned = {
                        if (returnTarget == null) {
                            returnTarget = ViewerReturnTarget(it)
                            returnRank = null
                        }
                    },
                    onBack = onBack,
                )
                if (viewerOpen) {
                    MediaViewer(
                        count = count,
                        itemAt = window::item,
                        startIndex = (restoreRank ?: viewerRank).coerceIn(0, count - 1),
                        preview = viewerPreview,
                        sourceBounds = viewerSourceBounds,
                        photoLocationAllowed = photoLocationAllowed,
                        onPage = { rank, direction, uri ->
                            viewerRank = rank
                            viewerUri = uri
                            window.request(rank, direction, viewer = true)
                        },
                        onEntrySourceHiddenChange = { viewerEntrySourceHidden = it },
                        returnTarget = returnTarget,
                        onBack = { rank, uri ->
                            returnUri = uri
                            returnRank = rank
                        },
                        onClosed = closeViewer,
                    )
                }
            }
        }
    } else {
        BackHandler(enabled = active, onBack = onBack)
        Column(
            Modifier.fillMaxSize().galleryParallax(horizontal = true) { 0L }
                .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.systemBarsIgnoringVisibility)),
        ) {
            AlbumToolbar(title = title, position = "", onBack = onBack)
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                when {
                    status.error -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(stringResource(R.string.album_load_error), color = Color.White)
                        TextButton(onClick = { retry++ }) { Text(stringResource(R.string.gallery_retry)) }
                    }
                    loadKey.access.canRead && !status.ready -> CircularProgressIndicator(color = Color.White)
                    else -> Text(stringResource(R.string.album_empty), color = Color.White)
                }
            }
        }
    }
}
