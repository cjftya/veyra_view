package com.core.veyraview.data

import android.content.Context
import android.os.Build
import android.provider.MediaStore.MediaColumns
import android.provider.MediaStore.Video
import androidx.exifinterface.media.ExifInterface
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class MediaDetails(
    val bytes: Long? = null,
    val dimensions: Pair<Int, Int>? = null,
    val durationMs: Long? = null,
    val relativePath: String? = null,
    val cameraModel: String? = null,
    val aperture: String? = null,
    val exposure: String? = null,
    val iso: String? = null,
)

internal suspend fun readMediaDetails(context: Context, cover: FolderCover): MediaDetails =
    withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val projection = buildList {
            addAll(listOf(MediaColumns.SIZE, MediaColumns.WIDTH, MediaColumns.HEIGHT))
            if (cover.isVideo) add(Video.VideoColumns.DURATION)
            if (Build.VERSION.SDK_INT >= 29) add(MediaColumns.RELATIVE_PATH)
        }.toTypedArray()
        val indexed = try {
            resolver.query(cover.uri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val width = cursor.getInt(1)
                val height = cursor.getInt(2)
                MediaDetails(
                    bytes = cursor.getLong(0).takeIf { it > 0L },
                    dimensions = (width to height).takeIf { width > 0 && height > 0 },
                    durationMs = if (cover.isVideo) cursor.getLong(3).takeIf { it > 0L } else null,
                    relativePath = if (Build.VERSION.SDK_INT >= 29) {
                        cursor.getString(projection.lastIndex)?.trimEnd('/')?.takeIf(String::isNotEmpty)
                    } else null,
                )
            }
        } catch (_: RuntimeException) {
            null
        } ?: MediaDetails()
        if (cover.isVideo) return@withContext indexed

        try {
            resolver.openInputStream(cover.uri)?.use { input ->
                val exif = ExifInterface(input)
                indexed.copy(
                    cameraModel = exif.getAttribute(ExifInterface.TAG_MODEL)?.trim()?.takeIf(String::isNotEmpty),
                    aperture = exif.getAttribute(ExifInterface.TAG_F_NUMBER),
                    exposure = exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME),
                    iso = exif.getAttribute(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY),
                )
            } ?: indexed
        } catch (_: IOException) {
            indexed
        } catch (_: RuntimeException) {
            indexed
        }
    }
