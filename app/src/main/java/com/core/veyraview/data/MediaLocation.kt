package com.core.veyraview.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import androidx.core.content.ContextCompat
import androidx.exifinterface.media.ExifInterface
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class MediaLocation(val latitude: Double, val longitude: Double) {
    val coordinates: String get() = "$latitude,$longitude"
}

internal fun canReadPhotoLocation(context: Context): Boolean =
    Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_MEDIA_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

private val locationReaders = Dispatchers.IO.limitedParallelism(2)
private val locations = LruCache<FolderCover, CachedLocation>(1024)
private data class CachedLocation(val location: MediaLocation?)

internal fun cachedMediaLocation(cover: FolderCover): MediaLocation? = locations.get(cover)?.location

internal suspend fun readMediaLocation(context: Context, cover: FolderCover): MediaLocation? =
    withContext(locationReaders) {
        if (!cover.isVideo && !canReadPhotoLocation(context)) return@withContext null
        locations.get(cover)?.let { return@withContext it.location }

        val result = try {
            if (cover.isVideo) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, cover.uri)
                    parseVideoLocation(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION))
                } finally {
                    retriever.release()
                }
            } else {
                val uri = if (Build.VERSION.SDK_INT >= 29) MediaStore.setRequireOriginal(cover.uri) else cover.uri
                context.contentResolver.openInputStream(uri)?.use { input ->
                    ExifInterface(input).latLong?.let { validLocation(it[0], it[1]) }
                }
            }
        } catch (_: IOException) {
            return@withContext null
        } catch (_: SecurityException) {
            return@withContext null
        } catch (_: RuntimeException) {
            return@withContext null
        }
        locations.put(cover, CachedLocation(result))
        result
    }

private val videoCoordinates = Regex("""([+-]\d{1,2}(?:\.\d+)?)([+-]\d{1,3}(?:\.\d+)?)(?:[+-]\d+(?:\.\d+)?)?/?""")

internal fun parseVideoLocation(value: String?): MediaLocation? {
    val match = value?.trim()?.let(videoCoordinates::matchEntire) ?: return null
    val latitude = match.groupValues[1].toDoubleOrNull() ?: return null
    val longitude = match.groupValues[2].toDoubleOrNull() ?: return null
    return validLocation(latitude, longitude)
}

private fun validLocation(latitude: Double, longitude: Double): MediaLocation? =
    if (latitude in -90.0..90.0 && longitude in -180.0..180.0) MediaLocation(latitude, longitude) else null
