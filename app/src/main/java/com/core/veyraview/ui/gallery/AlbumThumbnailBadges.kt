package com.core.veyraview.ui.gallery

import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.core.veyraview.R
import com.core.veyraview.data.AlbumMedia
import com.core.veyraview.data.AlbumMediaBadge
import com.core.veyraview.data.AlbumThumbnail
import com.core.veyraview.data.FolderCover
import com.core.veyraview.data.cachedMediaLocation
import com.core.veyraview.data.canContainMotionPhoto
import com.core.veyraview.data.readExtraAlbumBadge
import com.core.veyraview.data.readMediaLocation
import com.core.veyraview.ui.formatVideoTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val badgeDispatcher = Dispatchers.IO.limitedParallelism(1)
private val extraBadges = LruCache<FolderCover, ExtraBadge>(256)
private data class ExtraBadge(val value: AlbumMediaBadge?)

@Composable
private fun rememberExtraBadge(media: AlbumMedia, thumbnail: AlbumThumbnail?, enabled: Boolean): AlbumMediaBadge? {
    val eligible = thumbnail?.bitmap != null && if (media.cover.isVideo) {
        true
    } else {
        thumbnail.badge == null && canContainMotionPhoto(media.mimeType)
    }
    if (!eligible) return null

    val context = LocalContext.current
    return key(media.cover, media.mimeType) {
        produceState(extraBadges.get(media.cover)?.value, enabled) {
            if (!enabled) return@produceState
            val cached = extraBadges.get(media.cover)
            if (cached != null) {
                value = cached.value
            } else {
                // Cards passed during a quick fling can leave composition before opening the file again.
                delay(150)
                value = withContext(badgeDispatcher) {
                    (extraBadges.get(media.cover) ?: ExtraBadge(readExtraAlbumBadge(context, media)).also {
                        extraBadges.put(media.cover, it)
                    }).value
                }
            }
        }.value
    }
}

@Composable
internal fun AlbumThumbnailBadges(
    media: AlbumMedia,
    thumbnail: AlbumThumbnail?,
    modifier: Modifier = Modifier,
    loadMetadata: Boolean = true,
    photoLocationAllowed: Boolean,
) {
    val extra = rememberExtraBadge(media, thumbnail, loadMetadata)
    val primary = if (media.cover.isVideo) AlbumMediaBadge.VIDEO else
        thumbnail?.badge ?: extra?.takeIf { it == AlbumMediaBadge.MOTION_PHOTO }
    val hdr = thumbnail?.hdr == true || extra == AlbumMediaBadge.HDR
    val context = LocalContext.current
    val showLocation = if (thumbnail?.bitmap != null && (media.cover.isVideo || photoLocationAllowed)) {
        key(media.cover) {
            produceState(cachedMediaLocation(media.cover) != null, loadMetadata) {
                if (loadMetadata && !value) {
                    delay(150)
                    value = readMediaLocation(context, media.cover) != null
                }
            }.value
        }
    } else false
    if (primary == null && !hdr && !showLocation) return

    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (primary != null || hdr) {
            Row(
                modifier = if (showLocation) Modifier.weight(1f, fill = false) else Modifier,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val duration = thumbnail?.videoDurationMs
                if (primary == AlbumMediaBadge.VIDEO && duration != null) {
                    VideoDurationBadge(duration)
                } else if (primary != null) {
                    AlbumBadgeIcon(primary)
                }
                if (hdr) AlbumBadgeIcon(AlbumMediaBadge.HDR)
            }
        }
        if (showLocation) AlbumBadgeImage(R.drawable.ic_media_location, R.string.viewer_info_location)
    }
}

private val AlbumBadgeBackground = Color.Black.copy(alpha = 0.64f)
private val AlbumBadgeShape = RoundedCornerShape(7.dp)

@Composable
private fun VideoDurationBadge(durationMs: Long) {
    Row(
        Modifier.heightIn(min = 30.dp)
            .background(AlbumBadgeBackground, AlbumBadgeShape)
            .padding(start = 3.dp, end = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Image(
            painterResource(R.drawable.ic_media_video),
            contentDescription = stringResource(R.string.album_video),
            modifier = Modifier.size(24.dp),
        )
        Text(
            formatVideoTime(durationMs),
            color = Color.White,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AlbumBadgeIcon(badge: AlbumMediaBadge) {
    val (icon, label) = when (badge) {
        AlbumMediaBadge.VIDEO -> R.drawable.ic_media_video to R.string.album_video
        AlbumMediaBadge.GIF -> R.drawable.ic_media_gif to R.string.album_badge_gif
        AlbumMediaBadge.ANIMATED_IMAGE -> R.drawable.ic_media_animated_image to R.string.album_badge_animated_image
        AlbumMediaBadge.MOTION_PHOTO -> R.drawable.ic_media_motion_photo to R.string.album_badge_motion_photo
        AlbumMediaBadge.RAW -> R.drawable.ic_media_raw to R.string.album_badge_raw
        AlbumMediaBadge.HDR -> R.drawable.ic_media_hdr to R.string.album_badge_hdr
    }
    AlbumBadgeImage(icon, label)
}

@Composable
private fun AlbumBadgeImage(icon: Int, label: Int) {
    Image(
        painter = painterResource(icon),
        contentDescription = stringResource(label),
        modifier = Modifier.size(30.dp)
            .background(AlbumBadgeBackground, AlbumBadgeShape)
            .padding(3.dp),
    )
}
