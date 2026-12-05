package com.core.veyraview.data

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.util.Log
import com.core.veyraview.BuildConfig
import java.io.Closeable
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

internal const val AlbumPageSize = 200

internal data class AlbumPage(val start: Int, val items: List<AlbumMedia>) {
    fun get(rank: Int): AlbumMedia? = items.getOrNull(rank - start)
}

internal class AlbumChanged(val generationChanged: Boolean = false) :
    IllegalStateException("MediaStore changed while reading the album")

/** One instance belongs to one observer refresh and one volume-qualified folder. */
internal class AlbumRepository(
    private val context: Context,
    private val access: MediaAccess,
    folderId: String,
) : Closeable {
    private val volume = folderId.substringBefore('/')
    private val directory = folderId.substringAfter('/')
    private val resolver = context.contentResolver
    private val relativePaths = Build.VERSION.SDK_INT >= 29
    private val collections = buildList {
        if (access.photos || access.selected) add(Collection(MediaStore.Images.Media.getContentUri(volume), false))
        if (access.videos || access.selected) add(Collection(MediaStore.Video.Media.getContentUri(volume), true))
    }
    private val folderFilter = folderFilter()
    private var stamp: StoreStamp? = null
    private var capturedDates: SQLiteDatabase? = null
    private var dateFile: File? = null

    private data class StoreStamp(val version: String, val generation: Long?)
    private data class Collection(val uri: Uri, val video: Boolean)
    private data class OrderedRow(val key: AlbumOrderKey, val taken: Long, val providerDate: Boolean = true)
    private data class Filter(val sql: String, val args: List<String> = emptyList()) {
        infix fun and(other: Filter) = Filter("($sql) AND (${other.sql})", args + other.args)
    }

    suspend fun count(): Int = albumIo { signal ->
        val started = SystemClock.elapsedRealtime()
        stamp = storeStamp()
        val count = collections.sumOf { collection ->
            query(collection, arrayOf(MediaColumns._ID), folderFilter, signal = signal).use { it.count.toLong() }
        }
        checkCurrent()
        check(count <= Int.MAX_VALUE) { "Album contains too many items for Compose: $count" }
        metric("count_ms", started, count)
        count.toInt()
    }

    /**
     * Missing provider dates may move anywhere in the album after reading the file. Keep their
     * resolved order keys in a disposable private database, with no per-item metadata in memory.
     */
    suspend fun prepareDates() = albumIo { signal ->
        val started = SystemClock.elapsedRealtime()
        var rows = 0L
        val finder = folderFilter and Filter("${MediaColumns.DATE_TAKEN} IS NULL OR ${MediaColumns.DATE_TAKEN} <= 0")
        for (collection in collections) {
            query(collection, dateProjection, finder, signal = signal).use { cursor ->
                if (!cursor.moveToFirst()) return@use
                val db = capturedDates ?: openDateTable()
                db.beginTransaction()
                try {
                    db.compileStatement("INSERT INTO dates VALUES (?, ?, ?, ?, ?)").use { insert ->
                        do {
                            signal.throwIfCanceled()
                            val cover = FolderCover(
                                ContentUris.withAppendedId(collection.uri, cursor.getLong(0)), collection.video,
                                MediaRecency(cursor.getLong(2), cursor.getLong(1), cursor.getLong(0)),
                            )
                            val taken = readCaptureDate(context, cover)
                            val date = taken.takeIf { it > 0L } ?: cover.recency.albumDateMillis
                            insert.bindLong(1, if (collection.video) 1 else 0)
                            insert.bindLong(2, cover.recency.id)
                            insert.bindLong(3, date)
                            insert.bindLong(4, cover.recency.addedAt)
                            insert.bindLong(5, taken)
                            insert.executeInsert()
                            rows++
                        } while (cursor.moveToNext())
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
        }
        capturedDates?.execSQL("CREATE INDEX dates_order ON dates (date DESC, added DESC, id DESC, video ASC)")
        signal.throwIfCanceled()
        checkCurrent()
        metric("fallback_dates_ms", started, rows)
    }

    suspend fun buildIndex(expectedCount: Int): AlbumRankIndex = albumIo { signal ->
        val started = SystemClock.elapsedRealtime()
        val builder = AlbumRankBuilder()
        orderedRows(signal = signal) { builder.add(it.key); true }
        val collected = SystemClock.elapsedRealtime()
        val index = builder.build()
        checkCurrent()
        if (index.count != expectedCount.toLong()) throw AlbumChanged()
        metric("index_scan_ms", started, index.count, collected)
        metric("fenwick_build_ms", collected, index.buckets.size.toLong())
        index
    }

    suspend fun page(
        start: Int,
        count: Int,
        index: AlbumRankIndex?,
        before: AlbumMedia? = null,
        after: AlbumMedia? = null,
    ): AlbumPage = albumIo { signal ->
        val started = SystemClock.elapsedRealtime()
        val length = minOf(AlbumPageSize, count - start)
        val position = if (before == null && after == null) index?.locate(start.toLong()) else null
        var skip = if (before != null || after != null) 0 else start - (position?.start ?: 0L).toInt()
        val bound = before?.orderKey() ?: after?.orderKey() ?: position?.bucket?.first
        val keys = ArrayList<OrderedRow>(length)
        orderedRows(bound, position != null, after != null, skip + length, signal) { row ->
            if (skip > 0) skip-- else keys.add(row)
            keys.size < length
        }
        if (after != null) keys.reverse()
        if (keys.size != length) throw stalePage()
        val items = readMetadata(keys, signal)
        checkCurrent()
        metric("page_ms", started, start.toLong())
        AlbumPage(start, items)
    }

    suspend fun rankOf(uri: Uri, index: AlbumRankIndex): Int? = albumIo { signal ->
        val collection = collections.firstOrNull { it.uri.pathSegments == uri.pathSegments.dropLast(1) }
            ?: return@albumIo null
        val id = uri.lastPathSegment?.toLongOrNull() ?: return@albumIo null
        val key = findKey(collection, id, signal) ?: return@albumIo null
        val (bucket, start) = index.locate(key) ?: return@albumIo null
        var rank = start.toInt()
        var found = false
        orderedRows(bucket.first, inclusive = true, limit = bucket.count, signal = signal) { row ->
            found = row.key == key
            if (!found) rank++
            !found
        }
        checkCurrent()
        rank.takeIf { found }
    }

    private fun findKey(collection: Collection, id: Long, signal: CancellationSignal): AlbumOrderKey? {
        val match = folderFilter and Filter("${MediaColumns._ID} = ?", listOf(id.toString()))
        val raw = query(collection, dateProjection, match, signal = signal).use { cursor ->
            if (!cursor.moveToFirst()) return null
            AlbumOrderKey(cursor.getLong(3), cursor.getLong(1), id, collection.video)
        }
        if (raw.date > 0L) return raw
        return capturedDates?.rawQuery(
            "SELECT date FROM dates WHERE video = ? AND id = ?",
            arrayOf(if (collection.video) "1" else "0", id.toString()), signal,
        )?.use { cursor -> if (cursor.moveToFirst()) raw.copy(date = cursor.getLong(0)) else null }
    }

    private fun readMetadata(keys: List<OrderedRow>, signal: CancellationSignal): List<AlbumMedia> {
        val metadata = HashMap<Pair<Boolean, Long>, AlbumMedia>(keys.size)
        for (collection in collections) {
            val rows = keys.filter { it.key.video == collection.video }.associateBy { it.key.id }
            if (rows.isEmpty()) continue
            val projection = metadataProjection.let {
                if (relativePaths || !collection.video) it + MediaStore.Images.ImageColumns.ORIENTATION else it
            }
            val parameters = List(rows.size) { "?" }.joinToString()
            val match = folderFilter and Filter("${MediaColumns._ID} IN ($parameters)", rows.keys.map(Long::toString))
            query(collection, projection, match, signal = signal).use { cursor ->
                while (cursor.moveToNext()) {
                    signal.throwIfCanceled()
                    val id = cursor.getLong(0)
                    val row = rows.getValue(id)
                    val width = cursor.getInt(4)
                    val height = cursor.getInt(5)
                    val rotation = if (projection.size > metadataProjection.size) cursor.getInt(8) else 0
                    val ratio = when {
                        width <= 0 || height <= 0 -> 1f
                        rotation == 90 || rotation == 270 -> height.toFloat() / width
                        else -> width.toFloat() / height
                    }
                    val cover = FolderCover(
                        ContentUris.withAppendedId(collection.uri, id), collection.video,
                        MediaRecency(cursor.getLong(2), row.key.added, id, row.taken),
                    )
                    val rawTaken = cursor.getLong(7).coerceAtLeast(0L)
                    val expectedTaken = if (row.providerDate) row.taken else 0L
                    if (cover.recency.albumDateMillis != row.key.date ||
                        cursor.getLong(1) != row.key.added || rawTaken != expectedTaken
                    ) throw stalePage()
                    metadata[collection.video to id] = AlbumMedia(cover, cursor.getString(3).orEmpty(), ratio, cursor.getString(6))
                }
            }
        }
        return keys.map { metadata[it.key.video to it.key.id] ?: throw stalePage() }
    }

    private data class Source(val cursor: Cursor, val row: (Cursor) -> OrderedRow) {
        var current: OrderedRow? = null
            private set

        fun advance() {
            current = if (cursor.moveToNext()) row(cursor) else null
        }
    }

    private fun orderedRows(
        bound: AlbumOrderKey? = null,
        inclusive: Boolean = false,
        reverse: Boolean = false,
        limit: Int? = null,
        signal: CancellationSignal,
        consume: (OrderedRow) -> Boolean,
    ) {
        val direction = if (reverse) "ASC" else "DESC"
        val sources = mutableListOf<Source>()
        try {
            for (collection in collections) {
                for (nullAdded in listOf(false, true)) {
                    val date = MediaColumns.DATE_TAKEN
                    val added = MediaColumns.DATE_ADDED
                    val id = MediaColumns._ID
                    val missing = if (nullAdded) "IS NULL" else "IS NOT NULL"
                    var filter = folderFilter and Filter("$date > 0 AND $added $missing")
                    if (bound != null) {
                        filter = filter and seek(bound, inclusive, reverse, date, added, id, collection.video, nullAdded)
                    }
                    val sort = if (nullAdded) "$date $direction, $id $direction" else
                        "$date $direction, $added $direction, $id $direction"
                    val cursor = query(collection, orderProjection, filter, sort, limit, signal)
                    sources.add(Source(cursor) {
                        val taken = it.getLong(2)
                        OrderedRow(AlbumOrderKey(taken, it.getLong(1), it.getLong(0), collection.video), taken)
                    })
                }
            }
            capturedDates?.let { db ->
                val filter = bound?.let { seek(it, inclusive, reverse, "date", "added", "id", null, false) }
                val where = filter?.let { "WHERE ${it.sql}" }.orEmpty()
                val videoOrder = if (reverse) "DESC" else "ASC"
                val limitSql = limit?.let { "LIMIT $it" }.orEmpty()
                val cursor = db.rawQuery(
                    "SELECT date, added, id, video, taken FROM dates $where " +
                        "ORDER BY date $direction, added $direction, id $direction, video $videoOrder $limitSql",
                    filter?.args?.toTypedArray(), signal,
                )
                sources.add(Source(cursor) {
                    OrderedRow(
                        AlbumOrderKey(it.getLong(0), it.getLong(1), it.getLong(2), it.getInt(3) != 0),
                        it.getLong(4),
                        providerDate = false,
                    )
                })
            }
            sources.forEach(Source::advance)
            val comparator = if (reverse) albumOrder.reversed() else albumOrder
            while (true) {
                signal.throwIfCanceled()
                var next: Source? = null
                for (source in sources) {
                    val candidate = source.current ?: continue
                    val precedes = next?.current?.let { comparator.compare(candidate.key, it.key) < 0 } ?: true
                    if (precedes) next = source
                }
                val selected = next ?: break
                if (!consume(checkNotNull(selected.current))) break
                selected.advance()
            }
        } finally {
            sources.forEach { it.cursor.close() }
        }
    }

    private fun seek(
        bound: AlbumOrderKey, inclusive: Boolean, reverse: Boolean,
        date: String, added: String, id: String, video: Boolean?, nullAdded: Boolean,
    ): Filter {
        val op = if (reverse) ">" else "<"
        val sameCollection = video == bound.video
        val otherCollectionFollows = if (reverse) video == false && bound.video else video == true && !bound.video
        val idAtBound = when {
            video == null -> {
                val videoOp = if (reverse) "<" else ">"
                val equals = if (inclusive) "=" else ""
                Filter("($id $op ? OR ($id = ? AND video $videoOp$equals ?))",
                    listOf(bound.id.toString(), bound.id.toString(), if (bound.video) "1" else "0"))
            }
            otherCollectionFollows || (sameCollection && inclusive) -> Filter("$id $op= ?", listOf(bound.id.toString()))
            else -> Filter("$id $op ?", listOf(bound.id.toString()))
        }
        val earlierDate = Filter("$date $op ?", listOf(bound.date.toString()))
        if (nullAdded) {
            if (bound.added == 0L) {
                return Filter("${earlierDate.sql} OR ($date = ? AND ${idAtBound.sql})",
                    earlierDate.args + bound.date.toString() + idAtBound.args)
            }
            return if (if (reverse) bound.added < 0L else bound.added > 0L) {
                Filter("$date $op= ?", earlierDate.args)
            } else earlierDate
        }
        return Filter(
            "${earlierDate.sql} OR ($date = ? AND ($added $op ? OR ($added = ? AND ${idAtBound.sql})))",
            earlierDate.args + listOf(bound.date.toString(), bound.added.toString(), bound.added.toString()) + idAtBound.args,
        )
    }

    @Suppress("DEPRECATION")
    private fun folderFilter(): Filter {
        if (relativePaths) {
            val path = MediaColumns.RELATIVE_PATH
            return if (directory.isEmpty()) Filter("$path IS NULL OR $path = '' OR $path = '/'")
            else Filter("$path IN (?, ?)", listOf(directory, "$directory/"))
        }
        val path = MediaColumns.DATA
        if (directory.isEmpty()) {
            return Filter("$path IS NULL OR $path NOT GLOB '*/*' OR ($path GLOB '/*' AND $path NOT GLOB '/*/*')")
        }
        val escaped = buildString {
            directory.forEach { char ->
                if (char in "*?[") append('[').append(char).append(']') else append(char)
            }
        }
        return Filter("$path GLOB ? AND $path NOT GLOB ?", listOf("$escaped/*", "$escaped/*/*"))
    }

    private fun query(
        collection: Collection, projection: Array<String>, filter: Filter,
        sort: String? = null, limit: Int? = null, signal: CancellationSignal,
    ): Cursor {
        val cursor = if (Build.VERSION.SDK_INT >= 26) {
            val args = Bundle().apply {
                putString(ContentResolver.QUERY_ARG_SQL_SELECTION, filter.sql)
                putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, filter.args.toTypedArray())
                sort?.let { putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, it) }
                limit?.let { putInt(ContentResolver.QUERY_ARG_LIMIT, it) }
            }
            resolver.query(collection.uri, projection, args, signal)
        } else {
            resolver.query(collection.uri, projection, filter.sql, filter.args.toTypedArray(), sort, signal)
        }
        return checkNotNull(cursor) { "MediaStore query did not return a cursor" }
    }

    private fun openDateTable(): SQLiteDatabase {
        val file = createDateFile(context.cacheDir)
        dateFile = file
        return SQLiteDatabase.openOrCreateDatabase(file, null).also { db ->
            capturedDates = db
            db.execSQL("CREATE TABLE dates (video INTEGER, id INTEGER, date INTEGER, added INTEGER, taken INTEGER, " +
                "PRIMARY KEY (video, id)) WITHOUT ROWID")
        }
    }

    private fun checkCurrent() {
        if (mediaAccess(context) != access) throw SecurityException("Media access changed while reading the album")
        if (storeStamp() != stamp) throw AlbumChanged(generationChanged = true)
    }

    private fun stalePage(): AlbumChanged {
        checkCurrent()
        return AlbumChanged()
    }

    private fun storeStamp(): StoreStamp? = when {
        Build.VERSION.SDK_INT >= 30 -> {
            if (volume !in MediaStore.getExternalVolumeNames(context)) throw IOException("Media volume is no longer mounted")
            StoreStamp(MediaStore.getVersion(context, volume), MediaStore.getGeneration(context, volume))
        }
        Build.VERSION.SDK_INT >= 29 -> StoreStamp(MediaStore.getVersion(context), null)
        else -> null
    }

    override fun close() {
        try {
            capturedDates?.close()
        } finally {
            dateFile?.let { SQLiteDatabase.deleteDatabase(it) }
        }
    }

    private companion object {
        var clearedOldFiles = false

        @Synchronized
        fun createDateFile(cacheDir: File): File {
            if (!clearedOldFiles) {
                cacheDir.listFiles { file -> file.name.startsWith("album-dates-") && file.name.endsWith(".db") }
                    ?.forEach { SQLiteDatabase.deleteDatabase(it) }
                clearedOldFiles = true
            }
            return File.createTempFile("album-dates-", ".db", cacheDir)
        }

        val orderProjection = arrayOf(MediaColumns._ID, MediaColumns.DATE_ADDED, MediaColumns.DATE_TAKEN)
        val dateProjection = arrayOf(MediaColumns._ID, MediaColumns.DATE_ADDED, MediaColumns.DATE_MODIFIED, MediaColumns.DATE_TAKEN)
        val metadataProjection = arrayOf(
            MediaColumns._ID, MediaColumns.DATE_ADDED, MediaColumns.DATE_MODIFIED, MediaColumns.DISPLAY_NAME,
            MediaColumns.WIDTH, MediaColumns.HEIGHT, MediaColumns.MIME_TYPE, MediaColumns.DATE_TAKEN,
        )
    }
}

private fun AlbumMedia.orderKey() = cover.recency.let {
    AlbumOrderKey(it.albumDateMillis, it.addedAt, it.id, cover.isVideo)
}

private suspend fun <T> albumIo(read: (CancellationSignal) -> T): T = withContext(Dispatchers.IO) {
    suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        try {
            continuation.resume(read(signal))
        } catch (error: Exception) {
            continuation.resumeWithException(error)
        }
    }
}

private fun metric(label: String, started: Long, value: Long, end: Long = SystemClock.elapsedRealtime()) {
    if (BuildConfig.DEBUG) Log.d("VeyraAlbum", "$label=${end - started} value=$value")
}
