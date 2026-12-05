package com.core.veyraview.ui.viewer

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Shader
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import kotlin.math.roundToInt

@Composable
@RequiresApi(33)
internal fun DirectViewerBitmap(bitmap: Bitmap, name: String, adjustment: ViewerAdjustment) {
    val renderer = remember(bitmap) { ViewerBitmapRenderer(bitmap) }
    val paint = remember(renderer, adjustment) { renderer.paint(adjustment) }
    Canvas(Modifier.fillMaxSize().semantics {
        contentDescription = name
        role = Role.Image
    }) {
        drawIntoCanvas { renderer.draw(it.nativeCanvas, size, paint) }
    }
}

@RequiresApi(33)
internal class ViewerBitmapRenderer(private val bitmap: Bitmap) {
    private val source = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
    }
    private val original = Paint().apply { shader = source }
    private val adjustments = mutableMapOf<AdjustmentShaderKind, AdjustmentRenderer>()

    fun paint(values: ViewerAdjustment, region: Rect? = null): Paint {
        if (!values.hasEffect()) return if (region == null) original else Paint(original)
        val kind = adjustmentShaderKind(hdr = false, auto = values.auto)
        val renderer = adjustments.getOrPut(kind) { AdjustmentRenderer(kind).apply { setBitmapSource(source) } }
        // Each uniform update yields a new Paint so Compose records a new draw command.
        return Paint().apply { shader = renderer.bitmapShader(values, bitmap.width, bitmap.height, region) }
    }

    fun draw(canvas: AndroidCanvas, bounds: Size, paint: Paint) {
        if (bounds.isEmpty()) return
        val fit = viewerFit(bounds, bitmap.width.toFloat() / bitmap.height)
        val save = canvas.save()
        // The display-list transform supplies zoom and pan. Both the source and the local tone
        // map therefore use bitmap pixel coordinates, including when only a crop is visible.
        canvas.translate(
            ((bounds.width - fit.width) / 2).roundToInt().toFloat(),
            ((bounds.height - fit.height) / 2).roundToInt().toFloat(),
        )
        canvas.scale(fit.width / bitmap.width, fit.height / bitmap.height)
        canvas.drawRect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(), paint)
        canvas.restoreToCount(save)
    }
}

@Composable
@RequiresApi(33)
internal fun SmartLensOverlay(result: SmartLensResult, adjustment: ViewerAdjustment?) {
    val bitmap = result.bitmap
    val region = result.bounds
    val renderer = remember(bitmap) { ViewerBitmapRenderer(bitmap) }
    val paint = remember(renderer, adjustment, region) {
        renderer.paint(adjustment ?: ViewerAdjustment(ViewerAdjustments.Original), region)
    }
    val opacity = remember(bitmap) { androidx.compose.animation.core.Animatable(0f) }
    androidx.compose.runtime.LaunchedEffect(bitmap) { opacity.animateTo(1f, tween(140)) }
    Canvas(Modifier.fillMaxSize()) {
        drawIntoCanvas {
            val canvas = it.nativeCanvas
            val save = canvas.save()
            canvas.translate(region.left * size.width, region.top * size.height)
            canvas.scale(region.width * size.width / bitmap.width, region.height * size.height / bitmap.height)
            paint.alpha = (opacity.value * 255).roundToInt()
            canvas.drawRect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(), paint)
            canvas.restoreToCount(save)
        }
    }
}