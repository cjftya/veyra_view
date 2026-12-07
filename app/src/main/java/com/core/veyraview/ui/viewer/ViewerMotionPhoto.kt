package com.core.veyraview.ui.viewer

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import com.core.veyraview.R
import com.core.veyraview.data.MotionPhotoVideo
import com.core.veyraview.ui.MotionIconButton

@UnstableApi
internal class MotionPhotoDataSource(
    private val source: DataSource,
    private val video: MotionPhotoVideo,
) : DataSource by source {
    constructor(context: Context, video: MotionPhotoVideo) : this(
        DefaultDataSource.Factory(context).createDataSource(), video,
    )

    private var atEnd = false

    override fun open(dataSpec: DataSpec): Long {
        val remaining = video.length - dataSpec.position
        if (remaining < 0L) {
            throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        }
        atEnd = remaining == 0L
        if (atEnd) return 0L

        // The extractor sees positions relative to the MP4, while the underlying source sees the photo file.
        val length = if (dataSpec.length == C.LENGTH_UNSET.toLong()) remaining else minOf(dataSpec.length, remaining)
        return source.open(dataSpec.subrange(video.offset, length))
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        when {
            length == 0 -> 0
            atEnd -> C.RESULT_END_OF_INPUT
            else -> source.read(buffer, offset, length)
        }

    override fun close() {
        atEnd = false
        source.close()
    }
}

@Composable
internal fun MotionPhotoButton(playing: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(if (playing) R.string.viewer_motion_stop else R.string.viewer_motion_play)
    MotionIconButton(
        onClick = onClick,
        modifier = modifier.size(48.dp).viewerControlBackground().semantics { contentDescription = label },
    ) {
        if (playing) {
            Canvas(Modifier.size(12.dp)) { drawRect(Color.White) }
        } else {
            Image(painterResource(R.drawable.ic_media_motion_photo), contentDescription = null, Modifier.size(24.dp))
        }
    }
}
