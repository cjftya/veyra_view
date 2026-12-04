package com.core.veyraview

import com.core.veyraview.ui.gallery.folderTileGroups
import com.core.veyraview.ui.gallery.folderColumnCount
import com.core.veyraview.ui.gallery.AlbumScrollPositions
import com.core.veyraview.ui.gallery.AuroraField
import com.core.veyraview.ui.gallery.auroraCell
import com.core.veyraview.ui.gallery.albumRowCount
import com.core.veyraview.ui.gallery.albumTileGroups
import com.core.veyraview.ui.gallery.folderScrollStarts
import com.core.veyraview.ui.gallery.GalleryTile
import com.core.veyraview.ui.gallery.GalleryTileGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FolderTileLayoutTest {
    @Test
    fun scrollDistanceIsContinuousAcrossGroupBoundariesAndLongJumps() {
        val narrow = GalleryTileGroup(0, listOf(GalleryTile()))
        val wide = GalleryTileGroup(1, listOf(GalleryTile(columns = 2, rows = 2)))
        val groups = listOf(narrow, wide)
        val album = AlbumScrollPositions(groups, pitch = 112, gap = 12, sidePadding = 16, viewportWidth = 100)
        assertEquals(112L, album.scrollOffsetAt(1, 0))
        assertEquals(111L, album.scrollOffsetAt(0, 111))

        val folderStarts = folderScrollStarts(groups, toolbarHeight = 64, gap = 12) { it.rowCount * 112 - 12 }
        assertEquals(listOf(0L, 76L, 188L), folderStarts.toList())
        val largeAlbum = AlbumScrollPositions(List(25_000) { wide.copy(startIndex = it) }, 112, 12, 16, 100)
        val (lastGroup, endOffset) = largeAlbum.positionFor(1f)
        assertEquals(5_599_920L, largeAlbum.scrollOffsetAt(lastGroup, endOffset))
    }

    @Test
    fun auroraRevisitingACellReproducesItsGeometryAfterLongOrReverseScrolls() {
        val field = AuroraField(seed = 91843, fog = false)
        fun sample(index: Long) = field.sprite(index).run {
            listOf(variant.toFloat(), start, span, crossStart, crossSpan, opacity)
        }
        val initial = sample(2)
        for (index in 0L..25_000L) sample(index)
        for (index in 0L downTo -25_000L) sample(index)
        assertEquals(initial, sample(2))
        assertTrue((0L..24L).map(::sample).distinct().size > 20)
    }

    @Test
    fun auroraPositionIsContinuousAcrossCellsInBothDirections() {
        val field = AuroraField(seed = 63790, fog = true)
        val interval = 320f
        fun localLeft(index: Long, position: Double): Float {
            val first = auroraCell(position, interval)
            val phase = (position - first * interval.toDouble()).toFloat()
            return ((index - first).toFloat() + field.sprite(index).start) * interval - phase
        }
        for (index in listOf(-50_000L, -1L, 0L, 1L, 50_000L)) {
            val boundary = index * interval.toDouble()
            assertEquals(index - 1, auroraCell(boundary - 0.125, interval))
            assertEquals(index, auroraCell(boundary, interval))
            assertEquals(0.25f, localLeft(index, boundary - 0.125) - localLeft(index, boundary + 0.125), 0.001f)
        }
    }

    @Test
    fun foldersAddThirdColumnOnlyAtFortyPercentWithSpaceForAnotherCard() {
        assertEquals(2, folderColumnCount(799, 480, 216, 16, 10))
        assertEquals(3, folderColumnCount(800, 480, 216, 16, 10))
        assertEquals(2, folderColumnCount(800, 480, 216, 16, 2))
        assertEquals(2, folderColumnCount(75, 45, 22, 32, 10))
    }

    @Test
    fun fastScrollPreviewUsesTheMediaNearestTheTargetViewportCenter() {
        val groups = albumTileGroups(List(5) { 0.5f })
        val positions = AlbumScrollPositions(groups, pitch = 112, gap = 12, sidePadding = 16, viewportWidth = 300)

        assertEquals(1, positions.previewIndex(0f))
        assertEquals(2, positions.previewIndex(0.5f))
        assertEquals(3, positions.previewIndex(1f))
    }

    @Test
    fun albumAddsThirdRowWhenEmptySpaceReachesFortyPercent() {
        assertEquals(3, albumRowCount(toolbarExcludedHeight = 600, footerHeight = 60, cell = 144, gap = 12, mediaCount = 30))
        assertEquals(2, albumRowCount(toolbarExcludedHeight = 599, footerHeight = 60, cell = 144, gap = 12, mediaCount = 30))
        assertEquals(2, albumRowCount(toolbarExcludedHeight = 600, footerHeight = 60, cell = 144, gap = 12, mediaCount = 2))
        assertEquals(3, albumRowCount(toolbarExcludedHeight = 540, footerHeight = 0, cell = 144, gap = 12, mediaCount = 30))
    }

    @Test
    fun threeRowsKeepOrderAndFillEveryColumnExceptTheLastSingleCard() {
        val allowedSizes = setOf(1 to 1, 2 to 1, 1 to 2)
        val shapes = listOf(1.65f, 0.5f, 1f, 1.05f, 2f, 0.7f)
        for (length in 1..24) {
            val groups = albumTileGroups(List(length) { shapes[(it + length) % shapes.size] }, rowCount = 3)
            var next = 0
            for (group in groups) {
                assertEquals(next, group.startIndex)
                assertEquals(group.tiles.sortedWith(compareBy({ it.column }, { it.row })), group.tiles)
                val cells = mutableSetOf<Pair<Int, Int>>()
                for (tile in group.tiles) {
                    assertTrue(tile.columns to tile.rows in allowedSizes)
                    for (row in tile.row until tile.row + tile.rows) {
                        for (column in tile.column until tile.column + tile.columns) {
                            assertTrue(row in 0..2)
                            assertTrue(cells.add(column to row))
                        }
                    }
                }
                next += group.tiles.size
                if (group.tiles.size > 1) assertEquals(group.columnCount * 3, cells.size)
                else assertEquals(length, next)
            }
            assertEquals(length, next)
        }
    }

    @Test
    fun albumFillsTwoRowsAndFavorsMatchingMediaShapes() {
        val groups = albumTileGroups(listOf(2f, 2f, 0.5f, 1f, 1f))
        assertEquals(listOf(2 to 1, 2 to 1, 1 to 2, 1 to 1, 1 to 1),
            groups.flatMap { group -> group.tiles.map { it.columns to it.rows } })

        for (length in 1..20) {
            val ratios = List(length) { index -> listOf(0.45f, 1.65f, 2f, 0.88f, 1f)[(index + length) % 5] }
            var count = 0
            for (group in albumTileGroups(ratios)) {
                assertEquals(count, group.startIndex)
                val cells = mutableSetOf<Pair<Int, Int>>()
                for (tile in group.tiles) {
                    for (row in tile.row until tile.row + tile.rows) {
                        for (column in tile.column until tile.column + tile.columns) {
                            assertTrue(row in 0..1)
                            assertTrue(cells.add(column to row))
                        }
                    }
                }
                assertEquals(group.columnCount * 2, cells.size)
                count += group.tiles.size
            }
            assertEquals(length, count)
        }
    }

    @Test
    fun albumStartsNearTheRepresentativesActualTile() {
        val groups = albumTileGroups(listOf(0.5f, 0.5f, 0.5f, 0.5f, 0.5f))
        val positions = AlbumScrollPositions(groups, pitch = 112, gap = 12, sidePadding = 16, viewportWidth = 300)
        assertEquals(0 to 0, positions.startFor(0))
        assertEquals(1 to 28, positions.startFor(2))
    }

    @Test
    fun fastScrollMapsAcrossUnevenGroupsAndReachesBothEnds() {
        val groups = albumTileGroups(listOf(2f, 2f, 0.5f, 1f, 1f, 2f, 2f))
        val positions = AlbumScrollPositions(groups, pitch = 112, gap = 12, sidePadding = 16, viewportWidth = 300)

        assertTrue(positions.canScroll)
        assertEquals(0 to 0, positions.positionFor(0f))
        for (progress in listOf(0.15f, 0.5f, 0.85f, 1f)) {
            val (group, offset) = positions.positionFor(progress)
            assertEquals(progress, positions.progressAt(group, offset), 0.002f)
        }

        val smallAlbum = AlbumScrollPositions(groups.take(1), 112, 12, 16, 300)
        assertTrue(!smallAlbum.canScroll)
        assertEquals(0 to 0, smallAlbum.positionFor(1f))
    }

    @Test
    fun tileGroupsFillTheGridWithoutOverlapsOrMissingFolders() {
        val allowedSizes = setOf(1 to 1, 2 to 1, 1 to 2)

        for (columnCount in 2..3) {
            for (count in 0..24) {
                for (seed in 0..24) {
                    var placed = 0
                    for (group in folderTileGroups(count, seed, columnCount)) {
                        assertEquals(placed, group.startIndex)
                        val cells = mutableSetOf<Pair<Int, Int>>()
                        for (tile in group.tiles) {
                            assertTrue(tile.columns to tile.rows in allowedSizes)
                            for (row in tile.row until tile.row + tile.rows) {
                                for (column in tile.column until tile.column + tile.columns) {
                                    assertTrue(column in 0 until columnCount)
                                    assertTrue(cells.add(column to row))
                                }
                            }
                        }
                        if (columnCount == 3 && count == 1) {
                            assertEquals(setOf(1 to 0), cells)
                        } else {
                            assertEquals(group.rowCount * columnCount, cells.size)
                        }
                        placed += group.tiles.size
                    }
                    assertEquals(count, placed)
                }
            }
        }
    }

    @Test
    fun sameSeedKeepsTheLayoutAndDifferentSeedsCanVaryIt() {
        val layout = folderTileGroups(folderCount = 8, seed = 0)
        assertEquals(layout, folderTileGroups(folderCount = 8, seed = 0))
        assertTrue((1..10).any { folderTileGroups(folderCount = 8, seed = it) != layout })
    }
}
