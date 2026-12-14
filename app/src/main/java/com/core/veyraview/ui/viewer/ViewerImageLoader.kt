package com.core.veyraview.ui.viewer

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.exifinterface.media.ExifInterface
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val viewerDecodeDispatcher = Dispatchers.IO.limitedParallelism(1)

internal suspend fun decodeViewerImage(resolver: ContentResolver, uri: Uri): Drawable? =
    withContext(viewerDecodeDispatcher) {
        try {
            val pixelBudget = (Runtime.getRuntime().maxMemory() / 16).coerceIn(1_000_000, 16_000_000)
            if (Build.VERSION.SDK_INT >= 28) {
                decodeOriginal(resolver, uri, pixelBudget)
            } else {
                decodeLegacy(resolver, uri, pixelBudget)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }

@RequiresApi(28)
private fun decodeOriginal(resolver: ContentResolver, uri: Uri, pixelBudget: Long): Drawable =
    ImageDecoder.decodeDrawable(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        val (width, height) = viewerDecodeSize(
            info.size.width, info.size.height, if (info.isAnimated) minOf(pixelBudget, 4_000_000) else pixelBudget,
        )
        if (width != info.size.width || height != info.size.height) decoder.setTargetSize(width, height)
    }

@RequiresApi(28)
internal fun decodeQualityEnhancementFallback(resolver: ContentResolver, uri: Uri): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri)) { decoder, info, _ ->
        val (width, height) = viewerDecodeSize(info.size.width, info.size.height, 1_048_576)
        decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE)
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        decoder.setTargetSize(width, height)
    }

private fun decodeLegacy(resolver: ContentResolver, uri: Uri, pixelBudget: Long): Drawable? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    val width = options.outWidth
    val height = options.outHeight
    if (width <= 0 || height <= 0) return null

    val target = viewerDecodeSize(width, height, pixelBudget)
    var sample = 1
    while (width / sample > target.width || height / sample > target.height) sample *= 2
    options.inJustDecodeBounds = false
    options.inSampleSize = sample
    val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return null
    val exif = try {
        resolver.openInputStream(uri)?.use(::ExifInterface)
    } catch (_: IOException) {
        null
    }
    val rotation = exif?.rotationDegrees ?: 0
    val flip = exif?.isFlipped == true
    if (rotation == 0 && !flip) return BitmapDrawable(null, bitmap)

    val matrix = Matrix().apply {
        if (flip) postScale(-1f, 1f)
        postRotate(rotation.toFloat())
    }
    val oriented = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    if (oriented !== bitmap) bitmap.recycle()
    return BitmapDrawable(null, oriented)
}
