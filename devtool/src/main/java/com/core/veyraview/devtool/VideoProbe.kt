package com.core.veyraview.devtool

import android.content.Context
import android.media.MediaCodecList
import android.net.Uri
import android.os.Handler
import android.util.Log
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.VideoFrameProcessor
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.ui.PlayerView

@UnstableApi
internal class VideoProbe(
    context: Context,
    private val view: PlayerView,
    private val handler: Handler,
    private val onStatus: (String) -> Unit,
) {
    private val adjustment = VideoAdjustmentEffect()
    private var hasFrame = false
    private var pausedUpdatePending = false
    private var decoderStarts = 0
    private var redrawRequests = 0
    private var decoderName = "pending"
    private var format: Format? = null

    val player: ExoPlayer = ExoPlayer.Builder(
        context,
        ReplayRenderersFactory(context).setEnableDecoderFallback(true),
    ).build()

    private val redraw = Runnable {
        if (!player.playWhenReady && hasFrame && pausedUpdatePending) {
            redrawRequests++
            pausedUpdatePending = false
            player.setVideoEffects(VideoFrameProcessor.REDRAW)
            Log.i(ProbeLog.TAG, "pausedRedraw posMs=${player.currentPosition} drawsBefore=${adjustment.drawCount.get()}")
        }
    }

    private val listener = object : Player.Listener {
        override fun onVideoSizeChanged(videoSize: VideoSize) {
            if (videoSize.width > 0) onStatus("Video · Media3 GL · ${videoSize.width}×${videoSize.height}")
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) scheduleRedraw()
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (reason == Player.DISCONTINUITY_REASON_SEEK) {
                hasFrame = false
                handler.removeCallbacks(redraw)
            }
        }

        override fun onRenderedFirstFrame() {
            hasFrame = true
            scheduleRedraw()
        }

        override fun onPlayerError(error: PlaybackException) {
            Log.e(ProbeLog.TAG, "Video ${error.errorCodeName}", error)
            onStatus("${error.errorCodeName} · ${error.cause?.message ?: error.message}")
        }
    }

    private val analytics = object : AnalyticsListener {
        override fun onVideoDecoderInitialized(
            eventTime: AnalyticsListener.EventTime,
            decoderName: String,
            initializedTimestampMs: Long,
            initializationDurationMs: Long,
        ) {
            decoderStarts++
            val hardware = runCatching {
                MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.firstOrNull { it.name == decoderName }
                    ?.isHardwareAccelerated
            }.getOrNull()
            this@VideoProbe.decoderName = "$decoderName(hw=${hardware ?: "unknown"})"
            Log.i(ProbeLog.TAG, "decoder name=${this@VideoProbe.decoderName} initMs=$initializationDurationMs")
        }

        override fun onVideoInputFormatChanged(
            eventTime: AnalyticsListener.EventTime,
            format: Format,
            decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
        ) {
            this@VideoProbe.format = format
            Log.i(ProbeLog.TAG, "videoFormat $format color=${format.colorInfo}")
        }
    }

    init {
        player.addListener(listener)
        player.addAnalyticsListener(analytics)
        player.repeatMode = Player.REPEAT_MODE_ONE
        view.player = player
        player.setVideoEffects(listOf(adjustment))
    }

    fun load(uri: Uri, positionMs: Long, play: Boolean) {
        handler.removeCallbacks(redraw)
        hasFrame = false
        pausedUpdatePending = false
        player.setMediaItem(MediaItem.fromUri(uri), positionMs)
        player.prepare()
        player.playWhenReady = play
    }

    fun apply(params: AdjustmentParams) {
        if (adjustment.params.getAndSet(params) == params) return
        // While playing, the next frame reads the new snapshot without a pipeline flush.
        pausedUpdatePending = true
        scheduleRedraw()
    }

    private fun scheduleRedraw() {
        handler.removeCallbacks(redraw)
        if (!player.playWhenReady && hasFrame && pausedUpdatePending) handler.postDelayed(redraw, 100)
    }

    fun stats(): String {
        val counters = player.videoDecoderCounters
        counters?.ensureUpdated()
        return "video posMs=${player.currentPosition} playing=${player.isPlaying} " +
            "decoder=$decoderName decoderStarts=$decoderStarts format=${format?.sampleMimeType} " +
            "size=${format?.width}x${format?.height} fps=${format?.frameRate} " +
            "rendered=${counters?.renderedOutputBufferCount} dropped=${counters?.droppedBufferCount} " +
            "skipped=${counters?.skippedOutputBufferCount} glPrograms=${adjustment.programCount.get()} " +
            "glDraws=${adjustment.drawCount.get()} redrawRequests=$redrawRequests"
    }

    fun release() {
        handler.removeCallbacks(redraw)
        view.player = null
        player.removeListener(listener)
        player.removeAnalyticsListener(analytics)
        player.release()
    }
}
