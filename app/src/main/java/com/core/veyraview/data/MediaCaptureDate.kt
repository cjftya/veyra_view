package com.core.veyraview.data

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import androidx.exifinterface.media.ExifInterface
import java.io.IOException
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.SimpleTimeZone
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive

private const val CaptureDateReaders = 3
private val captureDateIo = Dispatchers.IO.limitedParallelism(CaptureDateReaders)
private val captureDates by lazy { LruCache<CaptureDateKey, Long>(4096) }

private data class CaptureDateKey(val uri: Uri, val modifiedAt: Long, val addedAt: Long)

internal suspend fun fillMissingCaptureDates(context: Context, items: MutableList<AlbumMedia>) {
    val missing = items.indices.filter { items[it].cover.recency.takenAtMillis <= 0L }
    if (missing.isEmpty()) return

    val corrections = coroutineScope {
        missing.chunked((missing.size + CaptureDateReaders - 1) / CaptureDateReaders).map { indices ->
            async(captureDateIo) {
                indices.mapNotNull { index ->
                    ensureActive()
                    val media = items[index]
                    val captureDate = readCaptureDate(context, media.cover)
                    if (captureDate > 0L) index to captureDate else null
                }
            }
        }.awaitAll()
    }
    for (results in corrections) {
        for ((index, captureDate) in results) {
            val media = items[index]
            items[index] = media.copy(cover = media.cover.copy(recency = media.cover.recency.copy(takenAtMillis = captureDate)))
        }
    }
}

private fun readCaptureDate(context: Context, cover: FolderCover): Long {
    val key = CaptureDateKey(cover.uri, cover.recency.modifiedAt, cover.recency.addedAt)
    captureDates.get(key)?.let { return it }
    val captureDate = try {
        if (cover.isVideo) {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, cover.uri)
                parseVideoCaptureDate(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE))
            } finally {
                retriever.release()
            }
        } else {
            context.contentResolver.openInputStream(cover.uri)?.use { input ->
                val exif = ExifInterface(input)
                parseExifCaptureDate(
                    exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL),
                    exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL),
                    exif.getAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL),
                ) ?: parseExifCaptureDate(
                    exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED),
                    exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_DIGITIZED),
                    exif.getAttribute(ExifInterface.TAG_SUBSEC_TIME_DIGITIZED),
                )
            }
        }
    } catch (error: CancellationException) {
        throw error
    } catch (_: IOException) {
        return 0L
    } catch (_: RuntimeException) {
        return 0L
    }
    return (captureDate ?: 0L).also { captureDates.put(key, it) }
}

private val albumTimeZone = TimeZone.getTimeZone("Asia/Seoul")
private val utc = TimeZone.getTimeZone("UTC")
private val utcOffsetPattern = Regex("""([+-])([0-9]{2}):?([0-9]{2})""")
private val exifDatePattern = Regex("""([0-9]{4}):([0-9]{2}):([0-9]{2})[ T]([0-9]{2}):([0-9]{2}):([0-9]{2})""")
private val compactVideoDatePattern = Regex(
    """([0-9]{4})([0-9]{2})([0-9]{2})T([0-9]{2})([0-9]{2})([0-9]{2})(?:[.,]([0-9]+))?\s*(Z|[+-][0-9]{2}:?[0-9]{2})?""",
)
private val separatedVideoDatePattern = Regex(
    """([0-9]{4})-([0-9]{2})-([0-9]{2})[T ]([0-9]{2}):([0-9]{2}):([0-9]{2})(?:[.,]([0-9]+))?\s*(Z|[+-][0-9]{2}:?[0-9]{2})?""",
)

internal fun parseExifCaptureDate(value: String?, offset: String?, subSeconds: String? = null): Long? {
    val date = value?.trim()?.let(exifDatePattern::matchEntire) ?: return null
    return date.captureMillis(offset.orEmpty(), subSeconds.orEmpty())
}

internal fun parseVideoCaptureDate(value: String?): Long? {
    val text = value?.trim() ?: return null
    val date = compactVideoDatePattern.matchEntire(text) ?: separatedVideoDatePattern.matchEntire(text) ?: return null
    return date.captureMillis(date.groupValues[8], date.groupValues[7])
}

private fun MatchResult.captureMillis(offset: String, subSeconds: String): Long? {
    val zone = when (val value = offset.trim()) {
        "" -> albumTimeZone
        "Z" -> utc
        else -> {
            val parts = utcOffsetPattern.matchEntire(value)?.groupValues ?: return null
            val hours = parts[2].toInt()
            val minutes = parts[3].toInt()
            if (hours > 23 || minutes > 59) return null
            val magnitudeMs = (hours * 60 + minutes) * 60_000
            SimpleTimeZone(if (parts[1] == "-") -magnitudeMs else magnitudeMs, value)
        }
    }
    val date = groupValues
    val milliseconds = subSeconds.trim().take(3).padEnd(3, '0').toIntOrNull() ?: 0
    val calendar = GregorianCalendar(zone, Locale.ROOT).apply {
        isLenient = false
        clear()
        set(date[1].toInt(), date[2].toInt() - 1, date[3].toInt(), date[4].toInt(), date[5].toInt(), date[6].toInt())
        set(Calendar.MILLISECOND, milliseconds)
    }
    return try {
        calendar.timeInMillis.takeIf { it > 0L }
    } catch (_: IllegalArgumentException) {
        null
    }
}
