package com.core.veyraview.ui.viewer

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.core.veyraview.BuildConfig
import com.core.veyraview.R
import com.core.veyraview.ui.pressScale
import kotlin.math.roundToInt

@Composable
internal fun SmartLensControls(ui: SmartLensUi) {
    val state = ui.control
    val haptics = LocalHapticFeedback.current
    var expanded by remember { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) { Text(stringResource(R.string.viewer_sr_title)) }
    if (!expanded) return
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        SmartLensMode.entries.forEach { mode ->
            val label = when (mode) {
                SmartLensMode.Off -> R.string.viewer_sr_off
                SmartLensMode.Fast -> R.string.viewer_sr_fast
                SmartLensMode.Ultra -> R.string.viewer_sr_ultra
            }
            FilterChip(
                selected = mode == state.mode,
                enabled = mode == SmartLensMode.Off || mode in ui.models,
                onClick = {
                    if (mode != state.mode) {
                        state.selectMode(mode)
                        haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                    }
                },
                label = { Text(stringResource(label)) },
            )
        }
    }
    val description = when (state.mode) {
        SmartLensMode.Fast -> R.string.viewer_sr_fast_description
        SmartLensMode.Ultra -> R.string.viewer_sr_ultra_description
        SmartLensMode.Off -> null
    }
    description?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall) }
    if (ui.availability != null) Text(stringResource(ui.availability), style = MaterialTheme.typography.bodySmall)
    if (state.mode == SmartLensMode.Off) return
    if (BuildConfig.SMART_LENS_QNN_PROBE) {
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            listOf(SmartLensBackend.Cpu, SmartLensBackend.QnnHtp, SmartLensBackend.QnnGpu).forEach { backend ->
                FilterChip(
                    selected = state.probeBackend == backend,
                    enabled = !state.status.isWorking(),
                    onClick = { state.selectProbeBackend(backend) },
                    label = { Text(probeBackendLabel(backend)) },
                )
            }
        }
        state.probeResult?.let { result ->
            val label = probeBackendLabel(result.backend)
            val labelRes = if (result.usedFallback) R.string.viewer_sr_probe_fallback else R.string.viewer_sr_probe_time
            Text(stringResource(labelRes, label, result.elapsedMillis), style = MaterialTheme.typography.bodySmall)
        }
    }
    Row {
        TextButton(enabled = state.scope != SmartLensScope.Lens, onClick = { state.selectScope(SmartLensScope.Lens) }) {
            Text(stringResource(R.string.viewer_sr_lens))
        }
        TextButton(enabled = state.scope != SmartLensScope.Viewport, onClick = { state.selectScope(SmartLensScope.Viewport) }) {
            Text(stringResource(R.string.viewer_sr_full))
        }
        val applyInteractions = remember { MutableInteractionSource() }
        TextButton(
            enabled = ui.area != null && ui.availability == null && !state.status.isWorking(),
            interactionSource = applyInteractions,
            onClick = {
                val generation = state.generation
                ui.apply()
                if (state.generation != generation) {
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                }
            },
        ) {
            Text(stringResource(R.string.viewer_sr_apply), Modifier.pressScale(applyInteractions))
        }
    }
}

private fun probeBackendLabel(backend: SmartLensBackend): String = when (backend) {
    SmartLensBackend.Cpu -> "CPU"
    SmartLensBackend.Xnnpack -> "XNNPACK"
    SmartLensBackend.QnnHtp -> "NPU"
    SmartLensBackend.QnnGpu -> "GPU"
}

