package com.core.veyraview.ui.gallery

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import com.core.veyraview.BuildConfig
import com.core.veyraview.data.AlbumChanged
import com.core.veyraview.data.AlbumMedia
import com.core.veyraview.data.AlbumPage
import com.core.veyraview.data.AlbumPageSize
import com.core.veyraview.data.AlbumRankIndex
import com.core.veyraview.data.AlbumRepository
import com.core.veyraview.data.MediaAccess
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MaxAlbumPages = 3

internal data class AlbumAnchor(val rank: Int, val uri: String?)

internal data class AlbumWindowState(
    val token: Int? = null,
    val count: Int? = null,
    val index: AlbumRankIndex? = null,
    val pages: Map<Int, AlbumPage> = emptyMap(),
    val ready: Boolean = false,
    val error: Boolean = false,
    val restoredRank: Int? = null,
)

internal class AlbumWindow {
    var state by mutableStateOf(AlbumWindowState())
        private set

    private data class Demand(val page: Int, val adjacent: Int?)
    private val demands = MutableStateFlow<Demand?>(null)

    fun item(rank: Int): AlbumMedia? = state.pages[rank / AlbumPageSize * AlbumPageSize]?.get(rank)

    fun pause() {
        demands.value = null
    }

    fun request(rank: Int, direction: Int, first: Int = rank, last: Int = rank, viewer: Boolean = false) {
        val count = state.count ?: return
        if (count == 0) return
        val center = rank.coerceIn(0, count - 1)
        val page = center / AlbumPageSize
        val local = center % AlbumPageSize
        val adjacent = when {
            last / AlbumPageSize > page -> page + 1
            first / AlbumPageSize < page -> page - 1
            direction > 0 && local >= AlbumPageSize / 2 -> page + 1
            direction < 0 && local < AlbumPageSize / 2 -> page - 1
            viewer && local >= AlbumPageSize - 2 -> page + 1
            viewer && local <= 1 -> page - 1
            else -> null
        }?.takeIf { it >= 0 && it <= (count - 1) / AlbumPageSize }
        val start = page * AlbumPageSize
        val next = adjacent?.times(AlbumPageSize) ?: demands.value?.takeIf { it.page == start }?.adjacent
        demands.value = Demand(start, next)
    }

    suspend fun run(context: Context, access: MediaAccess, folderId: String, token: Int, anchor: AlbumAnchor?) {
        pause()
        state = AlbumWindowState(token = token)
        if (!access.canRead) {
            state = state.copy(count = 0, ready = true)
            return
        }
        var inconsistentReads = 0
        var retryDelay = 250L
        while (true) {
            val repository = AlbumRepository(context.applicationContext, access, folderId)
            try {
                load(repository, anchor)
                return
            } catch (error: CancellationException) {
                throw error
            } catch (error: AlbumChanged) {
                state = AlbumWindowState(token = token)
                if (error.generationChanged) inconsistentReads = 0 else inconsistentReads++
                if (inconsistentReads >= 3) {
                    state = state.copy(error = true)
                    return
                }
            } catch (error: Exception) {
                Log.w("VeyraAlbum", "Unable to read album", error)
                state = AlbumWindowState(token = token, error = true)
                return
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { repository.close() }
            }
            delay(retryDelay)
            retryDelay = (retryDelay * 2).coerceAtMost(2_000)
        }
    }

    private suspend fun load(repository: AlbumRepository, anchor: AlbumAnchor?) = coroutineScope {
        val started = SystemClock.elapsedRealtime()
        val count = repository.count()
        state = state.copy(count = count)
        if (count == 0) {
            state = state.copy(ready = true)
            return@coroutineScope
        }
        repository.prepareDates()
        val smallPage = if (count <= AlbumPageSize) repository.page(0, count, null) else null
        val needsRank = anchor?.uri != null || (anchor?.rank ?: 0) >= AlbumPageSize
        val index = if (smallPage == null && needsRank) repository.buildIndex(count) else null
        val restored = anchor?.let {
            val rank = index?.let { index -> it.uri?.let { uri -> repository.rankOf(uri.toUri(), index) } }
                ?: smallPage?.items?.indexOfFirst { item -> item.cover.uri.toString() == it.uri }?.takeIf { rank -> rank >= 0 }
            rank ?: it.rank.coerceIn(0, count - 1)
        }
        val start = (restored ?: 0) / AlbumPageSize * AlbumPageSize
        val initial = smallPage ?: repository.page(start, count, index)
        state = state.copy(index = index, pages = mapOf(start to initial), restoredRank = restored, ready = true)
        if (BuildConfig.DEBUG) Log.d("VeyraAlbum", "window_ready_ms=${SystemClock.elapsedRealtime() - started} value=$start")

        val ranks = MutableStateFlow(index)
        if (index == null && count > AlbumPageSize) {
            launch {
                val built = repository.buildIndex(count)
                state = state.copy(index = built)
                ranks.value = built
            }
        }
        combine(demands, ranks, ::Pair).collectLatest { (demand, rankIndex) ->
            demand ?: return@collectLatest
            fill(repository, count, demand, rankIndex)
        }
    }

    private suspend fun fill(repository: AlbumRepository, count: Int, demand: Demand, index: AlbumRankIndex?) {
        val pages = state.pages.toMutableMap()
        val requested = listOfNotNull(demand.page, demand.adjacent)
        for (start in requested) {
            if (start in pages) continue
            val left = pages[start - AlbumPageSize]?.items?.lastOrNull()
            val right = pages[start + AlbumPageSize]?.items?.firstOrNull()
            if (index == null && left == null && right == null && start != 0) {
                // Keep the logical position and wait for the rank index. Never scan a large OFFSET.
                continue
            }
            val page = repository.page(start, count, index, before = left, after = right.takeIf { left == null })
            currentCoroutineContext().ensureActive()
            if (demands.value != demand) return
            pages[start] = page
            publish(pages, demand.page)
        }
        if (demand.page in pages) publish(pages, demand.page)
    }

    private fun publish(pages: MutableMap<Int, AlbumPage>, center: Int) {
        val retained = pages.keys.filter { abs(it.toLong() - center) <= AlbumPageSize }
            .sortedBy { abs(it.toLong() - center) }.take(MaxAlbumPages)
        pages.keys.retainAll(retained.toSet())
        if (pages != state.pages) state = state.copy(pages = pages.toMap())
    }
}
