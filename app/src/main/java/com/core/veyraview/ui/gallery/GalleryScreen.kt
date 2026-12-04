package com.core.veyraview.ui.gallery

import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.core.veyraview.data.AlbumMedia
import com.core.veyraview.data.FolderCover
import com.core.veyraview.data.MediaAccess
import com.core.veyraview.data.MediaFolder
import com.core.veyraview.data.MediaRecency
import com.core.veyraview.data.readMediaFolders
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val GalleryBackground = Color(0xFF181818)

private const val FolderTransitionMillis = 350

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
    val accessRefresh = refreshToken.takeUnless { access.full }
    var coverPreview by remember(access, accessRefresh) { mutableStateOf<Bitmap?>(null) }
    var openingFolder by remember(access, accessRefresh) { mutableStateOf<MediaFolder?>(null) }
    var preparedAlbum by remember(refreshToken, access) { mutableStateOf<Pair<String, Result<List<AlbumMedia>>>?>(null) }
    val result = key(access, accessRefresh) {
        produceState<Result<List<MediaFolder>>?>(null, refreshToken) {
            if (access.canRead) {
                value = withContext(Dispatchers.IO) {
                    try {
                        Result.success(readMediaFolders(context, access))
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        Result.failure(error)
                    }
                }
            }
        }.value
    }

    LaunchedEffect(openingFolder, refreshToken) {
        val folder = openingFolder ?: return@LaunchedEffect
        val album = loadAlbumResult(context, access, folder.id)
        preparedAlbum = folder.id to album
        openedFolder = folder
        openingFolder = null
    }

    BackHandler(enabled = openingFolder != null) { openingFolder = null }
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
                    boundsTransform = BoundsTransform { _, _ -> tween(FolderTransitionMillis, easing = FastOutSlowInEasing) },
                )
            }
            if (folder == null) {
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
                        if (openedFolder == null && openingFolder == null) {
                            coverPreview = bitmap
                            openingFolder = selected
                        }
                    },
                )
            } else {
                AlbumScreen(
                    folder = folder,
                    access = access,
                    refreshToken = refreshToken,
                    coverPreview = coverPreview,
                    preparedResult = preparedAlbum?.takeIf { it.first == folder.id }?.second,
                    entered = transition.currentState == EnterExitState.Visible,
                    active = openedFolder?.id == folder.id,
                    sharedCard = sharedCard,
                    onBack = { openedFolder = null },
                )
            }
        }
    }
}
