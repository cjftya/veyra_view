package com.core.veyraview.ui.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import com.core.veyraview.data.FolderCover
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PaletteSampleEdge = 24
private const val PaletteEpsilon = 0.0005
private val paletteDispatcher = Dispatchers.Default.limitedParallelism(1)

internal data class GalleryPaletteKey(val uri: String, val modifiedAt: Long, val addedAt: Long)

internal class GalleryPaletteCache(capacity: Int = 384) {
    private val entries = object : LinkedHashMap<GalleryPaletteKey, GalleryAmbientPalette>(capacity, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<GalleryPaletteKey, GalleryAmbientPalette>,
        ) = size > capacity
    }

    operator fun get(key: GalleryPaletteKey): GalleryAmbientPalette? = entries[key]

    operator fun set(key: GalleryPaletteKey, palette: GalleryAmbientPalette) {
        entries[key] = palette
    }
}

internal fun FolderCover.paletteKey() = GalleryPaletteKey(uri.toString(), recency.modifiedAt, recency.addedAt)

internal class GalleryAmbientController(private val cache: GalleryPaletteCache) {
    private data class Thumbnail(val key: GalleryPaletteKey, val bitmap: WeakReference<Bitmap>)
    internal data class Tile(val key: GalleryPaletteKey?, val weight: Double, val bitmap: WeakReference<Bitmap>?)

    internal data class Viewport(
        internal val scrollOffset: Long,
        internal val scrolling: Boolean,
        internal val length: Int,
        internal val density: Float,
        private val tiles: List<Tile>,
    ) {
        internal val hasMedia get() = tiles.any { it.key != null }

        internal fun contains(key: GalleryPaletteKey) = tiles.any { it.key == key && it.bitmap != null }

        internal fun nextRequest(cache: GalleryPaletteCache): Pair<GalleryPaletteKey, Bitmap>? {
            var priority = 0.0
            var request: Pair<GalleryPaletteKey, Bitmap>? = null
            for (tile in tiles) {
                val key = tile.key ?: continue
                if (tile.weight <= priority || cache[key] != null) continue
                val bitmap = tile.bitmap?.get() ?: continue
                priority = tile.weight
                request = key to bitmap
            }
            return request
        }

        internal fun target(cache: GalleryPaletteCache): GalleryAmbientPalette? {
            val mix = GalleryPaletteMix()
            for (tile in tiles) mix.add(tile.weight, tile.key?.let { cache[it] })
            return mix.target()
        }
    }

    private val thumbnails = mutableStateMapOf<Int, Thumbnail>()
    private var current = DefaultGalleryPalette
    var stops by mutableStateOf(DefaultGalleryGradient)
        private set

    fun register(rank: Int, key: GalleryPaletteKey, bitmap: Bitmap): () -> Unit {
        val thumbnail = Thumbnail(key, WeakReference(bitmap))
        thumbnails[rank] = thumbnail
        return { if (thumbnails[rank] === thumbnail) thumbnails.remove(rank) }
    }

    fun viewport(
        layout: LazyListLayoutInfo,
        groups: List<GalleryTileGroup>,
        horizontal: Boolean,
        pitch: Float,
        gap: Float,
        scrollOffset: Long,
        scrolling: Boolean,
        density: Float,
        keyAt: (Int) -> GalleryPaletteKey?,
    ): Viewport {
        val firstGroupIndex = if (horizontal) 0 else 1
        val low = if (horizontal) layout.viewportStartOffset else maxOf(0, layout.viewportStartOffset)
        val high = layout.viewportEndOffset
        val tiles = buildList {
            for (item in layout.visibleItemsInfo) {
                val group = groups.getOrNull(item.index - firstGroupIndex) ?: continue
                group.tiles.forEachIndexed { index, tile ->
                    val start = if (horizontal) tile.column else tile.row
                    val along = if (horizontal) tile.columns else tile.rows
                    val across = if (horizontal) tile.rows else tile.columns
                    val weight = galleryTileWeight(
                        item.offset + (start * pitch).roundToInt(),
                        (along * pitch - gap).roundToInt(),
                        (across * pitch - gap).roundToInt(),
                        low,
                        high,
                    )
                    if (weight > 0.0) {
                        val rank = group.startIndex + index
                        val key = keyAt(rank)
                        val source = thumbnails[rank]?.takeIf { it.key == key }?.bitmap
                        add(Tile(key, weight, source))
                    }
                }
            }
        }
        return Viewport(scrollOffset, scrolling, high - low, density, tiles)
    }

