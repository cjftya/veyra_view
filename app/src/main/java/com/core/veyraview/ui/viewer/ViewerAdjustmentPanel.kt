package com.core.veyraview.ui.viewer

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.core.veyraview.R
import com.core.veyraview.ui.MotionIconButton
import com.core.veyraview.ui.pressScale
import java.text.NumberFormat
import kotlin.math.roundToInt

private val AdjustmentPanelColor = Color(0xFF18171E)
private val AdjustmentText = Color(0xFFF7F5FC)
private val AdjustmentSecondaryText = Color(0xFFCDC9D7)
private val AdjustmentAccent = Color(0xFFC4B5FD)
private val AdjustmentSelection = Color(0xFF39314F)
private val AdjustmentDivider = Color(0xFF393640)
private val AdjustmentTrack = Color(0xFF827B91)

@Composable
internal fun ViewerAdjustButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.viewer_adjust)
    MotionIconButton(onClick, modifier.semantics { contentDescription = label }) {
        Image(painterResource(R.drawable.ic_viewer_adjust), contentDescription = null, Modifier.size(24.dp))
    }
}

private enum class AdjustmentControl(
    @get:StringRes val label: Int,
    val range: ClosedFloatingPointRange<Float>,
) {
    Brightness(R.string.viewer_adjust_brightness, -0.5f..0.5f),
    Contrast(R.string.viewer_adjust_contrast, 0.5f..2f),
    Gamma(R.string.viewer_adjust_gamma, 0.5f..2.5f),
    Shadows(R.string.viewer_adjust_shadows, -1f..1f),
    Highlights(R.string.viewer_adjust_highlights, -1f..1f),
    Strength(R.string.viewer_adjust_strength, 0f..1f);

    fun value(state: ViewerAdjustmentState): Float = when (this) {
        Brightness -> state.manual.brightness
        Contrast -> state.manual.contrast
        Gamma -> state.manual.gamma
        Shadows -> state.manual.shadows
        Highlights -> state.manual.highlights
        Strength -> state.strength
    }

    fun update(state: ViewerAdjustmentState, value: Float) {
        val manual = state.manual
        when (this) {
            Brightness -> state.change(manual.copy(brightness = value))
            Contrast -> state.change(manual.copy(contrast = value))
            Gamma -> state.change(manual.copy(gamma = value))
            Shadows -> state.change(manual.copy(shadows = value))
            Highlights -> state.change(manual.copy(highlights = value))
            Strength -> state.strength = value
        }
    }
}

private val PrimaryControls = listOf(AdjustmentControl.Brightness, AdjustmentControl.Contrast, AdjustmentControl.Gamma)
private val AdditionalControls = listOf(AdjustmentControl.Strength, AdjustmentControl.Shadows, AdjustmentControl.Highlights)

