package com.core.veyraview.ui.gallery

import kotlin.random.Random
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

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

/** Fixed group boundaries let unloaded tiles occupy their final size and scroll position. */
internal class PagedAlbumGroups(private val count: Int, rows: Int) : AbstractList<GalleryTileGroup>() {
    private val base = listOf(
        GalleryTile(rows = 2), GalleryTile(column = 1, columns = 2),
        GalleryTile(column = 1, row = 1), GalleryTile(column = 2, row = 1),
    )
    private val pattern = if (rows == 3) {
        (base + listOf(GalleryTile(row = 2, columns = 2), GalleryTile(column = 2, row = 2))).sortedWith(albumTileOrder)
    } else base
    private val flipped = pattern.map { it.copy(row = rows - it.rows - it.row) }.sortedWith(albumTileOrder)
    val itemsPerGroup: Int get() = pattern.size
    override val size: Int get() = if (count == 0) 0 else (count - 1) / itemsPerGroup + 1

    override fun get(index: Int): GalleryTileGroup {
        if (index !in indices) throw IndexOutOfBoundsException("Album group $index")
        val start = index * itemsPerGroup
        val full = if (index % 2 == 0) pattern else flipped
        return GalleryTileGroup(start, full.take(minOf(itemsPerGroup, count - start)))
    }
}

internal class AlbumScrollPositions(
    private val groups: List<GalleryTileGroup>,
    private val pitch: Int,
    private val gap: Int,
    private val sidePadding: Int,
    private val viewportWidth: Int,
) {
    private val paged = groups as? PagedAlbumGroups
    private val fixedWidth = 3L * pitch
    private val groupStarts = if (paged == null) LongArray(groups.size) else null
    private val maxScroll: Long

    init {
        var nextStart = 0L
        if (groupStarts != null) {
            for ((index, group) in groups.withIndex()) {
                groupStarts[index] = nextStart
                nextStart += group.columnCount.toLong() * pitch
            }
        } else if (groups.isNotEmpty()) {
            nextStart = fixedWidth * groups.lastIndex + groups.last().columnCount.toLong() * pitch
        }
        maxScroll = (nextStart - gap + sidePadding * 2L - viewportWidth).coerceAtLeast(0L)
    }

    val canScroll: Boolean get() = maxScroll > 0

    fun groupFor(mediaIndex: Int): Int {
        paged?.let { return (mediaIndex / it.itemsPerGroup).coerceIn(0, groups.lastIndex.coerceAtLeast(0)) }
        val match = groups.binarySearch { it.startIndex.compareTo(mediaIndex) }
        return (if (match >= 0) match else -match - 2).coerceAtLeast(0)
    }

    fun startFor(mediaIndex: Int): Pair<Int, Int> {
        val groupIndex = groupFor(mediaIndex)
        val group = groups.getOrNull(groupIndex) ?: return 0 to 0
        val tile = group.tiles.getOrNull(mediaIndex - group.startIndex) ?: return 0 to 0
        val tileStart = groupStart(groupIndex) + tile.column * pitch
        val tileWidth = tile.columns * pitch - gap
        return positionAt(sidePadding + tileStart + tileWidth / 2 - viewportWidth / 2)
    }

    fun positionFor(progress: Float): Pair<Int, Int> =
        positionAt((progress.coerceIn(0f, 1f).toDouble() * maxScroll).roundToLong())

    fun previewIndex(progress: Float): Int {
        if (groups.isEmpty()) return 0
        val center = (progress.coerceIn(0f, 1f).toDouble() * maxScroll).roundToLong() + viewportWidth / 2 - sidePadding
        val group = groupAt(center.coerceAtLeast(0L))
        var closestIndex = groups[group].startIndex
        var closestDistance = Long.MAX_VALUE
        for (index in (group - 1).coerceAtLeast(0)..(group + 1).coerceAtMost(groups.lastIndex)) {
            val candidate = groups[index]
            candidate.tiles.forEachIndexed { offset, tile ->
                val midpoint = groupStart(index) + tile.column * pitch + (tile.columns * pitch - gap) / 2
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
        if (groupIndex !in groups.indices) return 0L
        return (groupStart(groupIndex) + offset).coerceIn(0L, maxScroll)
    }

    fun progressAt(groupIndex: Int, offset: Int): Float =
        if (canScroll) (scrollOffsetAt(groupIndex, offset).toDouble() / maxScroll).toFloat() else 0f

    private fun positionAt(offset: Long): Pair<Int, Int> {
        if (groups.isEmpty()) return 0 to 0
        val target = offset.coerceIn(0L, maxScroll)
        val group = groupAt(target)
        return group to (target - groupStart(group)).toInt()
    }

    private fun groupStart(index: Int): Long = groupStarts?.get(index) ?: index * fixedWidth

    private fun groupAt(offset: Long): Int {
        val starts = groupStarts ?: return (offset / fixedWidth.coerceAtLeast(1L)).coerceAtMost(groups.lastIndex.toLong()).toInt()
        val match = starts.binarySearch(offset)
        return if (match >= 0) match else -match - 2
    }
}
