package com.core.veyraview.data

import android.Manifest.permission
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.util.Size
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.io.IOException
import java.text.Collator
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class MediaAccess(val photos: Boolean, val videos: Boolean, val selected: Boolean) {
    val canRead: Boolean get() = photos || videos || selected
    val full: Boolean get() = photos && videos
}

internal fun mediaPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
        permission.READ_MEDIA_IMAGES,
        permission.READ_MEDIA_VIDEO,
        permission.READ_MEDIA_VISUAL_USER_SELECTED,
    )
    Build.VERSION.SDK_INT >= 33 -> arrayOf(permission.READ_MEDIA_IMAGES, permission.READ_MEDIA_VIDEO)
    else -> arrayOf(permission.READ_EXTERNAL_STORAGE)
}

internal fun mediaAccess(context: Context): MediaAccess {
    fun granted(name: String) = ContextCompat.checkSelfPermission(context, name) == PERMISSION_GRANTED

    if (Build.VERSION.SDK_INT < 33) {
        val read = granted(permission.READ_EXTERNAL_STORAGE)
        return MediaAccess(photos = read, videos = read, selected = false)
    }

    return MediaAccess(
        photos = granted(permission.READ_MEDIA_IMAGES),
        videos = granted(permission.READ_MEDIA_VIDEO),
        selected = Build.VERSION.SDK_INT >= 34 && granted(permission.READ_MEDIA_VISUAL_USER_SELECTED),
    )
}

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

private const val MaxCoverEdge = 2048
private const val VideoThumbnailTimeUs = 0L
internal val albumRecencyNewestFirst = compareByDescending<MediaRecency> { it.albumDateMillis }
    .thenByDescending { it.addedAt }
    .thenByDescending { it.id }
private val albumCoverNewestFirst = compareBy(albumRecencyNewestFirst) { cover: FolderCover -> cover.recency }
    .thenBy { it.uri.toString() }

internal suspend fun readMediaFolders(context: Context, access: MediaAccess): List<MediaFolder> {
    val folders = mutableMapOf<String, MediaFolder>()
    readMediaWithCaptureDates(context, access) { id, name, media ->
        val folder = folders[id]
        val cover = folder?.cover?.takeIf { albumCoverNewestFirst.compare(it, media.cover) <= 0 } ?: media.cover
        folders[id] = MediaFolder(id, name, (folder?.count ?: 0) + 1, cover)
    }

    return folders.values.sortedWith(compareBy<MediaFolder, String>(Collator.getInstance()) { it.name }.thenBy { it.id })
}

internal suspend fun readAlbumMedia(context: Context, access: MediaAccess, folderId: String): List<AlbumMedia> {
    val items = mutableListOf<AlbumMedia>()
    readMediaWithCaptureDates(context, access, folderId) { _, _, media -> items.add(media) }
    return items.sortedWith(compareBy(albumCoverNewestFirst) { it.cover })
}

private data class MediaEntry(val folderId: String, val folderName: String, val media: AlbumMedia)

private suspend fun readMediaWithCaptureDates(
    context: Context,
    access: MediaAccess,
    folderId: String? = null,
    onEntry: (folderId: String, folderName: String, media: AlbumMedia) -> Unit,
) {
    val missingCaptureDates = mutableListOf<MediaEntry>()
    readMediaEntries(context, access, folderId) { id, name, media ->
        if (media.cover.recency.takenAtMillis > 0L) {
            onEntry(id, name, media)
        } else {
            missingCaptureDates.add(MediaEntry(id, name, media))
        }
    }
    val covers = resolveMissingCaptureDates(context, missingCaptureDates.map { it.media.cover })
    val coroutine = currentCoroutineContext()
    for (index in missingCaptureDates.indices) {
        coroutine.ensureActive()
        val entry = missingCaptureDates[index]
        val cover = covers[index]
        val media = if (cover === entry.media.cover) entry.media else entry.media.copy(cover = cover)
        onEntry(entry.folderId, entry.folderName, media)
    }
}

