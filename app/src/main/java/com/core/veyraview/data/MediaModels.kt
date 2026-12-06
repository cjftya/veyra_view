package com.core.veyraview.data

import android.net.Uri
import java.util.concurrent.TimeUnit

internal data class MediaFolder(
    val id: String,
    val name: String,
    val count: Int,
    val cover: FolderCover,
)

internal data class MediaRecency(
    val modifiedAt: Long,
    val addedAt: Long,
    val id: Long,
    val takenAtMillis: Long = 0L,
) {
    val albumDateMillis: Long
        get() = takenAtMillis.takeIf { it > 0L } ?: TimeUnit.SECONDS.toMillis(modifiedAt.coerceAtLeast(0L))
}

internal data class FolderCover(val uri: Uri, val isVideo: Boolean, val recency: MediaRecency)

internal data class AlbumMedia(
    val cover: FolderCover,
    val name: String,
    val aspectRatio: Float = 1f,
    val mimeType: String? = null,
)
