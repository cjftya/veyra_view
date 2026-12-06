package com.core.veyraview.ui.gallery

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.core.veyraview.data.FolderCover
import com.core.veyraview.data.MediaAccess
import com.core.veyraview.data.MediaFolder
import com.core.veyraview.data.MediaRecency
import com.core.veyraview.data.readMediaFolders
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val GalleryBackground = Color(0xFF181818)

private const val FolderTransitionMillis = 360
private val FolderTransitionEasing = CubicBezierEasing(0.55f, 0f, 0.18f, 1f)

internal class AlbumEntryLoad(val folder: MediaFolder, val access: MediaAccess, val token: Int) {
    val window = AlbumWindow()
    var job: Job? = null
}

private val OpenFolderSaver = listSaver<MediaFolder?, Any>(
    save = { folder ->
        folder?.let {
            val recency = it.cover.recency
            listOf(it.id, it.name, it.count, it.cover.uri.toString(), it.cover.isVideo,
                recency.modifiedAt, recency.addedAt, recency.id, recency.takenAtMillis)
        }.orEmpty()
    },
    restore = {
        val recency = if (it.size >= 8) {
            MediaRecency(
                modifiedAt = it[5] as Long,
                addedAt = it[6] as Long,
                id = it[7] as Long,
                takenAtMillis = it.getOrNull(8) as? Long ?: 0L,
            )
        } else {
            MediaRecency(modifiedAt = 0L, addedAt = it[5] as Long, id = 0L)
        }
        MediaFolder(it[0] as String, it[1] as String, it[2] as Int,
            FolderCover(Uri.parse(it[3] as String), it[4] as Boolean, recency))
    },
)

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun GalleryScreen(
    refreshToken: Int,
    albumRefreshToken: Int,
    access: MediaAccess,
    onRequestAccess: () -> Unit,
    onOpenSettings: () -> Unit,
    onRefresh: () -> Unit,
) {
    val context = LocalContext.current
    val gridState = rememberLazyListState()
    var folderColumnCount by rememberSaveable { mutableIntStateOf(0) }
    val layoutSeed = rememberSaveable { Random.nextInt() }
    var openedFolder by rememberSaveable(stateSaver = OpenFolderSaver) { mutableStateOf<MediaFolder?>(null) }
    var entryLoad by remember { mutableStateOf<AlbumEntryLoad?>(null) }
    val accessRefresh = refreshToken.takeUnless { access.full }
    var coverPreview by remember(access, accessRefresh) { mutableStateOf<Bitmap?>(null) }
    val loadingEntry = entryLoad != null && openedFolder == null
    val latestAccess by rememberUpdatedState(access)
    val latestAlbumToken by rememberUpdatedState(albumRefreshToken)
    BackHandler(enabled = loadingEntry) {
        entryLoad = null
        coverPreview = null
    }
    LaunchedEffect(entryLoad) {
        val entry = entryLoad ?: return@LaunchedEffect
        coroutineScope {
            entry.job = launch { entry.window.run(context, entry.access, entry.folder.id, entry.token, anchor = null) }
            // Compose the actual destination card before starting the shared transition.
            snapshotFlow { entry.window.state.let { it.ready || it.error } }.first { it }
            if (entryLoad !== entry) return@coroutineScope
            if (entry.access == latestAccess && entry.token == latestAlbumToken) {
                openedFolder = entry.folder
            } else {
                entryLoad = if (latestAccess.canRead) AlbumEntryLoad(entry.folder, latestAccess, latestAlbumToken) else null
            }
        }
    }
    val result = key(access, accessRefresh) {
        var readToken by remember { mutableStateOf<Int?>(null) }
        produceState<Result<List<MediaFolder>>?>(null, refreshToken, openedFolder == null) {
            if (access.canRead && openedFolder == null && readToken != refreshToken) {
                value = withContext(Dispatchers.IO) {
                    try {
                        Result.success(readMediaFolders(context, access))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                }
                readToken = refreshToken
            }
        }.value
    }

    SharedTransitionLayout(Modifier.fillMaxSize()) {
        AnimatedContent(
            targetState = openedFolder,
            transitionSpec = {
                fadeIn(tween(FolderTransitionMillis, easing = FastOutSlowInEasing)) togetherWith
                    ExitTransition.KeepUntilTransitionsFinished
            },
            label = "Folder and album",
        ) { folder ->
            val visibility = this
            val sharedCard: @Composable (String, Modifier) -> Modifier = { id, modifier ->
                modifier.sharedBounds(
                    sharedContentState = rememberSharedContentState(key = id),
                    animatedVisibilityScope = visibility,
                    boundsTransform = BoundsTransform { _, _ -> tween(FolderTransitionMillis, easing = FolderTransitionEasing) },
                )
            }
            if (folder == null) {
                Box(Modifier.fillMaxSize()) {
                    FolderScreen(
                        result = result,
                        gridState = gridState,
                        previousColumnCount = folderColumnCount,
                        onColumnCountChanged = { folderColumnCount = it },
                        layoutSeed = layoutSeed,
                        access = access,
                        onRequestAccess = onRequestAccess,
                        onOpenSettings = onOpenSettings,
                        onRefresh = onRefresh,
                        sharedCard = sharedCard,
                        onOpenFolder = { selected, bitmap ->
                            if (openedFolder == null && entryLoad == null) {
                                coverPreview = bitmap
                                entryLoad = AlbumEntryLoad(selected, access, albumRefreshToken)
                            }
                        },
                    )
                    AnimatedVisibility(
                        visible = loadingEntry,
                        modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
                        enter = fadeIn(tween(100, delayMillis = 150)),
                    ) {
                        CircularProgressIndicator(color = Color.White)
                    }
                }
            } else {
                AlbumScreen(
                    folder = folder,
                    access = access,
                    refreshToken = albumRefreshToken,
                    coverPreview = coverPreview,
                    entered = transition.currentState == EnterExitState.Visible,
                    active = openedFolder?.id == folder.id,
                    sharedCard = sharedCard,
                    onBack = {
                        openedFolder = null
                        entryLoad = null
                    },
                    entryLoad = entryLoad?.takeIf { it.folder.id == folder.id && it.access == access },
                )
            }
        }
    }
}
