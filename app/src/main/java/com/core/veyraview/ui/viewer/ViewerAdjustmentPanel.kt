package com.core.veyraview.ui.viewer

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.core.veyraview.R
import com.core.veyraview.ui.MotionIconButton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import kotlin.math.abs
import kotlin.math.floor

private val PanelColor = Color(0xFF18171E)
private val PanelText = Color(0xFFF7F5FC)
private val SecondaryText = Color(0xFFCDC9D7)
private val Accent = Color(0xFFC4B5FD)
private val Selection = Color(0xFF39314F)
private val Track = Color(0xFF827B91)

@Composable
internal fun ViewerAdjustButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    expanded: Boolean = false,
) {
    val label = stringResource(if (expanded) R.string.viewer_adjust_close else R.string.viewer_adjust)
    MotionIconButton(onClick, modifier.semantics { contentDescription = label }) {
        Image(painterResource(R.drawable.ic_viewer_adjust), contentDescription = null, Modifier.size(24.dp))
    }
}

private enum class AdjustmentControl(
    @get:StringRes val label: Int,
    val range: ClosedFloatingPointRange<Float>? = null,
    val neutral: Float = 0f,
) {
    Brightness(R.string.viewer_adjust_brightness, -0.5f..0.5f, 0f),
    Contrast(R.string.viewer_adjust_contrast, 0.5f..2f, 1f),
    Gamma(R.string.viewer_adjust_gamma, 0.5f..2.5f, 1f),
    Shadows(R.string.viewer_adjust_shadows, -1f..1f, 0f),
    Highlights(R.string.viewer_adjust_highlights, -1f..1f, 0f),
    Noise(R.string.viewer_noise_reduction);

    fun value(state: ViewerAdjustmentState): Float = when (this) {
        Brightness -> state.manual.brightness
        Contrast -> state.manual.contrast
        Gamma -> state.manual.gamma
        Shadows -> state.manual.shadows
        Highlights -> state.manual.highlights
        Noise -> error("Image quality has no dial")
    }

    fun update(state: ViewerAdjustmentState, value: Float) {
        val manual = state.manual
        when (this) {
            Brightness -> state.change(manual.copy(brightness = value))
            Contrast -> state.change(manual.copy(contrast = value))
            Gamma -> state.change(manual.copy(gamma = value))
            Shadows -> state.change(manual.copy(shadows = value))
            Highlights -> state.change(manual.copy(highlights = value))
            Noise -> error("Image quality has no dial")
        }
    }
}

