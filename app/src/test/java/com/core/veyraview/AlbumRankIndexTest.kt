package com.core.veyraview

import com.core.veyraview.data.AlbumOrderKey
import com.core.veyraview.data.AlbumRankBuilder
import com.core.veyraview.data.AlbumRankIndex
import com.core.veyraview.data.FenwickCounts
import com.core.veyraview.data.albumOrder
import com.core.veyraview.ui.gallery.AlbumScrollPositions
import com.core.veyraview.ui.gallery.PagedAlbumGroups
import java.time.Instant
import kotlin.random.Random
import kotlin.system.measureNanoTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumRankIndexTest {
    @Test
    fun fenwickBoundariesAndLongCounts() {
        assertNull(FenwickCounts(longArrayOf()).find(0))
        val counts = FenwickCounts(longArrayOf(500, 300, 700, 0, Int.MAX_VALUE.toLong()))
        assertNull(counts.find(-1))
        assertEquals(0 to 0L, counts.find(0))
        assertEquals(0 to 0L, counts.find(499))
        assertEquals(1 to 500L, counts.find(500))
        assertEquals(2 to 800L, counts.find(900))
        assertEquals(4 to 1500L, counts.find(1500))
        assertEquals(4 to 1500L, counts.find(counts.prefix(5) - 1))
        assertNull(counts.find(counts.prefix(5)))
    }

    @Test
    fun fenwickUpdatesMatchLinearReference() {
        val random = Random(144)
        repeat(50) {
            val values = LongArray(random.nextInt(1, 80)) { random.nextLong(50) }
            val fenwick = FenwickCounts(values)
            repeat(120) {
                val index = random.nextInt(values.size)
                val replacement = random.nextLong(100)
                fenwick.add(index, replacement - values[index])
                values[index] = replacement
                val rank = random.nextLong(values.sum() + 1)
                var prefix = 0L
                val bucket = values.indexOfFirst {
                    if (prefix + it > rank) true else {
                        prefix += it
                        false
                    }
                }
                assertEquals(if (bucket == -1) null else bucket to prefix, fenwick.find(rank))
                assertEquals(values.take(index).sum(), fenwick.prefix(index))
            }
        }
    }

    @Test
    fun adaptiveBucketsMatchOrderAcrossKoreanCalendarBoundariesAndDenseTies() {
        val midnight = Instant.parse("2026-01-31T15:00:00Z").toEpochMilli()
        val times = listOf(midnight + 3_600_000, midnight + 60_000, midnight + 1000, midnight, midnight - 1, 0L)
        val unordered = times.flatMap { time ->
            List(125) { index -> AlbumOrderKey(time, index.toLong() % 5, (index / 2).toLong() * 11, index % 2 == 0) }
        }
        val keys = unordered.shuffled(Random(27)).sortedWith(albumOrder)
        val builder = AlbumRankBuilder(target = 21)
        keys.forEach(builder::add)
        val index = builder.build()
        assertEquals(keys.size.toLong(), index.count)
        assertTrue(index.buckets.all { it.count in 1..21 })
        assertTrue(keys.zipWithNext().all { (first, next) -> albumOrder.compare(first, next) < 0 })
        keys.forEachIndexed { rank, key ->
            val position = checkNotNull(index.locate(rank.toLong()))
            assertEquals(position, index.locate(key))
            assertEquals(keys[position.start.toInt()], position.bucket.first)
            assertEquals(keys[position.start.toInt() + position.bucket.count - 1], position.bucket.last)
        }
        assertNull(index.locate(-1))
        assertNull(index.locate(index.count))
        assertNull(index.locate(AlbumOrderKey(midnight * 2, 0, 0, false)))
        assertEquals(0L, AlbumRankBuilder().build().count)
        assertEquals(1L, AlbumRankBuilder().apply { add(keys.first()) }.build().count)
    }

    @Test
    fun largeMosaicMapsRanksAndPixelPositionsWithoutIntegerOverflow() {
        val size = 10_000_001
        for (rows in 2..3) {
            val groups = PagedAlbumGroups(size, rows)
            val positions = AlbumScrollPositions(groups, pitch = 900, gap = 36, sidePadding = 48, viewportWidth = 2000)
            assertEquals(size, groups.last().startIndex + groups.last().tiles.size)
            val (endGroup, endOffset) = positions.positionFor(1f)
            assertTrue(positions.scrollOffsetAt(endGroup, endOffset) > Int.MAX_VALUE)
            assertEquals(1f, positions.progressAt(endGroup, endOffset), 0.00001f)
            for (progress in listOf(0f, 0.9f, 0.1f, 1f)) {
                val rank = positions.previewIndex(progress)
                assertTrue(rank in 0 until size)
                val group = groups[positions.groupFor(rank)]
                assertTrue(rank in group.startIndex until group.startIndex + group.tiles.size)
            }
        }
    }

    @Test
    fun streamingScaleAndIndexedJumpMeasurements() {
        val startDate = Instant.parse("2026-12-01T00:00:00Z").toEpochMilli()
        for (size in listOf(100_000, 1_000_000, 10_000_000)) {
            val builds = mutableListOf<Double>()
            val fenwick = mutableListOf<Double>()
            val seeks = mutableListOf<Double>()
            var bucketCount = 0
            repeat(5) {
                val builder = AlbumRankBuilder()
                val build = measureNanoTime {
                    repeat(size) { rank ->
                        val date = startDate - rank / 20 * 1000L
                        builder.add(AlbumOrderKey(date, 120, (size - rank) * 11L, false))
                    }
                }
                lateinit var index: AlbumRankIndex
                val finish = measureNanoTime { index = builder.build() }
                assertEquals(size.toLong(), index.count)
                assertTrue(index.buckets.size < size / 250)
                bucketCount = index.buckets.size
                val destinations = longArrayOf(0L, size * 9L / 10, size / 10L, size / 2L, size - 1L)
                var checksum = 0L
                val seek = measureNanoTime {
                    repeat(20_000) { query ->
                        val rank = destinations[query % destinations.size]
                        val position = checkNotNull(index.locate(rank))
                        checksum += position.start
                    }
                }
                assertTrue(checksum > 0L)
                builds += build / 1_000_000.0
                fenwick += finish / 1_000_000.0
                seeks += seek / 20_000.0
            }
            fun List<Double>.summary() = sorted().let { list -> "median=${list[2]}, max=${list.last()}" }
            println("Album synthetic n=$size buckets=$bucketCount stream_ms=${builds.summary()} " +
                "build_ms=${fenwick.summary()} lookup_ns=${seeks.summary()}")
        }
    }
}
