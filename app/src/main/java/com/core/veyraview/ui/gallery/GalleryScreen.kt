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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

private const val FolderTransitionMillis = 300
private val FolderTransitionEasing = CubicBezierEasing(0.55f, 0f, 0.18f, 1f)

private data class OpenAlbum(val folder: MediaFolder, val session: AlbumSession)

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
    photoLocationAllowed: Boolean,
    onRequestAccess: () -> Unit,
    onOpenSettings: () -> Unit,
    onRetry: () -> Unit,
) {
    val context = LocalContext.current
    val gridState = rememberLazyListState()
    var folderColumnCount by rememberSaveable { mutableIntStateOf(0) }
    val layoutSeed = rememberSaveable { Random.nextInt() }
    var openedFolder by rememberSaveable(stateSaver = OpenFolderSaver) { mutableStateOf<MediaFolder?>(null) }
    var openingFolder by remember { mutableStateOf<MediaFolder?>(null) }
    val sessionFolder = openedFolder ?: openingFolder
    val session = remember(sessionFolder?.id) { sessionFolder?.let { AlbumSession() } }
    val loadKey = AlbumLoadKey(access, refreshToken)
    val accessRefresh = refreshToken.takeUnless { access.full }
    var coverPreview by remember(access, accessRefresh) { mutableStateOf<Bitmap?>(null) }
    val ambientCache = remember(access, accessRefresh) { GalleryPaletteCache() }
    val folderAmbient = remember(ambientCache) { GalleryAmbientController(ambientCache) }
    val latestLoadKey by rememberUpdatedState(loadKey)
    BackHandler(enabled = openingFolder != null) {
        openingFolder = null
        coverPreview = null
    }
    LaunchedEffect(session, context) {
        if (session != null && sessionFolder != null) session.run(context, sessionFolder.id)
    }
    LaunchedEffect(openingFolder, session, loadKey) {
        val folder = openingFolder ?: return@LaunchedEffect
        if (session == null || !access.canRead) {
            openingFolder = null
            return@LaunchedEffect
        }
        session.request(loadKey)
        // Compose the actual destination card before starting the shared transition.
        snapshotFlow { session.windowFor(loadKey)?.state }.first { it?.let { it.ready || it.error } == true }
        if (openingFolder === folder && loadKey == latestLoadKey) {
            openedFolder = folder
            openingFolder = null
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
            targetState = openedFolder?.let { OpenAlbum(it, checkNotNull(session)) },
            contentKey = { it?.folder?.id },
            transitionSpec = {
                fadeIn(tween(FolderTransitionMillis, easing = FastOutSlowInEasing)) togetherWith
                    ExitTransition.KeepUntilTransitionsFinished
            },
            label = "Folder and album",
        ) { album ->
            val visibility = this
            val sharedCard: @Composable (String, Modifier) -> Modifier = { id, modifier ->
                modifier.sharedBounds(
                    sharedContentState = rememberSharedContentState(key = id),
                    animatedVisibilityScope = visibility,
                    boundsTransform = BoundsTransform { _, _ -> tween(FolderTransitionMillis, easing = FolderTransitionEasing) },
                )
            }
            if (album == null) {
                Box(Modifier.fillMaxSize()) {
                    FolderScreen(
                        result = result,
                        gridState = gridState,
                        previousColumnCount = folderColumnCount,
                        onColumnCountChanged = { folderColumnCount = it },
                        layoutSeed = layoutSeed,
                        ambient = folderAmbient,
                        ambientActive = openedFolder == null && transition.currentState == EnterExitState.Visible,
                        access = access,
                        onRequestAccess = onRequestAccess,
                        onOpenSettings = onOpenSettings,
                        onRetry = onRetry,
                        sharedCard = sharedCard,
                        onOpenFolder = { selected, bitmap ->
                            if (openedFolder == null && openingFolder == null) {
                                coverPreview = bitmap
                                openingFolder = selected
                            }
                        },
                    )
                    AnimatedVisibility(
                        visible = openingFolder != null,
                        modifier = Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp),
                        enter = fadeIn(tween(100, delayMillis = 150)),
                    ) {
                        CircularProgressIndicator(color = Color.White)
                    }
                }
            } else {
                AlbumScreen(
                    folder = album.folder,
                    loadKey = loadKey,
                    photoLocationAllowed = photoLocationAllowed,
                    session = album.session,
                    coverPreview = coverPreview,
                    ambientCache = ambientCache,
                    entered = transition.currentState == EnterExitState.Visible,
                    active = openedFolder?.id == album.folder.id,
                    sharedCard = sharedCard,
                    onBack = { openedFolder = null },
                )
            }
        }
    }
}