@Composable
internal fun SmartLensProgress(ui: SmartLensUi, modifier: Modifier = Modifier) {
    val status = ui.control.status
    val label = when (status) {
        SmartLensStatus.Preparing -> stringResource(R.string.viewer_sr_prepare)
        SmartLensStatus.Loading -> stringResource(R.string.viewer_sr_load)
        is SmartLensStatus.Running -> stringResource(R.string.viewer_sr_tiles, status.done, status.total)
        SmartLensStatus.Compositing -> stringResource(R.string.viewer_sr_compose)
        SmartLensStatus.Failed -> stringResource(R.string.viewer_sr_failed)
        SmartLensStatus.Constrained -> stringResource(R.string.viewer_sr_resources)
        else -> return
    }
    Column(modifier.viewerControlBackground().padding(horizontal = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (!ui.showProgressOnCircle && status.isWorking()) {
            if (status is SmartLensStatus.Running) {
                LinearProgressIndicator(progress = { status.done.toFloat() / status.total })
            } else LinearProgressIndicator()
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
            Text(label, color = Color.White, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = ui.control::cancel) {
                Text(stringResource(if (status.isWorking()) R.string.viewer_sr_cancel else R.string.viewer_adjust_close))
            }
        }
    }
}

@Composable
internal fun SmartLensReticle(ui: SmartLensUi, viewport: Size) {
    val circle = ui.circle ?: return
    val status = ui.control.status
    val running = status as? SmartLensStatus.Running
    val color = if (ui.selectionApplied) Color(0xFFB2D8FF) else Color.White
    val label = stringResource(R.string.viewer_sr_move)
    val sizeLabel = stringResource(R.string.viewer_sr_size)
    val applied = stringResource(R.string.viewer_sr_applied)
    val density = LocalDensity.current
    val handleRadius = with(density) { 20.dp.toPx() }
    val diameter = with(density) { (circle.radius * 2).toDp() }
    val resizeDirection = if (circle.center.x <= viewport.width / 2) 1f else -1f
    val insetX = minOf(handleRadius, viewport.width / 2)
    val insetY = minOf(handleRadius, viewport.height / 2)
    val handle = Offset(
        (circle.center.x + resizeDirection * circle.radius).coerceIn(insetX, viewport.width - insetX),
        circle.center.y.coerceIn(insetY, viewport.height - insetY),
    )
    val showProgress = ui.showProgressOnCircle && status.isWorking()
    val spinning = showProgress && (status == SmartLensStatus.Preparing || status == SmartLensStatus.Loading)
    val progress = if (showProgress && !spinning) {
        animateFloatAsState(
            targetValue = running?.let { it.done.toFloat() / it.total } ?: 1f,
            animationSpec = tween(140, easing = FastOutSlowInEasing),
            label = "Lens tile progress",
        )
    } else null
    val startAngle = if (spinning) {
        val angle by rememberInfiniteTransition(label = "Lens loading").animateFloat(
            0f, 360f, infiniteRepeatable(tween(850, easing = LinearEasing)), label = "Lens arc",
        )
        angle
    } else 0f
    Box(Modifier.fillMaxSize(), contentAlignment = AbsoluteAlignment.TopLeft) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = Stroke(width = 2.dp.toPx())
            drawCircle(Color.Black.copy(alpha = 0.6f), circle.radius, circle.center, style = Stroke(4.dp.toPx()))
            drawCircle(color.copy(alpha = 0.75f), circle.radius, circle.center, style = stroke)
            if (showProgress) {
                val sweep = progress?.let { 360f * it.value.coerceIn(0f, 1f) } ?: 64f
                drawArc(
                    Color(0xFFB2D8FF), startAngle - 90f, sweep, false,
                    circle.center - Offset(circle.radius, circle.radius),
                    Size(circle.radius * 2, circle.radius * 2), style = Stroke(4.dp.toPx()),
                )
            }
            drawCircle(Color.Black.copy(alpha = 0.55f), 4.dp.toPx(), circle.center)
            drawCircle(color, 2.dp.toPx(), circle.center)
            drawCircle(Color.Black.copy(alpha = 0.75f), 9.dp.toPx(), handle)
            drawCircle(color, 7.dp.toPx(), handle, style = stroke)
            drawLine(color, handle - Offset(3.dp.toPx(), 0f), handle + Offset(3.dp.toPx(), 0f), stroke.width)
        }
        Box(
            Modifier.absoluteOffset {
                IntOffset((circle.center.x - circle.radius).roundToInt(), (circle.center.y - circle.radius).roundToInt())
            }.size(diameter).clip(CircleShape).semantics {
                contentDescription = label
                if (ui.selectionApplied) stateDescription = applied
            }.pointerInput(ui.control, viewport) {
                detectDragGestures { change, delta ->
                    change.consume()
                    ui.control.move(delta, viewport)
                }
            },
        )
        Box(
            Modifier.absoluteOffset {
                IntOffset((handle.x - handleRadius).roundToInt(), (handle.y - handleRadius).roundToInt())
            }.size(40.dp).semantics {
                contentDescription = sizeLabel
                progressBarRangeInfo = ProgressBarRangeInfo(ui.control.radius, SmartLensRadiusRange)
                setProgress { value ->
                    ui.control.resize(value)
                    true
                }
            }.pointerInput(ui.control, viewport, resizeDirection) {
                val shortEdge = minOf(viewport.width, viewport.height)
                detectDragGestures { change, delta ->
                    change.consume()
                    ui.control.resize(ui.control.radius + resizeDirection * delta.x / shortEdge)
                }
            },
        )
    }
}
