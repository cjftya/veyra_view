package com.core.veyraview.ui.viewer

import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.core.veyraview.R
import com.core.veyraview.data.MotionPhotoVideo
import com.core.veyraview.ui.MotionIconButton
import com.core.veyraview.ui.formatVideoTime
import kotlin.math.roundToLong
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class VideoAnalysisPosition(
    val positionMs: Long = 0,
    val generation: Long = 0,
    val timestampBeforeSeek: Long? = null,
)

@androidx.annotation.OptIn(UnstableApi::class)
internal class ViewerVideoState(
    private val scope: CoroutineScope,
    private val lifecycle: Lifecycle?,
) {
    var player by mutableStateOf<ExoPlayer?>(null)
    var aspectRatio by mutableStateOf<Float?>(null)
    var sourceFrameSize by mutableStateOf<android.util.Size?>(null)
    var rendered by mutableStateOf(false)
    var playing by mutableStateOf(false)
    var failed by mutableStateOf(false)
    var finished by mutableStateOf(false)
    var sourceFrameRate = 0f
    var hdr by mutableStateOf(false)
    var sdr by mutableStateOf<Boolean?>(null)
    var ready by mutableStateOf(false)
    var advancing by mutableStateOf(false)
    var analysisPosition by mutableStateOf(VideoAnalysisPosition())
    var texture by mutableStateOf<TextureView?>(null)
    var durationMs by mutableLongStateOf(0L)
    var positionMs by mutableLongStateOf(0L)
    var seekable by mutableStateOf(false)
    var scrubbing by mutableStateOf(false)
    var invalidNoiseTimestamp by mutableStateOf<Long?>(null)
        private set
    var smartLensWork: Job? = null
    private var pendingResume: Job? = null

    fun invalidateSmartLensFrame() {
        smartLensWork?.cancel()
    }

    fun invalidateNoiseForSeek() {
        invalidNoiseTimestamp = texture?.surfaceTexture?.timestamp
        invalidateSmartLensFrame()
    }

    fun togglePlayback() {
        val player = player ?: return
        if (player.playWhenReady && player.playbackState != Player.STATE_ENDED) {
            player.pause()
        } else {
            if (pendingResume?.isActive == true) return
            val work = smartLensWork
            invalidateSmartLensFrame()
            fun resume() {
                if (lifecycle?.currentState?.isAtLeast(Lifecycle.State.STARTED) == false) return
                if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
                player.play()
            }
            if (work == null || work.isCompleted) resume()
            else pendingResume = scope.launch(Dispatchers.Main.immediate) {
                // The native worker can take a moment to acknowledge cancellation.
                work.join()
                resume()
            }
        }
    }

    private var lastDropCount = 0

    fun sampleBitmap(size: Int): Bitmap? {
        val view = texture?.takeIf { it.isAvailable } ?: return null
        return try {
            measureEnhancement("readback_$size") { view.getBitmap(size, size) }
        } catch (error: IllegalStateException) {
            viewerEnhancementFailure(error)
            null
        }
    }

    fun copySample(destination: Bitmap): Boolean {
        val view = texture?.takeIf { it.isAvailable } ?: return false
        return try {
            measureEnhancement("spatial_readback_${destination.width}") { view.getBitmap(destination) }
            true
        } catch (error: IllegalStateException) {
            viewerEnhancementFailure(error)
            false
        }
    }

    fun frameCounts(): Pair<Int, Int>? {
        val counters = player?.videoDecoderCounters ?: return null
        counters.ensureUpdated()
        return counters.renderedOutputBufferCount to counters.droppedBufferCount
    }

    fun recentDroppedFrames(): Int {
        val current = frameCounts()?.second ?: return 0
        val drops = (current - lastDropCount).coerceAtLeast(0)
        lastDropCount = current
        return drops
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun rememberViewerVideo(uri: Uri, muted: Boolean, motion: MotionPhotoVideo? = null): ViewerVideoState {
    val context = LocalContext.current
    val lifecycle = LocalView.current.findViewTreeLifecycleOwner()?.lifecycle
    val scope = rememberCoroutineScope()
    val state = remember(uri, lifecycle, motion) { ViewerVideoState(scope, lifecycle) }
    val currentMuted by rememberUpdatedState(muted)

    DisposableEffect(state) {
        val opened = SystemClock.elapsedRealtime()
        val player = ExoPlayer.Builder(context).build()
        player.volume = if (currentMuted) 0f else 1f
        val listener = object : Player.Listener {
            override fun onRenderedFirstFrame() {
                if (!state.rendered) viewerEnhancementMetric("video_ready_ms", SystemClock.elapsedRealtime() - opened)
                state.rendered = true
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                if (videoSize.width > 0 && videoSize.height > 0) {
                    state.sourceFrameSize = android.util.Size(videoSize.width, videoSize.height)
                    state.aspectRatio = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
                }
            }

            override fun onTracksChanged(tracks: Tracks) {
                val group = tracks.groups.firstOrNull { it.type == C.TRACK_TYPE_VIDEO && it.isSelected }
                if (group != null) {
                    val index = (0 until group.length).first(group::isTrackSelected)
                    val format = group.getTrackFormat(index)
                    state.sourceFrameRate = format.frameRate
                    val color = format.colorInfo
                    val transfer = color?.colorTransfer
                    val wide = color?.colorSpace == C.COLOR_SPACE_BT2020
                    state.hdr = transfer == C.COLOR_TRANSFER_HLG || transfer == C.COLOR_TRANSFER_ST2084
                    state.sdr = !state.hdr && !wide && format.sampleMimeType != "video/dolby-vision"
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                    state.invalidateSmartLensFrame()
                    state.analysisPosition = VideoAnalysisPosition(
                        newPosition.positionMs,
                        state.analysisPosition.generation + 1,
                        state.texture?.surfaceTexture?.timestamp,
                    )
                }
            }

            override fun onEvents(player: Player, events: Player.Events) {
                state.playing = player.playWhenReady && player.playbackState != Player.STATE_ENDED
                if (motion != null && player.playbackState == Player.STATE_ENDED) state.finished = true
                if (player.playWhenReady || player.playbackState != Player.STATE_READY) state.invalidateSmartLensFrame()
                state.advancing = player.isPlaying
                state.ready = player.playbackState == Player.STATE_READY
                state.durationMs = player.duration.coerceAtLeast(0L)
                state.positionMs = player.currentPosition.coerceAtLeast(0L)
                state.seekable = player.isCurrentMediaItemSeekable
            }

            override fun onPlayerError(error: PlaybackException) { state.failed = true }
        }
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                player.pause()
                if (motion != null) state.finished = true
            }
        }
        lifecycle?.addObserver(observer)
        player.addListener(listener)
        val mediaItem = MediaItem.fromUri(uri)
        if (motion == null) {
            player.setMediaItem(mediaItem, 0L)
        } else {
            val source = ProgressiveMediaSource.Factory { MotionPhotoDataSource(context, motion) }
            player.setMediaSource(source.createMediaSource(mediaItem))
            player.playWhenReady = true
        }
        player.prepare()
        state.player = player
        onDispose {
            lifecycle?.removeObserver(observer)
            player.removeListener(listener)
            player.release()
        }
    }
    LaunchedEffect(state.player, muted) {
        state.player?.volume = if (muted) 0f else 1f
    }
    return state
}