@Composable
internal fun ViewerAdjustmentPanel(
    state: ViewerAdjustmentState,
    automaticResult: Result<EnhancementResult>?,
    loadingModel: Boolean,
    video: Boolean,
    compatibleColor: Boolean,
    noise: NoiseReductionUi?,
    onClose: () -> Unit,
    onAdjusting: (Boolean) -> Unit,
    onCompare: (Boolean) -> Unit,
) {
    var selected by remember { mutableStateOf(AdjustmentControl.Brightness) }
    var showModelDownload by remember(state.algorithm) { mutableStateOf(false) }
    val algorithmUnavailable = state.algorithm.unavailable(video, compatibleColor)
    val missingModel = state.automatic && algorithmUnavailable == null &&
        automaticResult?.exceptionOrNull() is SpatialModelMissing
    val analyzing = state.automatic && algorithmUnavailable == null && automaticResult == null
    val progressLabel = if (loadingModel) R.string.viewer_adjust_loading_model else R.string.viewer_adjust_analyzing
    val autoMessage = when {
        state.automatic && algorithmUnavailable != null -> algorithmUnavailable
        loadingModel && analyzing -> progressLabel
        state.automatic -> when (automaticResult?.exceptionOrNull()) {
            is SpatialModelMissing -> R.string.viewer_adjust_local_model_required
            is SpatialVideoConstrained -> R.string.viewer_adjust_spatial_video_constrained
            null -> null
            else -> R.string.viewer_adjust_auto_error
        }
        else -> null
    }
    val noiseStatus = noise?.control?.status
    val working = noiseStatus?.isWorking() == true
    val noiseMessage = when (noiseStatus) {
        SmartLensStatus.Preparing -> stringResource(R.string.viewer_sr_prepare)
        SmartLensStatus.Loading -> stringResource(R.string.viewer_sr_load)
        is SmartLensStatus.Running -> stringResource(R.string.viewer_sr_tiles, noiseStatus.done, noiseStatus.total)
        SmartLensStatus.Compositing -> stringResource(R.string.viewer_sr_compose)
        SmartLensStatus.Completed -> stringResource(R.string.viewer_noise_applied)
        SmartLensStatus.Failed -> stringResource(R.string.viewer_sr_failed)
        SmartLensStatus.Constrained -> stringResource(R.string.viewer_sr_resources)
        else -> noise?.unavailable?.let { stringResource(it) }
    }
    val latestAdjusting by rememberUpdatedState(onAdjusting)
    val latestCompare by rememberUpdatedState(onCompare)
    DisposableEffect(Unit) {
        onDispose {
            latestAdjusting(false)
            latestCompare(false)
        }
    }
    Box(
        Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth().pointerInput(Unit) { detectTapGestures {} },
            shape = RoundedCornerShape(22.dp),
            color = PanelColor,
            contentColor = PanelText,
        ) {
            Column(Modifier.padding(horizontal = 8.dp, vertical = 3.dp)) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AutoControl(state, video, compatibleColor, progressLabel.takeIf { analyzing })
                    AdjustmentControl.entries.forEach { option ->
                        val isSelected = option == selected
                        Row(
                            Modifier.clip(CircleShape)
                                .background(if (isSelected) Selection else Color.Transparent)
                                .selectable(isSelected, role = Role.Tab) { selected = option }
                                .sizeIn(minHeight = 48.dp)
                                .padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val color = if (isSelected) Accent else SecondaryText
                            AdjustmentIcon(option, color)
                            Text(stringResource(option.label), color = color, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(52.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val control = noise?.control
                    if (selected == AdjustmentControl.Noise) {
                        Box(Modifier.weight(1f)) {
                            TextButton(
                                onClick = { control?.start() },
                                enabled = control != null && noise.unavailable == null && !working,
                            ) {
                                val label = if (control?.result != null) R.string.viewer_sr_restart else R.string.viewer_sr_start
                                Text(stringResource(label), maxLines = 1)
                            }
                        }
                    } else {
                        AdjustmentDial(
                            selected,
                            selected.value(state),
                            onChange = { selected.update(state, it) },
                            onAdjusting = onAdjusting,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    TextButton(onClick = {
                        state.reset()
                        control?.reset()
                    }) {
                        Text(stringResource(R.string.viewer_adjust_reset), color = PanelText, maxLines = 1)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CompareControl(onCompare)
                    Text(
                        text = when {
                            working || selected == AdjustmentControl.Noise -> noiseMessage.orEmpty()
                            autoMessage != null -> stringResource(autoMessage)
                            else -> ""
                        },
                        modifier = Modifier.weight(1f).padding(horizontal = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
                        color = SecondaryText,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (working) {
                        TextButton(onClick = { noise?.control?.cancel() }) {
                            Text(stringResource(R.string.viewer_sr_cancel), color = Accent)
                        }
                    } else if (missingModel && selected != AdjustmentControl.Noise) {
                        TextButton(onClick = { showModelDownload = true }) {
                            Text(stringResource(R.string.viewer_model_download), color = Accent)
                        }
                    }
                    ViewerAdjustButton(
                        onClick = onClose,
                        modifier = Modifier.size(48.dp).background(Selection, CircleShape),
                        expanded = true,
                    )
                }
            }
        }
    }
    if (showModelDownload) {
        SpatialModelDownloadDialog(
            algorithm = state.algorithm,
            onClose = { showModelDownload = false },
            onInstalled = {
                showModelDownload = false
                state.spatialModelInstalled()
            },
        )
    }
}

@Composable
private fun SpatialModelDownloadDialog(
    algorithm: EnhancementAlgorithm,
    onClose: () -> Unit,
    onInstalled: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var link by remember { mutableStateOf("") }
    var running by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.viewer_model_download)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.viewer_model_download_hint))
                OutlinedTextField(
                    value = link,
                    onValueChange = {
                        link = it
                        failed = false
                    },
                    enabled = !running,
                    singleLine = true,
                    label = { Text(stringResource(R.string.viewer_model_download_link)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                if (running || failed) {
                    Text(
                        stringResource(
                            if (running) R.string.viewer_model_downloading else R.string.viewer_model_download_failed,
                        ),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !running && link.trim().startsWith("https://", ignoreCase = true),
                onClick = {
                    running = true
                    failed = false
                    scope.launch {
                        try {
                            installSpatialModel(context, algorithm, link)
                            onInstalled()
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            failed = true
                        } catch (_: OutOfMemoryError) {
                            failed = true
                        } finally {
                            running = false
                        }
                    }
                },
            ) {
                Text(stringResource(R.string.viewer_model_download))
            }
        },
        dismissButton = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.viewer_sr_cancel)) }
        },
    )
}

@Composable
private fun AutoControl(state: ViewerAdjustmentState, video: Boolean, compatibleColor: Boolean, progressLabel: Int?) {
    var expanded by remember { mutableStateOf(false) }
    val haptics = LocalHapticFeedback.current
    val algorithmLabel = stringResource(R.string.viewer_adjust_algorithm)
    val analyzingLabel = progressLabel?.let { stringResource(it) }
    val enabledLabel = stringResource(if (state.automatic) R.string.viewer_adjust_on else R.string.viewer_adjust_off)
    Box {
        Row(
            Modifier.clip(CircleShape).background(if (state.automatic) Selection else Color.Transparent),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                Modifier
                    .combinedClickable(
                        role = Role.Switch,
                        onLongClickLabel = algorithmLabel,
                        onLongClick = { expanded = true },
                        onClick = {
                            state.automatic = !state.automatic
                            haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                        },
                    )
                    .semantics {
                        toggleableState = ToggleableState(state.automatic)
                        stateDescription = if (analyzingLabel != null) "$enabledLabel, $analyzingLabel" else enabledLabel
                    }
                    .sizeIn(minHeight = 48.dp)
                    .padding(start = 12.dp, end = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (progressLabel != null) CircularProgressIndicator(Modifier.size(16.dp), color = Accent, strokeWidth = 2.dp)
                else AdjustmentIcon(null, if (state.automatic) Accent else SecondaryText)
                Text(stringResource(R.string.viewer_adjust_auto), style = MaterialTheme.typography.labelMedium)
            }
            Box(
                Modifier.size(48.dp)
                    .clickable(role = Role.Button) { expanded = !expanded }
                    .semantics { contentDescription = algorithmLabel },
                contentAlignment = Alignment.Center,
            ) {
                Canvas(Modifier.size(16.dp)) {
                    val unit = size.width / 16f
                    val endY = if (expanded) 10f else 6f
                    val tipY = if (expanded) 6f else 10f
                    val center = Offset(8f * unit, tipY * unit)
                    val color = if (state.automatic || expanded) Accent else SecondaryText
                    drawLine(color, Offset(3.5f * unit, endY * unit), center, 1.6f * unit, StrokeCap.Round)
                    drawLine(color, center, Offset(12.5f * unit, endY * unit), 1.6f * unit, StrokeCap.Round)
                }
            }
        }
        DropdownMenu(expanded, { expanded = false }, containerColor = PanelColor) {
            EnhancementAlgorithm.entries.forEach { algorithm ->
                val reason = algorithm.unavailable(video, compatibleColor)
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(stringResource(algorithm.label), color = if (algorithm == state.algorithm) Accent else PanelText)
                            if (reason != null) Text(stringResource(reason), color = SecondaryText, style = MaterialTheme.typography.bodySmall)
                        }
                    },
                    enabled = reason == null,
                    onClick = {
                        state.algorithm = algorithm
                        expanded = false
                    },
                )
            }
        }
    }
}

