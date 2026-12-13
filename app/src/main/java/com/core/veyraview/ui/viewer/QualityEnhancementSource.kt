package com.core.veyraview.ui.viewer

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Canvas
import android.graphics.ColorSpace
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.annotation.RequiresApi
import androidx.compose.ui.unit.IntRect
import androidx.exifinterface.media.ExifInterface
import java.io.IOException
import kotlin.math.ceil
import kotlin.math.floor

@RequiresApi(33)
internal interface QualityEnhancementSource : AutoCloseable {
    val width: Int
    val height: Int
    fun read(region: IntRect, sample: Int, canvas: Canvas, destination: RectF)
}

@RequiresApi(33)
internal class QualityEnhancementFrame(private val bitmap: Bitmap) : QualityEnhancementSource {
    private var ownsBitmap = false
    override val width = bitmap.width
    override val height = bitmap.height

    override fun read(region: IntRect, sample: Int, canvas: Canvas, destination: RectF) {
        canvas.drawBitmap(bitmap, region.androidRect(), destination, QualityEnhancementFilter)
    }

    override fun close() {
        if (ownsBitmap) bitmap.recycle()
    }

    companion object {
        fun owning(bitmap: Bitmap): QualityEnhancementFrame = QualityEnhancementFrame(bitmap).apply { ownsBitmap = true }
    }
}

@RequiresApi(33)
internal fun openQualityEnhancementStill(resolver: ContentResolver, uri: Uri, mime: String?): QualityEnhancementSource {
    if (mime == "image/jpeg" || mime == "image/png" || mime == "image/webp") {
        try {
            return QualityEnhancementPhoto.open(resolver, uri)
        } catch (_: IOException) {
            // Some providers do not expose a seekable file descriptor.
        } catch (_: IllegalArgumentException) {
            // Fall back to the platform image decoder for this container.
        }
    }
    return QualityEnhancementFrame.owning(decodeQualityEnhancementFallback(resolver, uri))
}

@RequiresApi(33)
internal class QualityEnhancementPhoto private constructor(
    private val descriptor: ParcelFileDescriptor,
    private val decoder: BitmapRegionDecoder,
    private val rawToOriented: Matrix,
    private val orientedToRaw: Matrix,
    override val width: Int,
    override val height: Int,
) : QualityEnhancementSource {

    override fun read(region: IntRect, sample: Int, canvas: Canvas, destination: RectF) {
        val raw = RectF(region.androidRect()).apply { orientedToRaw.mapRect(this) }
        val bounds = Rect(
            floor(raw.left).toInt().coerceIn(0, decoder.width - 1),
            floor(raw.top).toInt().coerceIn(0, decoder.height - 1),
            ceil(raw.right).toInt().coerceIn(1, decoder.width),
            ceil(raw.bottom).toInt().coerceIn(1, decoder.height),
        )
        val options = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
        }
        val bitmap = checkNotNull(decoder.decodeRegion(bounds, options))
        try {
            val mark = canvas.save()
            canvas.clipRect(destination)
            canvas.translate(destination.left, destination.top)
            canvas.scale(destination.width() / region.width, destination.height() / region.height)
            canvas.translate(-region.left.toFloat(), -region.top.toFloat())
            canvas.concat(rawToOriented)
            canvas.drawBitmap(bitmap, null, RectF(bounds), QualityEnhancementFilter)
            canvas.restoreToCount(mark)
        } finally {
            bitmap.recycle()
        }
    }

    override fun close() {
        try {
            decoder.recycle()
        } finally {
            descriptor.close()
        }
    }

    companion object {
        fun open(resolver: ContentResolver, uri: Uri): QualityEnhancementPhoto {
            val exif = (resolver.openInputStream(uri) ?: throw IOException("Cannot read image metadata"))
                .use(::ExifInterface)
            val descriptor = resolver.openFileDescriptor(uri, "r") ?: throw IOException("Cannot open photo")
            var decoder: BitmapRegionDecoder? = null
            try {
                val photo = BitmapRegionDecoder.newInstance(descriptor) ?: throw IOException("Cannot decode photo regions")
                decoder = photo
                val transform = Matrix().apply {
                    if (exif.isFlipped) postScale(-1f, 1f)
                    postRotate(exif.rotationDegrees.toFloat())
                }
                val oriented = RectF(0f, 0f, photo.width.toFloat(), photo.height.toFloat())
                transform.mapRect(oriented)
                transform.postTranslate(-oriented.left, -oriented.top)
                val inverse = Matrix()
                check(transform.invert(inverse))
                return QualityEnhancementPhoto(descriptor, photo, transform, inverse, oriented.width().toInt(), oriented.height().toInt())
            } catch (failure: Throwable) {
                decoder?.recycle()
                descriptor.close()
                throw failure
            }
        }
    }
}

internal val QualityEnhancementFilter = Paint(Paint.FILTER_BITMAP_FLAG)

internal fun IntRect.androidRect() = Rect(left, top, right, bottom)
