package com.core.veyraview.ui.gallery

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.core.veyraview.R
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Composable
internal fun Modifier.galleryParallax(
    horizontal: Boolean,
    scrub: GalleryParallaxScrub? = null,
    scrollOffset: () -> Long,
): Modifier {
    val resources = LocalContext.current.resources
    val atlases by produceState(AuroraAtlases.cached, resources) {
        value = AuroraAtlases.load(resources)
    }
    return drawWithCache {
        val along = if (horizontal) size.width else size.height
        val across = if (horizontal) size.height else size.width
        val direction = if (horizontal && layoutDirection == LayoutDirection.Rtl) -1 else 1
        val fog = AuroraLayer(seed = 63790L, fog = true, interval = maxOf(along * 0.88f, 280.dp.toPx()))
        val light = AuroraLayer(seed = 91843L, fog = false, interval = maxOf(along * 0.66f, 220.dp.toPx()))

        onDrawBehind {
            val textures = atlases
            val opacity = scrub?.opacity?.value ?: 1f
            if (textures != null && along > 0f && across > 0f && opacity > 0f) {
                val offset = (scrub?.heldOffset ?: scrollOffset()).toDouble() * direction
                drawIntoCanvas { target ->
                    val canvas = target.nativeCanvas
                    val save = canvas.save()
                    canvas.clipRect(0f, 0f, size.width, size.height)
                    if (!horizontal) {
                        canvas.translate(size.width, 0f)
                        canvas.rotate(90f)
                    }
                    fog.draw(canvas, textures.fog, along, across, offset * 0.08, opacity)
                    light.draw(canvas, textures.light, along, across, offset * 0.25, opacity)
                    canvas.restoreToCount(save)
                }
            }
        }
    }
}

private class AuroraLayer(seed: Long, fog: Boolean, private val interval: Float) {
    private val field = AuroraField(seed, fog)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val destination = RectF()

    fun draw(canvas: Canvas, atlas: AuroraAtlas, along: Float, across: Float, position: Double, opacity: Float) {
        val firstCell = auroraCell(position, interval)
        val lastCell = auroraCell(position + along, interval)
        val phase = (position - firstCell * interval.toDouble()).toFloat()
        var index = firstCell - 1
        while (index <= lastCell + 1) {
            val sprite = field.sprite(index)
            val left = ((index - firstCell).toFloat() + sprite.start) * interval - phase
            val right = left + sprite.span * interval
            if (left < along && right > 0f) {
                val top = sprite.crossStart * across
                destination.set(left, top, right, top + sprite.crossSpan * across)
                paint.alpha = (255f * opacity * sprite.opacity).roundToInt()
                canvas.drawBitmap(atlas.bitmap, atlas.frames[sprite.variant], destination, paint)
            }
            index++
        }
    }
}

private class AuroraAtlas(val bitmap: Bitmap) {
    private val width = bitmap.width / AuroraVariants
    val frames = Array(AuroraVariants) { index -> Rect(index * width, 0, (index + 1) * width, bitmap.height) }
}

private class AuroraAtlases(val fog: AuroraAtlas, val light: AuroraAtlas) {
    companion object {
        private val lock = Mutex()

        @Volatile
        var cached: AuroraAtlases? = null
            private set

        suspend fun load(resources: Resources): AuroraAtlases? = cached ?: withContext(Dispatchers.IO) {
            lock.withLock {
                cached ?: run {
                    val options = BitmapFactory.Options().apply {
                        inScaled = false
                        inPreferredConfig = Bitmap.Config.ARGB_8888
                    }
                    val fog = BitmapFactory.decodeResource(resources, R.drawable.gallery_aurora_fog, options)
                    val light = BitmapFactory.decodeResource(resources, R.drawable.gallery_aurora_light, options)
                    if (fog == null || light == null) null else {
                        AuroraAtlases(AuroraAtlas(fog), AuroraAtlas(light)).also { cached = it }
                    }
                }
            }
        }
    }
}

internal class GalleryParallaxScrub(private val scope: CoroutineScope) {
    var heldOffset by mutableStateOf<Long?>(null)
        private set
    val opacity = Animatable(1f)
    private var active = false
    private var transition: Job? = null

    fun begin(offset: Long) {
        if (active) return
        active = true
        if (heldOffset == null) heldOffset = offset
        transition?.cancel()
        transition = scope.launch { opacity.animateTo(0f, tween(100)) }
    }

    fun finish() {
        if (!active) return
        active = false
        transition?.cancel()
        transition = scope.launch {
            if (opacity.value > 0f) opacity.animateTo(0f, tween(80))
            heldOffset = null
            opacity.animateTo(1f, tween(170))
        }
    }
}
