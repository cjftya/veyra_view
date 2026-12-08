package com.core.veyraview.ui.viewer

import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.text.format.Formatter
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.core.veyraview.R
import com.core.veyraview.data.AlbumMedia
import com.core.veyraview.data.MediaDetails
import com.core.veyraview.data.MediaLocation
import com.core.veyraview.data.cachedMediaLocation
import com.core.veyraview.data.readMediaDetails
import com.core.veyraview.data.readMediaLocation
import com.core.veyraview.ui.formatVideoTime
import com.core.veyraview.ui.gallery.AlbumDateFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

@Composable
internal fun ViewerMediaInfo(
    media: AlbumMedia,
    photoLocationAllowed: Boolean,
    readyForMapPreview: Boolean,
    adjustments: ViewerAdjustmentState,
    onDrag: (Float) -> Unit,
    onDragStopped: (Float) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier,
) = key(media.cover) {
    val context = LocalContext.current
    val allowLocation = media.cover.isVideo || photoLocationAllowed
    val location by key(allowLocation) {
        produceState(if (allowLocation) cachedMediaLocation(media.cover) else null) {
            if (allowLocation) value = readMediaLocation(context, media.cover)
        }
    }
    val details by produceState(MediaDetails()) { value = readMediaDetails(context, media.cover) }
    val locale = Locale.getDefault()
    val formatter = remember(locale) { AlbumDateFormatter(locale) }
    val recency = media.cover.recency
    val captured = recency.takenAtMillis > 0L
    val date = recency.takenAtMillis.takeIf { captured }
        ?: TimeUnit.SECONDS.toMillis(recency.modifiedAt)
    val dateText = listOfNotNull(formatter.date(date), formatter.time(date)).joinToString(" · ")

    val scroll = rememberScrollState()
    val drag by rememberUpdatedState(onDrag)
    val settle by rememberUpdatedState(onDragStopped)
    val sheetScroll = remember(scroll) {
        object : NestedScrollConnection {
            private var draggedDown = 0f
            private var draggedSheet = false

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || (draggedDown == 0f && scroll.canScrollBackward)) {
                    return Offset.Zero
                }
                return moveSheet(available.y)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || scroll.canScrollBackward || available.y <= 0f) {
                    return Offset.Zero
                }
                return moveSheet(available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (!draggedSheet) return Velocity.Zero
                draggedSheet = false
                draggedDown = 0f
                settle(available.y)
                return Velocity(0f, available.y)
            }

            private fun moveSheet(delta: Float): Offset {
                val movement = delta.coerceAtLeast(-draggedDown)
                if (movement == 0f) return Offset.Zero
                draggedSheet = true
                draggedDown += movement
                drag(movement)
                return Offset(0f, movement)
            }
        }
    }
    val title = stringResource(R.string.viewer_info)
    Surface(
        modifier = modifier.semantics {
            paneTitle = title
            dismiss {
                onDismiss()
                true
            }
        },
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = Color(0xFF1D1B24),
        contentColor = Color(0xFFF2EDF8),
    ) {
        Column(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
        ) {
            Column(
                Modifier.fillMaxWidth()
                    .draggable(
                        state = rememberDraggableState(onDrag),
                        orientation = Orientation.Vertical,
                        onDragStopped = { onDragStopped(it) },
                    ),
            ) {
                Box(Modifier.fillMaxWidth().height(28.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(36.dp, 4.dp).background(Color(0xFF8F849F), RoundedCornerShape(2.dp)))
                }
                Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            }
            Column(
                Modifier.fillMaxWidth().weight(1f).nestedScroll(sheetScroll).verticalScroll(scroll)
                    .padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (dateText.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(stringResource(if (captured) R.string.viewer_info_captured else R.string.viewer_info_modified),
                            style = MaterialTheme.typography.labelMedium)
                        Text(dateText, style = MaterialTheme.typography.titleMedium)
                    }
                }
                location?.let { ViewerLocationCard(it, readyForMapPreview) }
                val format = media.mimeType?.substringAfter('/')?.uppercase(Locale.ROOT)
                val summary = listOfNotNull(
                    details.dimensions?.let { (width, height) -> "$width × $height" },
                    format,
                    details.bytes?.let { Formatter.formatFileSize(context, it) },
                    details.durationMs?.let(::formatVideoTime),
                )
                Column(
                    Modifier.fillMaxWidth().background(Color(0xFF292633), RoundedCornerShape(16.dp)).padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(media.name.ifBlank { stringResource(R.string.viewer_info_file) }, style = MaterialTheme.typography.titleMedium)
                    if (summary.isNotEmpty()) Text(summary.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                    details.relativePath?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    details.cameraModel?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    val exposure = listOfNotNull(
                        details.aperture?.let { "ƒ/$it" },
                        details.exposure?.let { stringResource(R.string.viewer_info_exposure, it) },
                        details.iso?.let { "ISO $it" },
                    )
                    if (exposure.isNotEmpty()) Text(exposure.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                }
                if (!adjustments.original && (adjustments.automatic || adjustments.manual != ViewerAdjustments.Original)) {
                    Text(stringResource(R.string.viewer_adjust), style = MaterialTheme.typography.titleMedium)
                    if (adjustments.automatic) Text(stringResource(R.string.viewer_adjust_auto))
                    if (adjustments.manual != ViewerAdjustments.Original) {
                        val manual = adjustments.manual
                        val values = listOf(
                            stringResource(R.string.viewer_adjust_brightness) to manual.brightness,
                            stringResource(R.string.viewer_adjust_contrast) to manual.contrast,
                            stringResource(R.string.viewer_adjust_gamma) to manual.gamma,
                        )
                        Text(values.joinToString(" · ") { (label, value) ->
                            String.format(locale, "%s %.2f", label, value)
                        }, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

@Composable
private fun ViewerLocationCard(location: MediaLocation, readyForMapPreview: Boolean) = key(location) {
    val context = LocalContext.current
    val linkHandler = LocalUriHandler.current
    var loadPreview by remember { mutableStateOf(readyForMapPreview) }
    LaunchedEffect(readyForMapPreview) {
        if (readyForMapPreview) loadPreview = true
    }
    var loading by remember { mutableStateOf(true) }
    val map by produceState<Bitmap?>(null, loadPreview) {
        if (!loadPreview) return@produceState
        try {
            value = loadViewerLocationMap(context, location)
        } finally {
            loading = false
        }
    }
    Column(Modifier.fillMaxWidth().background(Color(0xFF292633), RoundedCornerShape(16.dp)).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(painterResource(R.drawable.ic_media_location), null, Modifier.size(24.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.viewer_info_location), style = MaterialTheme.typography.titleMedium)
                Text(String.format(Locale.ROOT, "%.5f, %.5f", location.latitude, location.longitude),
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
        val preview = map
        if (preview != null) {
            Image(
                preview.asImageBitmap(),
                stringResource(R.string.viewer_info_map_preview),
                Modifier.fillMaxWidth().aspectRatio(320f / 144f).clip(RoundedCornerShape(10.dp)),
            )
            TextButton(onClick = {
                try {
                    linkHandler.openUri("https://www.openstreetmap.org/copyright")
                } catch (_: IllegalArgumentException) {
                    Toast.makeText(context, R.string.viewer_info_map_unavailable, Toast.LENGTH_SHORT).show()
                }
            }) {
                Text("© OpenStreetMap contributors", style = MaterialTheme.typography.labelSmall)
            }
        } else if (loading) {
            Box(
                Modifier.fillMaxWidth().aspectRatio(320f / 144f)
                    .background(Color(0xFF211E29), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(Modifier.size(24.dp))
            }
        } else {
            Text(stringResource(R.string.viewer_info_map_unavailable), style = MaterialTheme.typography.bodyMedium)
        }
        TextButton(
            onClick = {
                try {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${location.coordinates}")))
                } catch (_: ActivityNotFoundException) {
                    try {
                        linkHandler.openUri("https://www.openstreetmap.org/?mlat=${location.latitude}&mlon=${location.longitude}#map=16/${location.latitude}/${location.longitude}")
                    } catch (_: IllegalArgumentException) {
                        Toast.makeText(context, R.string.viewer_info_map_unavailable, Toast.LENGTH_SHORT).show()
                    }
                }
            },
            modifier = Modifier.align(Alignment.End),
        ) {
            Text(stringResource(R.string.viewer_info_open_map))
        }
    }
}
