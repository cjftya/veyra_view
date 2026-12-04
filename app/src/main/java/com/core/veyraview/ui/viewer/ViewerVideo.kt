package com.core.veyraview.ui.viewer

import android.net.Uri
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import com.core.veyraview.R

internal class ViewerVideoState {
    var player by mutableStateOf<ExoPlayer?>(null)
    var aspectRatio by mutableStateOf<Float?>(null)
    var rendered by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var failed by mutableStateOf(false)
}

@Composable
internal fun rememberViewerVideo(uri: Uri): ViewerVideoState {
    val context = LocalContext.current
    val lifecycle = LocalView.current.findViewTreeLifecycleOwner()?.lifecycle
    val state = remember(uri, lifecycle) { ViewerVideoState() }

    DisposableEffect(uri, lifecycle) {
        val player = ExoPlayer.Builder(context).build()
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() { state.rendered = true }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    state.aspectRatio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }

            override fun onEvents(player: Player, events: Player.Events) {
                state.playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
            }

            override fun onPlayerError(error: PlaybackException) { state.failed = true }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycle?.addObserver(observer)
        player.addListener(listener)
        player.setMediaItem(MediaItem.fromUri(uri), 0L)
        player.prepare()
        state.player = player
        onDispose {
            lifecycle?.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }
    return state
}

@Composable
internal fun ViewerVideoSurface(video: ViewerVideoState) {
    val player = video.player ?: return
    AndroidView(
        factory = { TextureView(it).also(player::setVideoTextureView) },
        modifier = Modifier.fillMaxSize().alpha(if (video.rendered) 1f else 0f),
    )
}

@Composable
internal fun ViewerVideoControls(video: ViewerVideoState, controlsVisible: Boolean) {
    val player = video.player ?: return
    if (video.failed || (video.playing && !controlsVisible)) return

    val label = stringResource(if (video.playing) R.string.viewer_pause else R.string.viewer_play)
    IconButton(
        onClick = {
            if (video.playing) player.pause() else {
                if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                player.play()
            }
        },
        modifier = Modifier.size(52.dp).background(Color.Black.copy(alpha = 0.65f), CircleShape)
            .semantics { contentDescription = label },
    ) {
        if (video.playing) {
            Canvas(Modifier.size(24.dp)) {
                val bar = size.width * 0.18f
                val height = size.height * 0.65f
                drawRect(Color.White, Offset(size.width * 0.26f, (size.height - height) / 2), Size(bar, height))
                drawRect(Color.White, Offset(size.width * 0.56f, (size.height - height) / 2), Size(bar, height))
            }
        } else {
            Image(painterResource(R.drawable.ic_media_video), contentDescription = null, modifier = Modifier.size(26.dp))
        }
    }
}