@Suppress("DEPRECATION")
private suspend fun readMediaEntries(
    context: Context,
    access: MediaAccess,
    folderId: String? = null,
    onEntry: (folderId: String, folderName: String, media: AlbumMedia) -> Unit,
) {
    val resolver = context.contentResolver
    val hasRelativePaths = Build.VERSION.SDK_INT >= 29
    val volumes = if (hasRelativePaths) MediaStore.getExternalVolumeNames(context) else setOf("external")
    val pathColumn = if (hasRelativePaths) MediaColumns.RELATIVE_PATH else MediaColumns.DATA
    val columns = arrayOf(
        MediaColumns._ID, pathColumn, MediaColumns.DATE_ADDED, MediaColumns.DATE_MODIFIED, MediaColumns.DISPLAY_NAME,
        MediaColumns.DATE_TAKEN,
    )
    val coroutine = currentCoroutineContext()
    val folderDirectory = folderId?.substringAfter('/')
    val selection = when {
        !hasRelativePaths || folderDirectory == null -> null
        folderDirectory.isEmpty() -> "($pathColumn IS NULL OR $pathColumn = '' OR $pathColumn = '/')"
        else -> "$pathColumn IN (?, ?)"
    }
    val selectionArgs = folderDirectory?.takeIf { hasRelativePaths && it.isNotEmpty() }
        ?.let { arrayOf(it, "$it/") }

    fun addCollection(volume: String, collection: Uri, isVideo: Boolean) {
        val hasOrientation = hasRelativePaths || !isVideo
        val projection = if (folderId == null) columns else {
            val dimensions = columns + arrayOf(MediaColumns.WIDTH, MediaColumns.HEIGHT, MediaColumns.MIME_TYPE)
            if (hasOrientation) dimensions + MediaStore.Images.ImageColumns.ORIENTATION else dimensions
        }
        resolver.query(collection, projection, selection, selectionArgs, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                coroutine.ensureActive()
                val path = cursor.getString(1).orEmpty()
                val directory = if (hasRelativePaths) path.trimEnd('/') else path.substringBeforeLast('/', "")
                val id = "$volume/$directory"
                if (folderId != null && folderId != id) continue
                val mediaId = cursor.getLong(0)
                val cover = FolderCover(
                    ContentUris.withAppendedId(collection, mediaId), isVideo,
                    MediaRecency(
                        modifiedAt = cursor.getLong(3),
                        addedAt = cursor.getLong(2),
                        id = mediaId,
                        takenAtMillis = if (cursor.isNull(5)) 0L else cursor.getLong(5),
                    ),
                )
                val ratio = if (folderId == null) 1f else {
                    val width = cursor.getInt(6)
                    val height = cursor.getInt(7)
                    val rotation = if (hasOrientation) cursor.getInt(9) else 0
                    when {
                        width <= 0 || height <= 0 -> 1f
                        rotation == 90 || rotation == 270 -> height.toFloat() / width
                        else -> width.toFloat() / height
                    }
                }
                val mimeType = if (folderId == null) null else cursor.getString(8)
                onEntry(id, directory.substringAfterLast('/'), AlbumMedia(cover, cursor.getString(4).orEmpty(), ratio, mimeType))
            }
        } ?: error("MediaStore collection is unavailable: $collection")
    }

    var firstQueryFailure: RuntimeException? = null
    var readAnyCollection = false
    fun tryAddCollection(volume: String, collection: Uri, isVideo: Boolean) {
        coroutine.ensureActive()
        try {
            addCollection(volume, collection, isVideo)
            readAnyCollection = true
        } catch (error: CancellationException) {
            throw error
        } catch (error: RuntimeException) {
            if (firstQueryFailure == null) firstQueryFailure = error
        }
    }

    val albumVolume = folderId?.substringBefore('/')
    for (volume in volumes) {
        if (albumVolume != null && volume != albumVolume) continue
        if (access.photos || access.selected) {
            tryAddCollection(volume, MediaStore.Images.Media.getContentUri(volume), isVideo = false)
        }
        if (access.videos || access.selected) {
            tryAddCollection(volume, MediaStore.Video.Media.getContentUri(volume), isVideo = true)
        }
    }
    coroutine.ensureActive()
    if (!readAnyCollection) firstQueryFailure?.let { throw it }
}

