package com.core.veyraview

import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import com.core.veyraview.ui.gallery.DefaultGalleryGradient
import com.core.veyraview.ui.gallery.DefaultGalleryPalette
import com.core.veyraview.ui.gallery.GalleryAmbientController
import com.core.veyraview.ui.gallery.GalleryOklab
import com.core.veyraview.ui.gallery.GalleryTile
import com.core.veyraview.ui.gallery.GalleryTileGroup
import com.core.veyraview.ui.gallery.GalleryPaletteCache
import com.core.veyraview.ui.gallery.GalleryPaletteKey
import com.core.veyraview.ui.gallery.GalleryPaletteMix
import com.core.veyraview.ui.gallery.PagedAlbumGroups
import com.core.veyraview.ui.gallery.galleryAmbientAlpha
import com.core.veyraview.ui.gallery.galleryAmbientTau
import com.core.veyraview.ui.gallery.galleryGradientPhase
import com.core.veyraview.ui.gallery.galleryPaletteFromPixels
import com.core.veyraview.ui.gallery.galleryTileWeight
import kotlin.math.pow
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryAmbientTest {
    private val red = 0xFFFF0000.toInt()
    private val blue = 0xFF0000FF.toInt()
    private val redPalette = galleryPaletteFromPixels(IntArray(32) { red })
    private val bluePalette = galleryPaletteFromPixels(IntArray(32) { blue })

    @Test
    fun oklabRoundTripIncludesSrgbPrimariesAndNeutralColors() {
        val colors = listOf(
            -16777216, -1, red, blue, 0xFF00FF00.toInt(),
            0xFF808080.toInt(), 0xFF537AB6.toInt(), 0xFF0A0B0C.toInt(),
        )
        for (color in colors) assertEquals(color, GalleryOklab.fromArgb(color).toArgb())
        assertEquals(DefaultGalleryGradient, DefaultGalleryPalette.toStops())
        assertEquals(0xFF000000.toInt(), GalleryOklab(Double.NaN, 0.0, 0.0).toArgb())
        assertEquals(0xFF000000.toInt(), GalleryOklab(0.5, Double.POSITIVE_INFINITY, 0.0).toArgb())
        assertEquals(0xFF, GalleryOklab(0.5, 0.8, -0.8).toArgb() ushr 24)
    }

    @Test
    fun paletteKeepsBrightAndSaturatedThumbnailsDarkAndPreservesDepth() {
        val samples = listOf(redPalette, bluePalette, galleryPaletteFromPixels(IntArray(32) { 0xFF00FF00.toInt() }))
        for (palette in samples) {
            val stops = palette.toStops()
            val middle = luminance(stops.middle)
            assertTrue(middle > luminance(stops.start))
            assertTrue(middle > luminance(stops.end))
            assertTrue(middle <= 0.10)
        }
        assertTrue(luminance(GalleryOklab(1.0, 0.0, 0.0).toArgb(0.10)) <= 0.102)
        assertNotEquals(redPalette.toStops(), bluePalette.toStops())
    }

    @Test
    fun transparentAndNeutralPixelsStayNeutralWhileDominantHueSurvives() {
        assertEquals(DefaultGalleryPalette, galleryPaletteFromPixels(IntArray(32) { 0x00FF0000 }))
        assertEquals(DefaultGalleryPalette, galleryPaletteFromPixels(IntArray(32) { 0xFF888888.toInt() }))
        assertEquals(DefaultGalleryPalette, galleryPaletteFromPixels(IntArray(32) { -1 }))
        val mixed = galleryPaletteFromPixels(IntArray(32) { if (it < 26) red else blue })
        assertTrue(mixed.distance(redPalette) < mixed.distance(bluePalette))
    }

    @Test
    fun clippedAreaAndCenterDistanceHaveContinuousMirroredWeights() {
        fun weight(start: Int, crossSize: Int = 50) = galleryTileWeight(start, 40, crossSize, -16, 104)
        assertEquals(0.0, weight(-56), 0.0)
        assertTrue(weight(-55) > 0.0)
        assertTrue(weight(-55) < weight(-54))
        assertEquals(0.0, weight(104), 0.0)
        assertEquals(weight(-35), weight(83), 1e-9)
        assertEquals(weight(24) * 2, weight(24, 100), 1e-9)
        assertTrue(weight(24) > weight(-16))
        assertEquals(0.0, weight(24, 0), 0.0)
    }

    @Test
    fun mixUsesOklabAndRetainsUnloadedTilesInTheDenominator() {
        val both = GalleryPaletteMix().apply {
            add(1.0, redPalette)
            add(1.0, bluePalette)
        }
        assertTrue(both.target()!!.distance(redPalette.lerp(bluePalette, 0.5)) < 1e-9)
        val half = GalleryPaletteMix().apply {
            add(1.0, redPalette)
            add(1.0, null)
        }
        assertTrue(half.target()!!.distance(redPalette.lerp(DefaultGalleryPalette, 0.5)) < 1e-9)
        val placeholder = GalleryPaletteMix().apply {
            add(0.39, redPalette)
            add(0.61, null)
        }
        assertNull(placeholder.target())
    }

    @Test
    fun elapsedTimeGivesTheSameConvergenceAt60And120HzWithoutOvershoot() {
        fun simulate(hz: Int): Double {
            val target = 1.0
            var displayed = 0.0
            repeat(hz / 2) {
                val next = displayed + (target - displayed) * galleryAmbientAlpha(1000.0 / hz, 105.0)
                assertTrue(next in displayed..target)
                displayed = next
            }
            return displayed
        }
        assertEquals(simulate(60), simulate(120), 1e-9)
        assertTrue(simulate(60) > 0.98)
        assertEquals(galleryAmbientAlpha(50.0, 105.0), galleryAmbientAlpha(500.0, 105.0), 0.0)
        assertEquals(105.0, galleryAmbientTau(0.0), 0.0)
        assertEquals(215.0, galleryAmbientTau(2_000.0), 0.0)
    }

    @Test
    fun scrubbingFreezesTheDisplayedColorAndDestinationConvergenceStopsTheFrameLoop() {
        val clock = BroadcastFrameClock()
        runBlocking(clock) {
            val first = GalleryPaletteKey("content://media/1", 1, 1)
            val destination = GalleryPaletteKey("content://media/2", 1, 1)
            val cache = GalleryPaletteCache().apply {
                this[first] = redPalette
                this[destination] = bluePalette
            }
            fun view(key: GalleryPaletteKey, offset: Long) = GalleryAmbientController.Viewport(
                offset, false, 300, 1f, listOf(GalleryAmbientController.Tile(key, 1.0, null)),
            )
            val controller = GalleryAmbientController(cache)
            val viewport = mutableStateOf<GalleryAmbientController.Viewport?>(view(first, 0))
            val observer = launch { controller.observe { viewport.value } }
            suspend fun waitForFrames(expected: Boolean) = withTimeout(3_000L) {
                while (clock.hasAwaiters != expected) yield()
            }

            var frame = 0L
            repeat(5) {
                waitForFrames(true)
                clock.sendFrame(frame)
                frame += 16_666_667L
                yield()
            }
            val beforeSeek = controller.stops
            assertNotEquals(DefaultGalleryGradient, beforeSeek)
            assertNotEquals(redPalette.toStops(), beforeSeek)
            viewport.value = null
            Snapshot.sendApplyNotifications()
            waitForFrames(false)
            frame += 1_000_000_000L
            clock.sendFrame(frame)
            assertEquals(beforeSeek, controller.stops)

            viewport.value = view(destination, 20_000_000L)
            Snapshot.sendApplyNotifications()
            waitForFrames(true)
            repeat(70) {
                if (clock.hasAwaiters) clock.sendFrame(frame)
                frame += 16_666_667L
                yield()
            }
            assertEquals(bluePalette.toStops(), controller.stops)
            assertTrue(!clock.hasAwaiters)
            observer.cancelAndJoin()
        }
    }

    @Test
    fun paletteCacheEvictsTheLeastRecentlyUsedEntryAndDistinguishesRevisions() {
        val cache = GalleryPaletteCache(capacity = 2)
        val first = GalleryPaletteKey("content://media/1", 100, 90)
        val second = GalleryPaletteKey("content://media/2", 100, 90)
        val revision = first.copy(modifiedAt = 101)
        cache[first] = redPalette
        cache[second] = bluePalette
        assertEquals(redPalette, cache[first])
        assertNull(cache[revision])
        assertNull(cache[first.copy(addedAt = 99)])
        cache[revision] = bluePalette
        assertNull(cache[second])
        assertEquals(redPalette, cache[first])
        assertEquals(bluePalette, cache[revision])
    }

    @Test
    fun originalPhaseWrapsForLongOffsetsAndRtl() {
        val offset = 1_000_000_000_003L
        val period = 1_500f
        val forward = galleryGradientPhase(offset, 1, period)
        assertEquals(0.9f, forward, 0.001f)
        assertEquals(forward, galleryGradientPhase(offset + 5_000, 1, period), 0.001f)
        assertEquals(period - forward, galleryGradientPhase(offset, -1, period), 0.001f)
        assertEquals(period - forward, galleryGradientPhase(-offset, 1, period), 0.001f)
        assertEquals(0f, galleryGradientPhase(5_000, 1, period), 0f)
    }

    @Test
    fun folderViewportSkipsToolbarAndClipsTilesAtTheStatusInset() {
        val controller = GalleryAmbientController(GalleryPaletteCache())
        val requested = mutableListOf<Int>()
        val groups = listOf(GalleryTileGroup(0, listOf(GalleryTile(), GalleryTile(row = 1))))
        controller.viewport(
            layout = layout(-24, 80, item(0, -100), item(1, -10)),
            groups = groups,
            horizontal = false,
            pitch = 100f,
            gap = 10f,
            scrollOffset = 100L,
            scrolling = true,
            density = 1f,
        ) {
            requested += it
            null
        }
        assertEquals(listOf(0), requested)
    }

    @Test
    fun albumViewportReadsOnlyVisibleTilesAfterADeepSeekInAMillionItemAlbum() {
        val controller = GalleryAmbientController(GalleryPaletteCache())
        val groups = PagedAlbumGroups(1_000_000, rows = 3)
        val visibleGroup = groups.last()
        val requested = mutableListOf<Int>()
        val view = controller.viewport(
            layout = layout(-16, 800, item(groups.lastIndex, 0)),
            groups = groups,
            horizontal = true,
            pitch = 100f,
            gap = 10f,
            scrollOffset = 20_000_000L,
            scrolling = false,
            density = 1f,
        ) {
            requested += it
            null
        }
        assertEquals(visibleGroup.tiles.indices.map { visibleGroup.startIndex + it }, requested)
        assertTrue(requested.isNotEmpty())
        assertTrue(!view.hasMedia)
    }

    private fun item(index: Int, offset: Int) = object : LazyListItemInfo {
        override val index = index
        override val offset = offset
        override val size = 90
        override val key = index
    }

    private fun layout(low: Int, high: Int, vararg items: LazyListItemInfo) =
        object : LazyListLayoutInfo {
            override val visibleItemsInfo = items.toList()
            override val viewportStartOffset = low
            override val viewportEndOffset = high
            override val totalItemsCount = (items.maxOfOrNull { it.index } ?: -1) + 1
        }

    private fun luminance(color: Int): Double {
        fun linear(shift: Int): Double {
            val value = ((color ushr shift) and 0xFF) / 255.0
            return if (value <= 0.04045) value / 12.92 else ((value + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * linear(16) + 0.7152 * linear(8) + 0.0722 * linear(0)
    }
}
