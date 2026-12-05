package com.core.veyraview.ui.gallery

import android.util.Size
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.core.veyraview.R
import com.core.veyraview.data.FolderCover
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

private val FastScrollThumbSize = 14.dp
private val FastScrollPreviewSize = 64.dp
private val TrackInset = 12.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AlbumFastScrollBar(
    value: Float,
    visible: Boolean,
    enabled: Boolean,
    previewAt: (Float) -> FolderCover?,
    onTouchChange: (Boolean) -> Unit,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(R.string.album_fast_scroll)
    val latestOnTouchChange by rememberUpdatedState(onTouchChange)
    var isTouching by remember { mutableStateOf(false) }
    var previewTouch by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(isTouching) {
        if (!isTouching) {
            delay(220L)
            previewTouch = null
        }
    }
    BoxWithConstraints(modifier.widthIn(max = 440.dp).fillMaxWidth().height(48.dp)) {
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(tween(AlbumScrollOverlayFadeInMillis)),
            exit = fadeOut(tween(AlbumScrollOverlayFadeOutMillis)),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier.align(Alignment.Center).fillMaxWidth().height(24.dp)
                        .shadow(3.dp, CircleShape)
                        .background(Color(0xFF292A34), CircleShape)
                        .border(1.dp, Color.White.copy(alpha = 0.10f), CircleShape),
                )
                Slider(
                    value = value,
                    onValueChange = onValueChange,
                    onValueChangeFinished = onValueChangeFinished,
                    enabled = enabled,
                    modifier = Modifier.fillMaxSize().padding(horizontal = TrackInset)
                        .semantics { contentDescription = label }
                        .pointerInput(enabled) {
                            if (enabled) {
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                                    val inset = TrackInset.toPx()
                                    isTouching = true
                                    latestOnTouchChange(true)
                                    previewTouch = down.position.x + inset
                                    try {
                                        while (true) {
                                            val event = awaitPointerEvent(PointerEventPass.Initial)
                                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                            previewTouch = change.position.x + inset
                                            if (!change.pressed) break
                                        }
                                    } finally {
                                        isTouching = false
                                        latestOnTouchChange(false)
                                    }
                                }
                            }
                        },
                    thumb = {
                        Box(
                            Modifier.size(FastScrollThumbSize).shadow(2.dp, CircleShape)
                                .background(Color(0xFFF4F0FF), CircleShape),
                        )
                    },
                    track = { state -> FastScrollTrack(state.value) },
                )
            }
        }
        val touch = previewTouch
        if (enabled && touch != null) {
            val diameter = with(LocalDensity.current) { FastScrollPreviewSize.roundToPx() }
            val gap = with(LocalDensity.current) { 4.dp.roundToPx() }
            val x = (touch.roundToInt() - diameter / 2).coerceIn(0, (constraints.maxWidth - diameter).coerceAtLeast(0))
            FastScrollThumbnail(
                cover = if (isTouching) null else previewAt(value),
                modifier = Modifier.absoluteOffset { IntOffset(x, -diameter - gap) },
            )
        }
    }
}

@Composable
private fun FastScrollTrack(value: Float) {
    Canvas(Modifier.fillMaxWidth().height(8.dp)) {
        val y = center.y
        val start = if (layoutDirection == LayoutDirection.Ltr) 0f else size.width
        val end = size.width - start
        val fraction = value.coerceIn(0f, 1f)
        val progress = start + (end - start) * fraction
        drawLine(Color.White.copy(alpha = 0.14f), Offset(start, y), Offset(end, y), 4.dp.toPx(), StrokeCap.Round)
        for (step in 1..7) {
            val marker = step / 8f
            if (marker > fraction) {
                val x = start + (end - start) * marker
                drawCircle(Color.White.copy(alpha = 0.28f), 1.dp.toPx(), Offset(x, y))
            }
        }
        if (progress != start) {
            val colors = if (layoutDirection == LayoutDirection.Ltr) {
                listOf(Color(0xFF65DBFA), Color(0xFFB58CF7))
            } else {
                listOf(Color(0xFFB58CF7), Color(0xFF65DBFA))
            }
            drawLine(
                Brush.horizontalGradient(colors, startX = 0f, endX = size.width),
                Offset(start, y), Offset(progress, y), 4.dp.toPx(), StrokeCap.Round,
            )
        }
    }
}

@Composable
private fun FastScrollThumbnail(cover: FolderCover?, modifier: Modifier) {
    val edge = with(LocalDensity.current) { FastScrollPreviewSize.roundToPx() }
    val preview = if (cover != null) rememberGalleryThumbnail(cover, Size(edge, edge)) else null

    Box(
        modifier.size(FastScrollPreviewSize).shadow(8.dp, CircleShape)
            .border(2.dp, Color(0xFFDAD2F8), CircleShape)
            .clip(CircleShape).background(Color(0xFF393940)),
        contentAlignment = Alignment.Center,
    ) {
        if (preview != null) {
            Image(
                bitmap = preview.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            Box(Modifier.size(5.dp).background(Color.White.copy(alpha = 0.42f), CircleShape))
        }
    }
}
