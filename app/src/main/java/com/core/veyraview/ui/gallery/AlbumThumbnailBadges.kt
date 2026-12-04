package com.core.veyraview.ui.gallery

import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.core.veyraview.R
import com.core.veyraview.data.AlbumMedia
import com.core.veyraview.data.AlbumMediaBadge
import com.core.veyraview.data.AlbumThumbnail
import com.core.veyraview.data.FolderCover
import com.core.veyraview.data.canContainMotionPhoto
import com.core.veyraview.data.loadAlbumThumbnail
import com.core.veyraview.data.readExtraAlbumBadge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val badgeDispatcher = Dispatchers.IO.limitedParallelism(1)
private val extraBadges = LruCache<FolderCover, ExtraBadge>(256)
private data class ExtraBadge(val value: AlbumMediaBadge?)

@Composable
internal fun rememberAlbumThumbnail(cover: FolderCover, size: Size): AlbumThumbnail? {
    val context = LocalContext.current
    return key(cover, size) {
        produceState<AlbumThumbnail?>(null) {
            if (size.width > 0 && size.height > 0) {
                value = withContext(FolderCoverDispatcher) { loadAlbumThumbnail(context, cover, size) }
            }
        }.value
    }
}

@Composable
private fun rememberExtraBadge(media: AlbumMedia, thumbnail: AlbumThumbnail?): AlbumMediaBadge? {
    val eligible = thumbnail?.bitmap != null && if (media.cover.isVideo) {
        true
    } else {
        thumbnail.badge == null && canContainMotionPhoto(media.mimeType)
    }
    if (!eligible) return null

    val context = LocalContext.current
    return key(media.cover, media.mimeType) {
        produceState(extraBadges.get(media.cover)?.value) {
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
internal fun AlbumThumbnailBadges(media: AlbumMedia, thumbnail: AlbumThumbnail?, modifier: Modifier = Modifier) {
    val extra = rememberExtraBadge(media, thumbnail)
    val primary = if (media.cover.isVideo) AlbumMediaBadge.VIDEO else
        thumbnail?.badge ?: extra?.takeIf { it == AlbumMediaBadge.MOTION_PHOTO }
    val hdr = thumbnail?.hdr == true || extra == AlbumMediaBadge.HDR
    if (primary == null && !hdr) return

    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (primary != null) AlbumBadgeIcon(primary)
        if (hdr) AlbumBadgeIcon(AlbumMediaBadge.HDR)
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
    Image(
        painter = painterResource(icon),
        contentDescription = stringResource(label),
        modifier = Modifier.size(30.dp)
            .background(Color.Black.copy(alpha = 0.64f), RoundedCornerShape(7.dp))
            .padding(3.dp),
    )
}
