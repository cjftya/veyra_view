package com.core.veyraview.devtool

import android.content.Context
import android.os.Handler
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.video.MediaCodecVideoRenderer
import androidx.media3.exoplayer.video.PlaybackVideoGraphWrapper
import androidx.media3.exoplayer.video.VideoFrameReleaseControl
import androidx.media3.exoplayer.video.VideoRendererEventListener

@UnstableApi
internal class ReplayRenderersFactory(context: Context) : DefaultRenderersFactory(context) {
    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        val builder = MediaCodecVideoRenderer.Builder(context)
            .setCodecAdapterFactory(getCodecAdapterFactory())
            .setMediaCodecSelector(mediaCodecSelector)
            .setEnableDecoderFallback(enableDecoderFallback)
            .setAllowedJoiningTimeMs(allowedVideoJoiningTimeMs)
            .setEventHandler(eventHandler)
            .setEventListener(eventListener)

        out.add(object : MediaCodecVideoRenderer(builder) {
            override fun createPlaybackVideoGraphWrapper(
                context: Context,
                videoFrameReleaseControl: VideoFrameReleaseControl,
            ): PlaybackVideoGraphWrapper =
                PlaybackVideoGraphWrapper.Builder(context, videoFrameReleaseControl)
                    .setEnablePlaylistMode(true)
                    // The 1.11.1 default graph does not enable the frame replay cache.
                    .setEnableReplayableCache(true)
                    .setClock(clock)
                    .build()
        })
    }
}