@Composable
internal fun ViewerAdjustmentPanel(
    state: ViewerAdjustmentState,
    automaticResult: Result<EnhancementResult>?,
    video: Boolean,
    sdr: Boolean,
    onClose: () -> Unit,
    smartLens: SmartLensUi? = null,
) {
    var control by remember { mutableStateOf(AdjustmentControl.Brightness) }
    val algorithmUnavailable = state.algorithm.unavailable(video, sdr)
    val message = when {
        algorithmUnavailable != null -> algorithmUnavailable
        state.automatic && automaticResult == null -> R.string.viewer_adjust_analyzing
        state.automatic && automaticResult?.isFailure == true -> R.string.viewer_adjust_auto_error
        else -> null
    }
    val closeLabel = stringResource(R.string.viewer_adjust_close)
    val haptics = LocalHapticFeedback.current
    Surface(
        modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        color = AdjustmentPanelColor,
        contentColor = AdjustmentText,
        border = BorderStroke(1.dp, AdjustmentDivider),
    ) {
        Column(
            Modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                AdjustmentChip(R.string.viewer_adjust_auto, state.automatic) {
                    state.automatic = !state.automatic
                    haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                }
                AdjustmentOptionsMenu(state, video, sdr, onSelectControl = { control = it })
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()).selectableGroup(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PrimaryControls.forEach { option ->
                        val selected = control == option
                        Box(
                            modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                                .clip(CircleShape)
                                .selectable(selected = selected, role = Role.Tab, onClick = { control = option }),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(option.label),
                                modifier = Modifier
                                    .background(if (selected) AdjustmentSelection else Color.Transparent, CircleShape)
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                                color = if (selected) AdjustmentAccent else AdjustmentSecondaryText,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                            )
                        }
                    }
                }
                MotionIconButton(onClose, Modifier.semantics { contentDescription = closeLabel }) {
                    Image(painterResource(R.drawable.ic_viewer_adjust_close), null, Modifier.size(20.dp))
                }
            }
            HorizontalDivider(color = AdjustmentDivider)
            AdjustmentSlider(state, control)
            if (smartLens != null) SmartLensControls(smartLens)
            if (message != null) {
                Text(
                    stringResource(message),
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                    color = AdjustmentSecondaryText,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun AdjustmentOptionsMenu(
    state: ViewerAdjustmentState,
    video: Boolean,
    sdr: Boolean,
    onSelectControl: (AdjustmentControl) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    var showAlgorithms by remember { mutableStateOf(false) }
    val label = stringResource(R.string.viewer_adjust_options)
    val dismiss = {
        expanded = false
        showAlgorithms = false
    }
    Box {
        MotionIconButton(
            onClick = { expanded = true },
            modifier = Modifier.semantics { contentDescription = label },
        ) {
            Canvas(Modifier.size(18.dp)) {
                val left = Offset(size.width * 0.25f, size.height * 0.4f)
                val right = Offset(size.width * 0.75f, left.y)
                val tip = Offset(center.x, size.height * 0.65f)
                drawLine(AdjustmentAccent, left, tip, 2.dp.toPx(), StrokeCap.Round)
                drawLine(AdjustmentAccent, tip, right, 2.dp.toPx(), StrokeCap.Round)
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = dismiss,
            containerColor = AdjustmentPanelColor,
        ) {
            if (showAlgorithms) {
                EnhancementAlgorithm.entries.forEach { algorithm ->
                    val reason = algorithm.unavailable(video, sdr)
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(
                                    stringResource(algorithm.label),
                                    color = if (algorithm == state.algorithm && reason == null) {
                                        AdjustmentAccent
                                    } else Color.Unspecified,
                                )
                                if (reason != null) {
                                    Text(stringResource(reason), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        },
                        onClick = {
                            state.algorithm = algorithm
                            dismiss()
                        },
                        enabled = reason == null,
                    )
                }
            } else {
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(stringResource(R.string.viewer_adjust_algorithm))
                            Text(
                                stringResource(state.algorithm.label),
                                color = AdjustmentAccent,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    },
                    onClick = { showAlgorithms = true },
                )
                AdditionalControls.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(stringResource(option.label)) },
                        onClick = {
                            onSelectControl(option)
                            dismiss()
                        },
                    )
                }
                HorizontalDivider(color = AdjustmentDivider)
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.viewer_adjust_reset)) },
                    onClick = {
                        state.reset()
                        dismiss()
                    },
                )
            }
        }
    }
}

@Composable
private fun AdjustmentChip(@StringRes label: Int, selected: Boolean, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    FilterChip(
        selected = selected,
        onClick = onClick,
        interactionSource = interactions,
        label = { Text(stringResource(label), Modifier.pressScale(interactions), color = AdjustmentText, maxLines = 1) },
        shape = CircleShape,
        border = BorderStroke(1.dp, if (selected) AdjustmentAccent else AdjustmentTrack),
        colors = FilterChipDefaults.filterChipColors(
            containerColor = Color.Transparent,
            selectedContainerColor = AdjustmentSelection,
        ),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdjustmentSlider(state: ViewerAdjustmentState, control: AdjustmentControl) {
    val label = stringResource(control.label)
    val value = control.value(state)
    val locale = LocalConfiguration.current.locales[0]
    val numberFormat = remember(locale) { NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 } }
    val displayValue = if (control == AdjustmentControl.Strength) {
        stringResource(R.string.viewer_adjust_percentage, (value * 100f).roundToInt())
    } else {
        numberFormat.format(value.toDouble())
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (control in AdditionalControls) {
            Text(
                label,
                Modifier.widthIn(max = 88.dp),
                color = AdjustmentSecondaryText,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Slider(
            value = value,
            onValueChange = { control.update(state, it) },
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
            valueRange = control.range,
            thumb = {
                Box(Modifier.size(12.dp).background(AdjustmentAccent, CircleShape))
            },
            track = {
                Box(Modifier.fillMaxWidth().height(2.dp).background(AdjustmentTrack, CircleShape))
            },
        )
        Text(
            displayValue,
            Modifier.widthIn(min = 40.dp),
            color = AdjustmentSecondaryText,
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
        AdjustmentChip(R.string.viewer_adjust_original, state.original) { state.original = !state.original }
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