@Composable
internal fun ViewerVideoSurface(video: ViewerVideoState, opacity: () -> Float) {
    val player = video.player ?: return
    AndroidView(
        factory = {
            TextureView(it).also { view ->
                player.setVideoTextureView(view)
                video.texture = view
            }
        },
        onRelease = { view ->
            if (video.texture === view) video.texture = null
        },
        modifier = Modifier.fillMaxSize().graphicsLayer { alpha = if (video.rendered) opacity() else 0f },
    )
}

@Composable
internal fun ViewerVideoControls(
    video: ViewerVideoState,
    controlsVisible: Boolean,
    muted: Boolean,
    onToggleMute: () -> Unit,
    onShowControls: () -> Unit,
    onOpenAdjustment: (() -> Unit)?,
) {
    val player = video.player ?: return
    if (video.failed) return

    Box(Modifier.fillMaxSize()) {
        if (controlsVisible) {
            VideoTransportBar(video, player, muted, onToggleMute, onOpenAdjustment, Modifier.align(Alignment.BottomCenter))
        } else if (!video.playing) {
            VideoPlayButton(
                playing = false,
                onClick = {
                    onShowControls()
                    video.togglePlayback()
                },
                modifier = Modifier.align(Alignment.Center).size(52.dp)
                    .background(Color.Black.copy(alpha = 0.65f), CircleShape),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoTransportBar(
    video: ViewerVideoState,
    player: ExoPlayer,
    muted: Boolean,
    onToggleMute: () -> Unit,
    onOpenAdjustment: (() -> Unit)?,
    modifier: Modifier,
) {
    var scrubFraction by remember(player) { mutableStateOf<Float?>(null) }
    val duration = video.durationMs
    val position = scrubFraction?.let { (it.toDouble() * duration).roundToLong() } ?: video.positionMs
    val fraction = if (duration > 0L) (position.toDouble() / duration).toFloat().coerceIn(0f, 1f) else 0f
    val seekLabel = stringResource(R.string.viewer_seek)
    val muteLabel = stringResource(if (muted) R.string.viewer_unmute else R.string.viewer_mute)

    LaunchedEffect(player, video.playing) {
        while (isActive) {
            video.positionMs = player.currentPosition.coerceAtLeast(0L)
            if (!video.playing) break
            delay(250L)
        }
    }

    DisposableEffect(video) { onDispose { video.scrubbing = false } }
    val canSeek = video.seekable && duration > 0L
    val elapsed = formatVideoTime(if (duration > 0L) position.coerceIn(0L, duration) else position)
    val total = if (duration > 0L) formatVideoTime(duration) else "–:––"

    val background = remember { Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f))) }
    Box(
        modifier.fillMaxWidth().background(background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal)),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 22.dp, vertical = 8.dp)) {
            Slider(
                value = fraction,
                onValueChange = {
                    video.scrubbing = true
                    video.invalidateSmartLensFrame()
                    scrubFraction = it
                },
                onValueChangeFinished = {
                    val requestedFraction = scrubFraction
                    if (requestedFraction != null && canSeek) {
                        val target = (requestedFraction.toDouble() * duration).roundToLong()
                        if (target != player.currentPosition) {
                            video.invalidateNoiseForSeek()
                            player.seekTo(target)
                        }
                        video.positionMs = target
                    }
                    scrubFraction = null
                    video.scrubbing = false
                },
                enabled = canSeek,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = seekLabel },
                thumb = {
                    Box(Modifier.size(10.dp).background(Color.White.copy(alpha = if (canSeek) 1f else 0.42f), CircleShape))
                },
                track = { TimelineTrack(fraction, canSeek) },
            )
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(elapsed, color = Color.White, style = MaterialTheme.typography.labelMedium)
                Text(total, color = Color.White.copy(alpha = 0.78f), style = MaterialTheme.typography.labelMedium)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                VideoPlayButton(
                    playing = video.playing,
                    onClick = { video.togglePlayback() },
                    modifier = Modifier.size(48.dp).background(Color.White.copy(alpha = 0.14f), CircleShape),
                )
                Spacer(Modifier.weight(1f))
                if (onOpenAdjustment != null) ViewerAdjustButton(onOpenAdjustment)
                MotionIconButton(
                    onClick = onToggleMute,
                    modifier = Modifier.semantics { contentDescription = muteLabel },
                ) {
                    val icon = if (muted) R.drawable.ic_viewer_volume_off else R.drawable.ic_viewer_volume_on
                    Image(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}

@Composable
private fun TimelineTrack(progress: Float, enabled: Boolean) {
    Canvas(Modifier.fillMaxWidth().height(3.dp)) {
        val end = progress * size.width
        val corners = CornerRadius(size.height * 0.5f)
        drawRoundRect(Color.White.copy(alpha = 0.32f), cornerRadius = corners)
        if (enabled && end > 0f) {
            val left = if (layoutDirection == LayoutDirection.Rtl) size.width - end else 0f
            drawRoundRect(Color.White, Offset(left, 0f), Size(end, size.height), corners)
        }
    }
}

@Composable
internal fun VideoPlayButton(playing: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val label = stringResource(if (playing) R.string.viewer_pause else R.string.viewer_play)
    MotionIconButton(onClick, modifier.semantics { contentDescription = label }) {
        if (playing) {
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
