package com.core.veyraview.ui.viewer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.core.veyraview.R

private val AdjustmentPanelColor = Color(0xFF18171E)
private val AdjustmentText = Color(0xFFF7F5FC)
private val AdjustmentSecondaryText = Color(0xFFCDC9D7)
private val AdjustmentAccent = Color(0xFFC4B5FD)
private val AdjustmentDivider = Color(0xFF393640)
private val AdjustmentTrack = Color(0xFF827B91)

@Composable
internal fun ViewerAdjustButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.viewer_adjust)
    IconButton(onClick, modifier.semantics { contentDescription = label }) {
        Image(painterResource(R.drawable.ic_viewer_adjust), contentDescription = null, Modifier.size(24.dp))
    }
}

@Composable
internal fun ViewerAdjustmentPanel(
    state: ViewerAdjustmentState,
    automaticResult: Result<ViewerAdjustments>?,
    maxHeight: Dp,
    onClose: () -> Unit,
) {
    val values = automaticResult?.getOrNull().takeIf { state.automatic } ?: state.manual
    val autoLabel = stringResource(R.string.viewer_adjust_auto)
    val closeLabel = stringResource(R.string.viewer_adjust_close)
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
                .heightIn(max = maxHeight)
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 16.dp, top = 2.dp, bottom = 12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.viewer_adjust),
                    Modifier.weight(1f).semantics { heading() },
                    color = AdjustmentText,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                IconButton(onClose, Modifier.semantics { contentDescription = closeLabel }) {
                    Image(painterResource(R.drawable.ic_viewer_adjust_close), null, Modifier.size(20.dp))
                }
            }
            HorizontalDivider(color = AdjustmentDivider)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(autoLabel, color = AdjustmentText, style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = state.automatic,
                    onCheckedChange = {
                        state.original = false
                        state.automatic = it
                    },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AdjustmentText,
                        checkedTrackColor = Color(0xFF6551A1),
                        uncheckedThumbColor = AdjustmentSecondaryText,
                        uncheckedTrackColor = AdjustmentDivider,
                        uncheckedBorderColor = Color(0xFF625B6F),
                    ),
                    modifier = Modifier.graphicsLayer {
                        scaleX = 0.8f
                        scaleY = 0.8f
                    }.semantics { contentDescription = autoLabel },
                )
                Spacer(Modifier.weight(1f))
                FilterChip(
                    selected = state.original,
                    onClick = { state.original = !state.original },
                    label = {
                        Text(
                            stringResource(R.string.viewer_adjust_original),
                            color = AdjustmentText,
                        )
                    },
                    shape = CircleShape,
                    border = BorderStroke(1.dp, if (state.original) AdjustmentAccent else Color(0xFF625B6F)),
                    colors = FilterChipDefaults.filterChipColors(
                        containerColor = Color.Transparent,
                        selectedContainerColor = Color(0xFF39314F),
                    ),
                )
            }
            val message = when {
                state.automatic && automaticResult == null -> R.string.viewer_adjust_analyzing
                state.automatic && automaticResult?.isFailure == true -> R.string.viewer_adjust_auto_error
                else -> null
            }
            if (message != null) {
                Text(
                    stringResource(message),
                    modifier = Modifier.padding(bottom = 4.dp),
                    color = AdjustmentSecondaryText,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            AdjustmentSlider(R.string.viewer_adjust_brightness, values.brightness, -0.5f..0.5f) {
                state.change(values.copy(brightness = it))
            }
            AdjustmentSlider(R.string.viewer_adjust_contrast, values.contrast, 0.5f..2f) {
                state.change(values.copy(contrast = it))
            }
            AdjustmentSlider(R.string.viewer_adjust_gamma, values.gamma, 0.5f..2.5f) {
                state.change(values.copy(gamma = it))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdjustmentSlider(
    labelId: Int,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
) {
    val label = stringResource(labelId)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(0.36f), color = AdjustmentSecondaryText, style = MaterialTheme.typography.bodyMedium)
        Slider(
            value, onChange,
            modifier = Modifier.weight(1f).semantics { contentDescription = label },
            valueRange = range,
            thumb = {
                Box(Modifier.size(12.dp).background(AdjustmentAccent, CircleShape))
            },
            track = {
                Box(Modifier.fillMaxWidth().height(2.dp)
                    .background(AdjustmentTrack, CircleShape))
            },
        )
    }
}

@Composable
internal fun PhotoAdjustmentTrigger(onClick: () -> Unit, modifier: Modifier) {
    ViewerAdjustButton(
        onClick,
        modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
            .padding(bottom = 16.dp)
            .size(48.dp)
            .background(Color.Black.copy(alpha = 0.65f), CircleShape),
    )
}
