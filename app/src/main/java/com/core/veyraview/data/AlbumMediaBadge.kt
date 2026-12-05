package com.core.veyraview.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ColorSpace
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import android.util.Size
import android.util.Xml
import androidx.annotation.RequiresApi
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

internal enum class AlbumMediaBadge { VIDEO, GIF, ANIMATED_IMAGE, MOTION_PHOTO, RAW, HDR }

internal data class AlbumThumbnail(
    val bitmap: Bitmap?,
    val badge: AlbumMediaBadge?,
    val hdr: Boolean,
    val videoDurationMs: Long? = null,
)

internal data class MotionPhotoVideo(val offset: Long, val length: Long)

private const val CameraNamespace = "http://ns.google.com/photos/1.0/camera/"
private const val ContainerNamespace = "http://ns.google.com/photos/1.0/container/"
private const val ItemNamespace = "http://ns.google.com/photos/1.0/container/item/"

internal fun imageFormatBadge(mimeType: String, animated: Boolean): AlbumMediaBadge? = when {
    mimeType == "image/x-adobe-dng" || mimeType == "image/x-dng" -> AlbumMediaBadge.RAW
    animated && mimeType == "image/gif" -> AlbumMediaBadge.GIF
    animated -> AlbumMediaBadge.ANIMATED_IMAGE
    else -> null
}

internal fun loadAlbumThumbnail(context: Context, cover: FolderCover, size: Size): AlbumThumbnail {
    var badge = if (cover.isVideo) AlbumMediaBadge.VIDEO else null
    var videoDurationMs: Long? = null
    val bitmap = readMediaMetadata {
        loadFolderCover(context, cover, size, onVideoDuration = { videoDurationMs = it }) { mimeType, animated ->
            badge = imageFormatBadge(mimeType, animated)
        }
    }
    val hdr = !cover.isVideo && bitmap != null && Build.VERSION.SDK_INT >= 34 && bitmap.hasHdrEncoding()
    return AlbumThumbnail(bitmap, badge, hdr, videoDurationMs)
}

@RequiresApi(34)
internal fun Bitmap.hasHdrEncoding(): Boolean = hasGainmap() ||
    colorSpace == ColorSpace.get(ColorSpace.Named.BT2020_HLG) ||
    colorSpace == ColorSpace.get(ColorSpace.Named.BT2020_PQ)

internal fun canContainMotionPhoto(mimeType: String?): Boolean =
    mimeType == "image/jpeg" || mimeType == "image/heic" || mimeType == "image/heif" || mimeType == "image/avif"

internal fun readExtraAlbumBadge(context: Context, media: AlbumMedia): AlbumMediaBadge? = readMediaMetadata {
    val uri = media.cover.uri
    if (media.cover.isVideo) {
        MediaExtractor().run {
            try {
                setDataSource(context, uri, null)
                if (findVideoTrack(isHdrVideoTrack)) AlbumMediaBadge.HDR else null
            } finally {
                release()
            }
        }
    } else if (readMotionPhotoVideo(context, media) != null) {
        AlbumMediaBadge.MOTION_PHOTO
    } else {
        null
    }
}

private val isHdrVideoTrack: (MediaFormat) -> Boolean = { format ->
    format.containsKey(MediaFormat.KEY_COLOR_TRANSFER) &&
        when (format.getInteger(MediaFormat.KEY_COLOR_TRANSFER)) {
            MediaFormat.COLOR_TRANSFER_HLG, MediaFormat.COLOR_TRANSFER_ST2084 -> true
            else -> false
        }
}

private inline fun MediaExtractor.findVideoTrack(predicate: (MediaFormat) -> Boolean): Boolean {
    for (index in 0 until trackCount) {
        val format = getTrackFormat(index)
        if (format.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true && predicate(format)) return true
    }
    return false
}

internal fun readMotionPhotoVideo(context: Context, media: AlbumMedia): MotionPhotoVideo? {
    if (media.cover.isVideo || !canContainMotionPhoto(media.mimeType)) return null
    return readMediaMetadata {
        val uri = media.cover.uri
        val resolver = context.contentResolver
        val packet = resolver.openInputStream(uri)?.use {
            ExifInterface(it).getAttributeBytes(ExifInterface.TAG_XMP)
        } ?: return@readMediaMetadata null
        if (packet.size > 256 * 1024) return@readMediaMetadata null

        val videoLength = readMotionVideoLength(packet) ?: return@readMediaMetadata null
        resolver.openAssetFileDescriptor(uri, "r")?.use { asset ->
            val length = asset.length
            if (videoLength >= length) return@use null

            val offset = length - videoLength
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(asset.fileDescriptor, asset.startOffset + offset, videoLength)
                MotionPhotoVideo(offset, videoLength).takeIf { extractor.findVideoTrack { true } }
            } finally {
                extractor.release()
            }
        }
    }
}

private fun readMotionVideoLength(packet: ByteArray): Long? {
    val parser = Xml.newPullParser().apply {
        setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
        setInput(ByteArrayInputStream(packet), null)
    }
    var motionFlag: String? = null
    var microVideoFlag: String? = null
    var microVideoLength: String? = null
    var inDirectory = false
    var lastVideoLength: Long? = null
    while (parser.eventType != XmlPullParser.END_DOCUMENT) {
        when (parser.eventType) {
            XmlPullParser.START_TAG -> {
                motionFlag = parser.getAttributeValue(CameraNamespace, "MotionPhoto") ?: motionFlag
                microVideoFlag = parser.getAttributeValue(CameraNamespace, "MicroVideo") ?: microVideoFlag
                microVideoLength = parser.getAttributeValue(CameraNamespace, "MicroVideoOffset") ?: microVideoLength
                if (parser.namespace == CameraNamespace) {
                    when (parser.name) {
                        "MotionPhoto" -> motionFlag = parser.nextText()
                        "MicroVideo" -> microVideoFlag = parser.nextText()
                        "MicroVideoOffset" -> microVideoLength = parser.nextText()
                    }
                } else if (parser.namespace == ContainerNamespace && parser.name == "Directory") {
                    inDirectory = true
                } else if (inDirectory) {
                    val semantic = parser.getAttributeValue(ItemNamespace, "Semantic")
                    val mime = parser.getAttributeValue(ItemNamespace, "Mime")
                    if (semantic != null || mime != null) {
                        lastVideoLength = if (semantic == "MotionPhoto" && mime == "video/mp4") {
                            parser.getAttributeValue(ItemNamespace, "Length")?.toLongOrNull()
                        } else {
                            null
                        }
                    }
                }
            }
            XmlPullParser.END_TAG -> {
                if (parser.namespace == ContainerNamespace && parser.name == "Directory") inDirectory = false
            }
        }
        parser.next()
    }

    val length = when {
        motionFlag?.trim() == "1" -> lastVideoLength
        motionFlag == null && microVideoFlag?.trim() == "1" -> microVideoLength?.trim()?.toLongOrNull()
        else -> null
    }
    return length?.takeIf { it > 0L }
}

private inline fun <T> readMediaMetadata(block: () -> T): T? = try {
    block()
} catch (error: CancellationException) {
    throw error
} catch (_: IOException) {
    null
} catch (_: XmlPullParserException) {
    null
} catch (_: RuntimeException) {
    null
}
