package com.core.veyraview.data

import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.TimeZone

// An album belongs to one volume. The final tie-break is the collection within that volume.
internal data class AlbumOrderKey(val date: Long, val added: Long, val id: Long, val video: Boolean)

internal val albumOrder = compareByDescending<AlbumOrderKey> { it.date }
    .thenByDescending { it.added }
    .thenByDescending { it.id }
    .thenBy { it.video }

internal class FenwickCounts(counts: LongArray) {
    private val tree = LongArray(counts.size + 1)

    init {
        for (index in 1..counts.size) {
            tree[index] += counts[index - 1]
            val parent = index + (index and -index)
            if (parent < tree.size) tree[parent] += tree[index]
        }
    }

    fun prefix(endExclusive: Int): Long {
        require(endExclusive in 0..tree.lastIndex)
        var end = endExclusive
        var sum = 0L
        while (end > 0) {
            sum += tree[end]
            end -= end and -end
        }
        return sum
    }

    fun add(index: Int, delta: Long) {
        require(index in 0 until tree.lastIndex)
        var node = index + 1
        while (node < tree.size) {
            tree[node] += delta
            node += node and -node
        }
    }

    /** Returns the 0-based bucket and the cumulative count before it. */
    fun find(rank: Long): Pair<Int, Long>? {
        if (rank < 0L) return null
        var node = 0
        var sum = 0L
        var bit = Integer.highestOneBit(tree.lastIndex)
        while (bit != 0) {
            val candidate = node + bit
            if (candidate < tree.size && sum + tree[candidate] <= rank) {
                sum += tree[candidate]
                node = candidate
            }
            bit = bit ushr 1
        }
        return if (node < tree.lastIndex) node to sum else null
    }
}

internal data class AlbumBucket(val first: AlbumOrderKey, val last: AlbumOrderKey, val count: Int)

internal class AlbumRankIndex(val buckets: List<AlbumBucket>) {
    private val counts = FenwickCounts(LongArray(buckets.size) { buckets[it].count.toLong() })
    val count: Long get() = counts.prefix(buckets.size)

    internal data class Position(val bucket: AlbumBucket, val start: Long)

    fun locate(rank: Long): Position? = counts.find(rank)?.let { (index, start) ->
        Position(buckets[index], start)
    }

    fun locate(key: AlbumOrderKey): Position? {
        val match = buckets.binarySearch { albumOrder.compare(it.first, key) }
        val index = if (match >= 0) match else -match - 2
        val bucket = buckets.getOrNull(index) ?: return null
        return bucket.takeIf { albumOrder.compare(key, it.last) <= 0 }
            ?.let { Position(it, counts.prefix(index)) }
    }
}

internal const val AlbumBucketTarget = 1_000

/** Takes keys in album order. Dense regions retain sparse keyset seek points. */
internal class AlbumRankBuilder(private val target: Int = AlbumBucketTarget) {
    private val calendar = GregorianCalendar(TimeZone.getTimeZone("Asia/Seoul"), Locale.ROOT)
    private val buckets = mutableListOf<AlbumBucket>()
    private var tail: AlbumBucket? = null
    private val months = Group(0)

    init {
        require(target > 0)
    }

    fun add(key: AlbumOrderKey) = months.add(key)

    fun build(): AlbumRankIndex {
        months.flush()
        finishMonth()
        return AlbumRankIndex(buckets.toList())
    }

    private fun finishMonth() {
        tail?.let(buckets::add)
        tail = null
    }

    private fun append(bucket: AlbumBucket) {
        val previous = tail
        if (previous != null && previous.count <= target - bucket.count) {
            tail = AlbumBucket(previous.first, bucket.last, previous.count + bucket.count)
        } else {
            previous?.let(buckets::add)
            tail = bucket
        }
    }

    private inner class Group(private val depth: Int) {
        private val pending = ArrayList<AlbumOrderKey>()
        private var child: Group? = null
        private var lower = 0L
        private var upper = 0L

        fun add(key: AlbumOrderKey) {
            if ((child == null && pending.isEmpty()) || key.date < lower || key.date > upper) {
                flush()
                if (depth == 0) finishMonth()
                setBounds(key.date)
            }
            val activeChild = child
            when {
                activeChild != null -> activeChild.add(key)
                pending.size < target -> pending.add(key)
                depth == 5 -> {
                    flush()
                    pending.add(key)
                }
                else -> {
                    val split = Group(depth + 1)
                    child = split
                    pending.forEach(split::add)
                    pending.clear()
                    split.add(key)
                }
            }
        }

        fun flush() {
            child?.flush()
            child = null
            if (pending.isEmpty()) return
            append(AlbumBucket(pending.first(), pending.last(), pending.size))
            pending.clear()
        }

        private fun setBounds(date: Long) {
            val unit = when (depth) {
                0 -> Calendar.MONTH
                1 -> Calendar.DAY_OF_MONTH
                2 -> Calendar.HOUR_OF_DAY
                3 -> Calendar.MINUTE
                else -> Calendar.SECOND
            }
            calendar.timeInMillis = date
            if (depth == 0) calendar.set(Calendar.DAY_OF_MONTH, 1)
            if (depth < 2) calendar.set(Calendar.HOUR_OF_DAY, 0)
            if (depth < 3) calendar.set(Calendar.MINUTE, 0)
            if (depth < 4) calendar.set(Calendar.SECOND, 0)
            calendar.set(Calendar.MILLISECOND, 0)
            lower = calendar.timeInMillis.coerceAtMost(date)
            calendar.add(unit, 1)
            upper = if (calendar.timeInMillis > date) calendar.timeInMillis - 1 else Long.MAX_VALUE
        }
    }
}