    suspend fun observe(readViewport: () -> Viewport?) = coroutineScope {
        var latest: Viewport? = null
        var target = current
        var animation: Job? = null
        var worker: Job? = null
        var analyzing: GalleryPaletteKey? = null
        val motion = GalleryAmbientMotion()

        fun updateTarget() {
            target = latest?.target(cache) ?: return
            if (animation?.isActive == true || current == target) return
            animation = launch {
                var previousFrame = withFrameNanos { it }
                while (current.distance(target) > PaletteEpsilon) {
                    val frame = withFrameNanos { it }
                    val elapsedMillis = (frame - previousFrame) / 1_000_000.0
                    current = current.lerp(target, galleryAmbientAlpha(elapsedMillis, motion.tauMillis))
                    stops = current.toStops()
                    previousFrame = frame
                }
                current = target
                stops = target.toStops()
            }
        }

        snapshotFlow(readViewport).collect { viewport ->
            val view = viewport?.takeIf { it.hasMedia }
            latest = view
            val inFlight = analyzing
            if (view == null || (inFlight != null && !view.contains(inFlight))) {
                worker?.cancel()
                worker = null
                analyzing = null
            }
            if (view == null) {
                motion.reset()
                animation?.cancel()
                animation = null
                target = current
                return@collect
            }
            motion.record(view.scrollOffset, view.scrolling, view.length, view.density, System.nanoTime())
            updateTarget()
            // Pick one current visible request at a time. No bitmap backlog survives a viewport change.
            if (worker?.isActive != true) {
                var request = view.nextRequest(cache)
                analyzing = request?.first ?: return@collect
                worker = launch {
                    while (true) {
                        val (key, bitmap) = request ?: break
                        analyzing = key
                        val palette = withContext(paletteDispatcher) {
                            ensureActive()
                            readGalleryPalette(bitmap)
                        }
                        if (latest?.contains(key) == true) {
                            cache[key] = palette
                            updateTarget()
                        }
                        request = latest?.nextRequest(cache)
                    }
                    analyzing = null
                }
            }
        }
    }
}

private class GalleryAmbientMotion {
    private var previousOffset = 0L
    private var previousTime = 0L
    private var speed = 0.0
    val tauMillis get() = galleryAmbientTau(speed)

    fun reset() {
        previousTime = 0L
        speed = 0.0
    }

    fun record(offset: Long, scrolling: Boolean, viewportLength: Int, density: Float, now: Long) {
        if (!scrolling) {
            reset()
            return
        }
        if (previousTime == 0L) {
            previousOffset = offset
            previousTime = now
        } else if (offset != previousOffset) {
            val delta = abs(offset - previousOffset)
            val durationMillis = ((now - previousTime) / 1_000_000.0).coerceAtLeast(1.0)
            speed = if (delta > viewportLength.toLong() * 2) {
                0.0
            } else {
                val measured = delta * 1_000.0 / (durationMillis * density)
                speed + (measured - speed) * galleryAmbientAlpha(durationMillis, 45.0)
            }
            previousOffset = offset
            previousTime = now
        }
    }
}

@Composable
internal fun ObserveGalleryAmbient(
    controller: GalleryAmbientController,
    viewport: () -> GalleryAmbientController.Viewport?,
) {
    val latestViewport by rememberUpdatedState(viewport)
    LaunchedEffect(controller) { controller.observe { latestViewport() } }
}

@Composable
internal fun RegisterGalleryThumbnail(
    controller: GalleryAmbientController,
    rank: Int,
    cover: FolderCover,
    bitmap: Bitmap?,
) {
    if (bitmap == null) return
    val key = remember(cover) { cover.paletteKey() }
    DisposableEffect(controller, rank, key, bitmap) {
        val unregister = controller.register(rank, key, bitmap)
        onDispose { unregister() }
    }
}

private fun readGalleryPalette(bitmap: Bitmap): GalleryAmbientPalette {
    if (bitmap.isRecycled || (Build.VERSION.SDK_INT >= 26 && bitmap.config == Bitmap.Config.HARDWARE)) {
        return DefaultGalleryPalette
    }
    val sample = Bitmap.createBitmap(PaletteSampleEdge, PaletteSampleEdge, Bitmap.Config.ARGB_8888)
    return try {
        val bounds = Rect(0, 0, PaletteSampleEdge, PaletteSampleEdge)
        Canvas(sample).drawBitmap(bitmap, null, bounds, Paint(Paint.FILTER_BITMAP_FLAG))
        val pixels = IntArray(PaletteSampleEdge * PaletteSampleEdge)
        sample.getPixels(pixels, 0, PaletteSampleEdge, 0, 0, PaletteSampleEdge, PaletteSampleEdge)
        galleryPaletteFromPixels(pixels)
    } catch (_: IllegalArgumentException) {
        DefaultGalleryPalette
    } catch (error: CancellationException) {
        throw error
    } catch (_: IllegalStateException) {
        DefaultGalleryPalette
    } finally {
        sample.recycle()
    }
}
