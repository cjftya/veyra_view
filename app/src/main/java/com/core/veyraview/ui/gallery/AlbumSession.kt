package com.core.veyraview.ui.gallery

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.core.veyraview.data.MediaAccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull

internal data class AlbumLoadKey(val access: MediaAccess, val refreshToken: Int, val retry: Int = 0)

/** Owns the paging job from folder selection until the album is closed. */
internal class AlbumSession {
    private data class Request(val key: AlbumLoadKey, val anchor: AlbumAnchor?)
    private data class Load(val key: AlbumLoadKey, val window: AlbumWindow)

    private val requests = MutableStateFlow<Request?>(null)
    private var load by mutableStateOf<Load?>(null)

    fun request(key: AlbumLoadKey, anchor: AlbumAnchor? = null) {
        if (requests.value?.key != key) requests.value = Request(key, anchor)
    }

    fun windowFor(key: AlbumLoadKey): AlbumWindow? = load?.takeIf { it.key == key }?.window

    suspend fun run(context: Context, folderId: String) {
        requests.filterNotNull().collectLatest { request ->
            val window = AlbumWindow()
            load = Load(request.key, window)
            window.run(context, request.key.access, folderId, request.anchor)
        }
    }
}
