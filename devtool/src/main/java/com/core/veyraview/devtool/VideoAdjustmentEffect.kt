package com.core.veyraview.devtool

import android.content.Context
import android.opengl.GLES20
import android.util.Log
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@UnstableApi
internal class VideoAdjustmentEffect : GlEffect {
    val params = AtomicReference(AdjustmentParams.Identity)
    val programCount = AtomicInteger()
    val drawCount = AtomicInteger()

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram {
        val program = try {
            GlProgram(VERTEX_SHADER, VIDEO_SHADER)
        } catch (e: GlUtil.GlException) {
            throw VideoFrameProcessingException(e)
        }
        program.setBufferAttribute("position", floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f), 2)
        programCount.incrementAndGet()
        if (useHdr) Log.w(ProbeLog.TAG, "HDR detected; adjustment bypassed")
        return object : BaseGlShaderProgram(useHdr, 1) {
            override fun configure(inputWidth: Int, inputHeight: Int) = Size(inputWidth, inputHeight)

            override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
                val snapshot = if (useHdr) AdjustmentParams.Identity else params.get()
                try {
                    program.use()
                    program.setSamplerTexIdUniform("frame", inputTexId, 0)
                    program.setFloatUniform("brightness", snapshot.brightness)
                    program.setFloatUniform("contrast", snapshot.contrast)
                    program.setFloatUniform("gamma", snapshot.gamma)
                    program.setFloatUniform("enabled", if (snapshot == AdjustmentParams.Identity) 0f else 1f)
                    program.bindAttributesAndUniforms()
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    GlUtil.checkGlError()
                    drawCount.incrementAndGet()
                } catch (e: GlUtil.GlException) {
                    throw VideoFrameProcessingException(e, presentationTimeUs)
                }
            }

            override fun release() {
                try {
                    program.delete()
                } catch (e: GlUtil.GlException) {
                    throw VideoFrameProcessingException(e)
                } finally {
                    super.release()
                }
            }
        }
    }
}

private const val VERTEX_SHADER = """
    attribute vec2 position;
    varying vec2 uv;
    void main() {
        gl_Position = vec4(position, 0.0, 1.0);
        uv = (position + 1.0) * 0.5;
    }
"""

private val VIDEO_SHADER = """
    precision highp float;
    varying vec2 uv;
    uniform sampler2D frame;
    uniform float brightness;
    uniform float contrast;
    uniform float gamma;
    uniform float enabled;
    $ADJUST_RGB
    void main() {
        vec4 pixel = texture2D(frame, uv);
        gl_FragColor = enabled == 0.0 ? pixel :
            vec4(adjustRgb(pixel.rgb, brightness, contrast, gamma), pixel.a);
    }
"""
