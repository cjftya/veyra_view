package com.core.veyraview.ui.viewer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.http.HttpResponseCache
import com.core.veyraview.data.MediaLocation
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.tan
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val MapZoom = 14
private const val TileSize = 256
private const val MapWidth = 320
private const val MapHeight = 144

internal suspend fun loadViewerLocationMap(context: Context, location: MediaLocation): Bitmap? =
    withContext(Dispatchers.IO) {
        if (location.latitude !in -85.05112878..85.05112878) return@withContext null
        try {
            ensureMapCache(context)
            val tiles = 1 shl MapZoom
            val worldSize = tiles * TileSize
            val radians = location.latitude * PI / 180
            val x = (location.longitude + 180) / 360 * worldSize
            val y = (1 - ln(tan(radians) + 1 / cos(radians)) / PI) / 2 * worldSize
            val left = (x - MapWidth / 2).roundToInt()
            val top = (y - MapHeight / 2).roundToInt().coerceIn(0, worldSize - MapHeight)
            val image = Bitmap.createBitmap(MapWidth, MapHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(image)
            for (row in Math.floorDiv(top, TileSize)..Math.floorDiv(top + MapHeight - 1, TileSize)) {
                for (column in Math.floorDiv(left, TileSize)..Math.floorDiv(left + MapWidth - 1, TileSize)) {
                    ensureActive()
                    val tile = loadMapTile(Math.floorMod(column, tiles), row) ?: return@withContext null
                    canvas.drawBitmap(tile, (column * TileSize - left).toFloat(), (row * TileSize - top).toFloat(), null)
                }
            }
            val pin = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            pin.color = android.graphics.Color.WHITE
            canvas.drawCircle((x - left).toFloat(), (y - top).toFloat().coerceIn(0f, MapHeight.toFloat()), 8f, pin)
            pin.color = 0xFF6048CA.toInt()
            canvas.drawCircle((x - left).toFloat(), (y - top).toFloat().coerceIn(0f, MapHeight.toFloat()), 5f, pin)
            image
        } catch (_: IOException) {
            null
        }
    }

@Synchronized
private fun ensureMapCache(context: Context) {
    if (HttpResponseCache.getInstalled() == null) {
        HttpResponseCache.install(File(context.cacheDir, "location-map-tiles"), 10L * 1024 * 1024)
    }
}

private fun loadMapTile(x: Int, y: Int): Bitmap? {
    val connection = URL("https://tile.openstreetmap.org/$MapZoom/$x/$y.png").openConnection() as HttpURLConnection
    return try {
        connection.connectTimeout = 4000
        connection.readTimeout = 4000
        connection.setRequestProperty("User-Agent", "VeyraView (+https://github.com/cjftya/veyra_view)")
        connection.inputStream.use(BitmapFactory::decodeStream)
    } finally {
        connection.disconnect()
    }
}
