package com.core.veyraview.ui.gallery

import kotlin.random.Random
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class GalleryTile(
    val column: Int = 0,
    val row: Int = 0,
    val columns: Int = 1,
    val rows: Int = 1,
)

internal data class GalleryTileGroup(val startIndex: Int, val tiles: List<GalleryTile>) {
    val rowCount: Int get() = tiles.maxOf { it.row + it.rows }
    val columnCount: Int get() = tiles.maxOf { it.column + it.columns }
}

private val tilePatterns = listOf(
    listOf(GalleryTile(columns = 2)),
    listOf(GalleryTile(), GalleryTile(column = 1)),
    listOf(GalleryTile(rows = 2), GalleryTile(column = 1, rows = 2)),
    listOf(GalleryTile(rows = 2), GalleryTile(column = 1), GalleryTile(column = 1, row = 1)),
    listOf(GalleryTile(), GalleryTile(column = 1, rows = 2), GalleryTile(row = 1)),
)

private val threeColumnFolderPatterns = tilePatterns.flatMap { pattern ->
    val height = pattern.maxOf { it.row + it.rows }
    val right = GalleryTile(column = 2)
    val extraColumn = if (height == 1) listOf(listOf(right)) else {
        listOf(listOf(right.copy(rows = 2)), listOf(right, right.copy(row = 1)))
    }
    extraColumn.map { (pattern + it).sortedWith(compareBy(GalleryTile::row, GalleryTile::column)) }
}

internal fun folderTileGroups(folderCount: Int, seed: Int, columnCount: Int = 2): List<GalleryTileGroup> = buildList {
    val random = Random(seed)
    val patterns = if (columnCount == 3) threeColumnFolderPatterns else tilePatterns
    var startIndex = 0
    while (startIndex < folderCount) {
        val remaining = folderCount - startIndex
        val tiles = if (columnCount == 3 && remaining == 1) {
            listOf(GalleryTile(column = 1))
        } else {
            patterns.filter { it.size <= remaining && (columnCount == 2 || remaining - it.size != 1) }.random(random)
        }
        add(GalleryTileGroup(startIndex, tiles))
        startIndex += tiles.size
    }
}

internal fun folderScrollStarts(
    groups: List<GalleryTileGroup>,
    toolbarHeight: Int,
    gap: Int,
    groupHeight: (GalleryTileGroup) -> Int,
): LongArray {
    val starts = LongArray(groups.size + 1)
    var nextStart = toolbarHeight.toLong() + gap
    for ((index, group) in groups.withIndex()) {
        starts[index + 1] = nextStart
        nextStart += groupHeight(group).toLong() + gap
    }
    return starts
}

internal fun folderColumnCount(availableWidth: Int, twoColumnWidth: Int, cell: Int, gap: Int, folderCount: Int): Int =
    if (canFitThirdTile(availableWidth, availableWidth - twoColumnWidth, cell, gap, folderCount)) 3 else 2

private val twoRowAlbumPatterns = tilePatterns.map { pattern ->
    pattern.map { tile -> GalleryTile(column = tile.row, row = tile.column, columns = tile.rows, rows = tile.columns) }
}

private val albumTileOrder = compareBy(GalleryTile::column, GalleryTile::row)
private val threeRowAlbumPatterns = twoRowAlbumPatterns.flatMap { pattern ->
    val bottomLeft = GalleryTile(row = 2)
    val lowerRows = if (pattern.maxOf { it.column + it.columns } == 1) {
        listOf(listOf(bottomLeft))
    } else {
        listOf(listOf(bottomLeft.copy(columns = 2)), listOf(bottomLeft, bottomLeft.copy(column = 1)))
    }
    lowerRows.flatMap { lowerRow ->
        val combined = pattern + lowerRow
        listOf(
            combined.sortedWith(albumTileOrder),
            combined.map { it.copy(row = 3 - it.row - it.rows) }.sortedWith(albumTileOrder),
        )
    }
}.distinct()

internal fun albumRowCount(toolbarExcludedHeight: Int, footerHeight: Int, cell: Int, gap: Int, mediaCount: Int): Int {
    val galleryHeight = toolbarExcludedHeight - footerHeight
    val emptySpace = galleryHeight - (2 * cell + gap)
    return if (canFitThirdTile(toolbarExcludedHeight, emptySpace, cell, gap, mediaCount)) 3 else 2
}

private fun canFitThirdTile(availableSpace: Int, emptySpace: Int, cell: Int, gap: Int, itemCount: Int): Boolean =
    itemCount >= 3 && cell > 0 && emptySpace >= cell + gap && emptySpace * 100L >= availableSpace * 40L