@Composable
private fun AdjustmentDial(
    control: AdjustmentControl,
    value: Float,
    onChange: (Float) -> Unit,
    onAdjusting: (Boolean) -> Unit,
    modifier: Modifier,
) {
    val label = stringResource(control.label)
    val locale = LocalConfiguration.current.locales[0]
    val formatter = remember(locale) { NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 } }
    val readout = formatter.format(value.toDouble())
    val range = checkNotNull(control.range)
    val span = range.endInclusive - range.start
    val change by rememberUpdatedState(onChange)
    val adjusting by rememberUpdatedState(onAdjusting)
    val currentValue by rememberUpdatedState(value)
    val haptics = LocalHapticFeedback.current
    val drag = remember(control) { DialDrag() }
    fun set(value: Float, previous: Float) {
        val next = value.coerceIn(range)
        val neutral = control.neutral
        if (previous != neutral && (next == neutral || (previous - neutral) * (next - neutral) < 0f)) {
            haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
        }
        change(next)
    }
    val dragState = rememberDraggableState { delta ->
        if (drag.width > 0) {
            drag.value = (drag.value + delta * span / drag.width).coerceIn(range)
            val snapped = if (abs(drag.value - control.neutral) <= span / 125f) control.neutral else drag.value
            set(snapped, drag.emitted)
            drag.emitted = snapped
        }
    }
    Column(
        modifier.clip(RoundedCornerShape(10.dp))
            .onSizeChanged { drag.width = it.width }
            .draggable(
                state = dragState,
                orientation = Orientation.Horizontal,
                onDragStarted = {
                    drag.value = currentValue
                    drag.emitted = currentValue
                    adjusting(true)
                },
                onDragStopped = { adjusting(false) },
            )
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) false else when (event.key) {
                    Key.DirectionLeft -> {
                        set(value - span / 100f, value)
                        true
                    }
                    Key.DirectionRight -> {
                        set(value + span / 100f, value)
                        true
                    }
                    else -> false
                }
            }
            .focusable()
            .semantics {
                contentDescription = label
                stateDescription = readout
                progressBarRangeInfo = ProgressBarRangeInfo(value, range)
                setProgress {
                    set(it, value)
                    true
                }
            }
            .padding(horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(readout, color = Accent, style = MaterialTheme.typography.labelLarge)
        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
            val spacing = 8.dp.toPx()
            val tickPosition = (value - control.neutral) / (span / 100f)
            val start = floor(tickPosition - size.width / (2 * spacing)).toInt()
            for (tick in start..start + (size.width / spacing).toInt() + 2) {
                val x = center.x + (tick - tickPosition) * spacing
                val tall = tick % 5 == 0
                val length = if (tall) 12.dp.toPx() else 6.dp.toPx()
                drawLine(Track, Offset(x, center.y - length / 2), Offset(x, center.y + length / 2), 1.dp.toPx())
            }
            drawLine(Accent, Offset(center.x, 2.dp.toPx()), Offset(center.x, size.height - 2.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
        }
    }
}