@Suppress("DEPRECATION")
internal fun loadFolderCover(
    context: Context,
    cover: FolderCover,
    target: Size,
    onVideoDuration: ((Long) -> Unit)? = null,
    onImageDecoded: ((mimeType: String, animated: Boolean) -> Unit)? = null,
): Bitmap? {
    val resolver = context.contentResolver
    val bitmap = try {
        when {
            cover.isVideo -> decodeVideoCover(context, cover.uri, target, onVideoDuration)
            Build.VERSION.SDK_INT >= 28 -> decodePhotoCover(resolver, cover.uri, target, onImageDecoded)
            else -> null
        }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }
    if (bitmap != null || cover.isVideo) return bitmap

    if (Build.VERSION.SDK_INT >= 29) {
        val edge = maxOf(target.width, target.height).coerceIn(1, MaxCoverEdge)
        return resolver.loadThumbnail(cover.uri, Size(edge, edge), null)
    }

    val id = ContentUris.parseId(cover.uri)
    return MediaStore.Images.Thumbnails.getThumbnail(resolver, id, MediaStore.Images.Thumbnails.MINI_KIND, null)
}

@RequiresApi(28)
private fun decodePhotoCover(
    resolver: ContentResolver,
    uri: Uri,
    target: Size,
    onImageDecoded: ((mimeType: String, animated: Boolean) -> Unit)?,
): Bitmap {
    var mimeType: String? = null
    var animated = false
    val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        if (onImageDecoded != null) {
            mimeType = info.mimeType
            animated = info.isAnimated
        }
        val size = coverDecodeSize(info.size.width, info.size.height, target)
        decoder.setTargetSize(size.width, size.height)
    }
    mimeType?.let { onImageDecoded?.invoke(it, animated) }
    return bitmap
}

private fun decodeVideoCover(
    context: Context,
    uri: Uri,
    target: Size,
    onDuration: ((Long) -> Unit)?,
): Bitmap? {
    val retriever = MediaMetadataRetriever()
    try {
        retriever.setDataSource(context, uri)
        if (onDuration != null) {
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                ?.takeIf { it > 0L }?.let(onDuration)
        }
        val frameOption = MediaMetadataRetriever.OPTION_CLOSEST
        if (Build.VERSION.SDK_INT >= 27) {
            val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            val rotation = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
            val edge = if (width != null && height != null && width > 0 && height > 0) {
                val size = if (rotation == "90" || rotation == "270") {
                    coverDecodeSize(height, width, target)
                } else {
                    coverDecodeSize(width, height, target)
                }
                maxOf(size.width, size.height)
            } else {
                maxOf(target.width, target.height).coerceIn(1, MaxCoverEdge)
            }
            return retriever.getScaledFrameAtTime(VideoThumbnailTimeUs, frameOption, edge, edge)
        }

        val frame = retriever.getFrameAtTime(VideoThumbnailTimeUs, frameOption) ?: return null
        val size = coverDecodeSize(frame.width, frame.height, target)
        if (size.width == frame.width && size.height == frame.height) return frame

        return try {
            Bitmap.createScaledBitmap(frame, size.width, size.height, true)
        } finally {
            frame.recycle()
        }
    } finally {
        retriever.release()
    }
}

private fun coverDecodeSize(width: Int, height: Int, target: Size): Size {
    val fillScale = maxOf(target.width.toDouble() / width, target.height.toDouble() / height)
    val scale = minOf(fillScale, 1.0, MaxCoverEdge.toDouble() / maxOf(width, height))
    return Size(
        ceil(width * scale).toInt().coerceIn(1, MaxCoverEdge),
        ceil(height * scale).toInt().coerceIn(1, MaxCoverEdge),
    )
}