internal fun albumTileGroups(aspectRatios: List<Float>, rowCount: Int = 2): List<GalleryTileGroup> = buildList {
    val patterns = if (rowCount == 3) threeRowAlbumPatterns else twoRowAlbumPatterns
    val preferredRatios = aspectRatios.map { ratio ->
        when {
            ratio < 0.85f -> 0.5f
            ratio > 1.28f -> 2f
            else -> 1f
        }
    }
    var startIndex = 0
    while (startIndex < preferredRatios.size) {
        val remaining = preferredRatios.size - startIndex
        val matchingPatterns = patterns.filter { it.size <= remaining }
        val tiles = matchingPatterns.maxByOrNull { pattern ->
            val matches = pattern.mapIndexed { index, tile ->
                val ratio = tile.columns.toFloat() / tile.rows
                val preferred = preferredRatios[startIndex + index]
                minOf(ratio / preferred, preferred / ratio)
            }
            matches.average() + matches.first() * 0.25 + pattern.size * 0.02
        } ?: listOf(
            when (preferredRatios[startIndex]) {
                0.5f -> GalleryTile(rows = 2)
                2f -> GalleryTile(columns = 2)
                else -> GalleryTile()
            },
        )
        add(GalleryTileGroup(startIndex, tiles))
        startIndex += tiles.size
    }
}

internal class AlbumScrollPositions(
    private val groups: List<GalleryTileGroup>,
    private val pitch: Int,
    private val gap: Int,
    private val sidePadding: Int,
    private val viewportWidth: Int,
) {
    private val groupStarts = IntArray(groups.size)
    private val maxScroll: Int

    init {
        var nextStart = 0
        for ((index, group) in groups.withIndex()) {
            groupStarts[index] = nextStart
            nextStart += group.columnCount * pitch
        }
        maxScroll = (nextStart - gap + sidePadding * 2 - viewportWidth).coerceAtLeast(0)
    }

    val canScroll: Boolean get() = maxScroll > 0

    fun startFor(mediaIndex: Int): Pair<Int, Int> {
        val groupIndex = groups.indexOfFirst { mediaIndex in it.startIndex until it.startIndex + it.tiles.size }
        if (groupIndex == -1) return 0 to 0

        val group = groups[groupIndex]
        val tile = group.tiles[mediaIndex - group.startIndex]
        val tileStart = groupStarts[groupIndex] + tile.column * pitch
        val tileWidth = tile.columns * pitch - gap
        return positionAt(sidePadding + tileStart + tileWidth / 2 - viewportWidth / 2)
    }

    fun positionFor(progress: Float): Pair<Int, Int> =
        positionAt((progress.coerceIn(0f, 1f) * maxScroll).roundToInt())

    fun previewIndex(progress: Float): Int {
        if (groups.isEmpty()) return 0
        val center = (progress.coerceIn(0f, 1f) * maxScroll).roundToInt() + viewportWidth / 2 - sidePadding
        val group = groupAt(center.coerceAtLeast(0))
        var closestIndex = groups[group].startIndex
        var closestDistance = Int.MAX_VALUE
        for (index in (group - 1).coerceAtLeast(0)..(group + 1).coerceAtMost(groups.lastIndex)) {
            val candidate = groups[index]
            candidate.tiles.forEachIndexed { offset, tile ->
                val midpoint = groupStarts[index] + tile.column * pitch + (tile.columns * pitch - gap) / 2
                val distance = abs(midpoint - center)
                if (distance < closestDistance) {
                    closestIndex = candidate.startIndex + offset
                    closestDistance = distance
                }
            }
        }
        return closestIndex
    }

    fun scrollOffsetAt(groupIndex: Int, offset: Int): Long {
        val start = groupStarts.getOrNull(groupIndex) ?: return 0L
        return (start.toLong() + offset).coerceIn(0L, maxScroll.toLong())
    }

    fun progressAt(groupIndex: Int, offset: Int): Float =
        if (canScroll) scrollOffsetAt(groupIndex, offset).toFloat() / maxScroll else 0f

    private fun positionAt(offset: Int): Pair<Int, Int> {
        if (groupStarts.isEmpty()) return 0 to 0
        val target = offset.coerceIn(0, maxScroll)
        val group = groupAt(target)
        return group to (target - groupStarts[group])
    }

    private fun groupAt(offset: Int): Int {
        val match = groupStarts.binarySearch(offset)
        return if (match >= 0) match else -match - 2
    }
}
