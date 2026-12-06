package com.core.veyraview.ui

import android.graphics.Bitmap
import android.util.Size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import com.core.veyraview.data.AlbumThumbnail
import com.core.veyraview.data.FolderCover
import com.core.veyraview.data.loadAlbumThumbnail
import com.core.veyraview.data.loadFolderCover
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val thumbnailDispatcher = Dispatchers.IO.limitedParallelism(2)

@Composable
internal fun rememberMediaThumbnail(cover: FolderCover, size: Size): Bitmap? {
    val context = LocalContext.current
    return key(cover, size) {
        produceState<Bitmap?>(null) {
            if (size.width > 0 && size.height > 0) {
                value = withContext(thumbnailDispatcher) {
                    runCatching { loadFolderCover(context, cover, size) }.getOrNull()
                }
            }
        }.value
    }
}

@Composable
internal fun rememberAlbumThumbnail(cover: FolderCover, size: Size, decodeDelayMillis: Long): AlbumThumbnail? {
    val context = LocalContext.current
    return key(cover, size) {
        produceState<AlbumThumbnail?>(null, decodeDelayMillis) {
            if (value == null && size.width > 0 && size.height > 0) {
                delay(decodeDelayMillis)
                value = withContext(thumbnailDispatcher) { loadAlbumThumbnail(context, cover, size) }
            }
        }.value
    }
}
