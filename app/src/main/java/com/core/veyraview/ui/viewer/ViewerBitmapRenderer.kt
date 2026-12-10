package com.core.veyraview.ui.viewer

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import android.graphics.Shader
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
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
internal fun DirectViewerBitmap(
    bitmap: Bitmap,
    name: String,
    adjustment: ViewerAdjustment,
    onSpatialFailure: (Throwable) -> Unit = {},
    hdrPhoto: HdrPhotoSource? = null,
) {
    val renderer = remember(bitmap, hdrPhoto) { ViewerBitmapRenderer(bitmap, hdrPhoto) }
    val attempt = remember(renderer, adjustment) {
        adjustmentRenderAttempt(adjustment.auto?.spatial != null || hdrPhoto != null) { renderer.paint(adjustment) }
    }
    attempt.exceptionOrNull()?.let { error -> SideEffect { onSpatialFailure(error) } }
    val paint = attempt.getOrElse {
        if (hdrPhoto != null) renderer.original else renderer.paint(adjustment.copy(auto = null))
    }
    Canvas(Modifier.fillMaxSize().semantics {
        contentDescription = name
        role = Role.Image
    }) {
        drawIntoCanvas { renderer.draw(it.nativeCanvas, size, paint) }
    }
}

@RequiresApi(33)
internal class ViewerBitmapRenderer(
    private val bitmap: Bitmap,
    private val hdrPhoto: HdrPhotoSource? = null,
) {
    private val source = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
        setFilterMode(BitmapShader.FILTER_MODE_LINEAR)
    }
    val original = Paint().apply { shader = source }
    private var adjustmentKind: AdjustmentShaderKind? = null
    private var adjustmentRenderer: AdjustmentRenderer? = null

    fun paint(values: ViewerAdjustment): Paint {
        if (!values.hasEffect()) {
            adjustmentRenderer = null
            adjustmentKind = null
            return original
        }
        val kind = adjustmentShaderKind(hdr = false, auto = values.auto)
        val renderer = adjustmentRenderer?.takeIf { adjustmentKind == kind }
            ?: AdjustmentRenderer(kind, hdrPhoto).apply { setBitmapSource(source) }.also {
                adjustmentKind = kind
                adjustmentRenderer = it
            }
        // Each uniform update yields a new Paint so Compose records a new draw command.
        return Paint().apply { shader = renderer.bitmapShader(values, bitmap.width, bitmap.height) }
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