private class DialDrag(var width: Int = 0, var value: Float = 0f, var emitted: Float = 0f)

@Composable
private fun CompareControl(onCompare: (Boolean) -> Unit) {
    val compare by rememberUpdatedState(onCompare)
    val scope = rememberCoroutineScope()
    var accessibilityPreview by remember { mutableStateOf<Job?>(null) }
    val label = stringResource(R.string.viewer_adjust_original)
    val hint = stringResource(R.string.viewer_adjust_original_hint)
    Text(
        label,
        Modifier.clip(CircleShape)
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    accessibilityPreview?.cancel()
                    compare(true)
                    try {
                        tryAwaitRelease()
                    } finally {
                        compare(false)
                    }
                })
            }
            .semantics {
                role = Role.Button
                onClick(hint) {
                    accessibilityPreview?.cancel()
                    accessibilityPreview = scope.launch {
                        compare(true)
                        try {
                            delay(1_000)
                        } finally {
                            compare(false)
                        }
                    }
                    true
                }
            }
            .padding(horizontal = 10.dp, vertical = 16.dp),
        color = Accent,
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
    )
}

@Composable
private fun AdjustmentIcon(control: AdjustmentControl?, color: Color) {
    Canvas(Modifier.size(16.dp)) {
        val unit = size.width / 16
        val stroke = Stroke(1.35f * unit)
        fun line(x: Float, y: Float, endX: Float, endY: Float) = drawLine(
            color, Offset(x * unit, y * unit), Offset(endX * unit, endY * unit), stroke.width, StrokeCap.Round,
        )
        when (control) {
            null -> {
                line(8f, 2f, 8f, 14f)
                line(2f, 8f, 14f, 8f)
                line(4f, 4f, 12f, 12f)
                line(12f, 4f, 4f, 12f)
            }
            AdjustmentControl.Brightness -> {
                drawCircle(color, 3f * unit, style = stroke)
                line(8f, 1f, 8f, 2f)
                line(8f, 14f, 8f, 15f)
                line(1f, 8f, 2f, 8f)
                line(14f, 8f, 15f, 8f)
            }
            AdjustmentControl.Contrast, AdjustmentControl.Shadows, AdjustmentControl.Highlights -> {
                drawCircle(color, 6f * unit, style = stroke)
                val start = when (control) {
                    AdjustmentControl.Shadows -> 0f
                    AdjustmentControl.Highlights -> 180f
                    else -> 90f
                }
                drawArc(color, start, 180f, true, Offset(2f * unit, 2f * unit), androidx.compose.ui.geometry.Size(12f * unit, 12f * unit))
            }
            AdjustmentControl.Gamma -> {
                line(2f, 13f, 5f, 7f)
                line(5f, 7f, 9f, 4f)
                line(9f, 4f, 14f, 3f)
            }
            AdjustmentControl.Noise -> {
                for (x in 1..3) for (y in 1..3) {
                    drawCircle(color, (if (x == 2 && y == 2) 1.75f else 0.85f) * unit, Offset(x * 4f * unit, y * 4f * unit))
                }
            }
        }
    }
}

@Composable
internal fun PhotoAdjustmentTrigger(onClick: () -> Unit, modifier: Modifier) {
    ViewerAdjustButton(
        onClick,
        modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(bottom = 16.dp)
            .size(48.dp)
            .viewerControlBackground(),
    )
}
