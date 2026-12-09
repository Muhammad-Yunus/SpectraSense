package com.example.sdr.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.sdr.model.DemodMode
import com.example.sdr.ui.SdrUiState
import com.example.ui.theme.AlertCrimson
import com.example.ui.theme.CardBorder
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.LightPeach
import com.example.ui.theme.LiveGreen
import com.example.ui.theme.MutedSlateSurface
import com.example.ui.theme.PeachGlow
import com.example.ui.theme.PillBorder
import com.example.ui.theme.PlotDarkBg
import com.example.ui.theme.RecordCoral
import com.example.ui.theme.SoftPeach
import com.example.ui.theme.TabularMonoStyle
import com.example.ui.theme.TerracottaAccent
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmPillSurface
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SignalInspectorSidebar(
    uiState: SdrUiState,
    onStepGain: (Float) -> Unit,
    onGainChange: (Float) -> Unit,
    onDemodSelected: (DemodMode) -> Unit,
    onVolumeChange: (Float) -> Unit,
    onToggleRecording: () -> Unit,
    onOpenCopilot: () -> Unit,
    onVoiceInputClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val metrics = uiState.signalMetrics
    val hasStream = uiState.usbConnected

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // TOP CARD: Compact Signal Inspector (no overlapping or clipped sliders on compact landscape)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(MutedSlateSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
                .padding(horizontal = 10.dp, vertical = 7.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Header Row + compact ADC badge
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CellTower,
                        contentDescription = "Detected modulation",
                        tint = SoftPeach,
                        modifier = Modifier.size(18.dp)
                    )
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = if (hasStream) "${metrics.modulation.label} " else "NO SIGNAL ",
                                style = TabularMonoStyle.copy(
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (hasStream) SoftPeach else TextSecondary
                                ),
                                maxLines = 1
                            )
                            Text(
                                text = if (hasStream) "• ${metrics.confidencePct}%" else "• USB OFF",
                                style = TabularMonoStyle.copy(
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (hasStream) LightPeach else TextSecondary
                                ),
                                maxLines = 1
                            )
                        }
                        Text(
                            text = stringResource(R.string.label_signal_inspector),
                            fontFamily = InterFontFamily,
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Medium,
                            letterSpacing = 0.5.sp,
                            color = TextSecondary
                        )
                    }
                }

                // Compact ADC status pill moved into header row to keep gain section compact
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(WarmPillSurface)
                        .border(
                            1.dp,
                            if (metrics.adcClipping) AlertCrimson.copy(alpha = 0.7f) else PillBorder,
                            RoundedCornerShape(6.dp)
                        )
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(5.dp)
                            .clip(CircleShape)
                            .background(if (metrics.adcClipping) AlertCrimson else LiveGreen)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (metrics.adcClipping) "ADC CLIP" else "ADC OK",
                        style = TabularMonoStyle.copy(
                            fontSize = 8.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (metrics.adcClipping) AlertCrimson else TextSecondary
                        ),
                        maxLines = 1
                    )
                }
            }

            // 2x2 Compact DSP Metrics Grid
            val obwText = if (!hasStream) "--" else if (metrics.obwHz >= 1000.0) {
                String.format(Locale.US, "%.1f kHz", metrics.obwHz / 1000.0)
            } else {
                String.format(Locale.US, "%.0f Hz", metrics.obwHz)
            }
            val snrText = if (!hasStream) "--" else String.format(Locale.US, "+%.0f dB", metrics.snrDb)
            val paprText = if (!hasStream) "--" else String.format(Locale.US, "%.1f dB", metrics.paprDb)
            val dutyText = if (!hasStream) "--" else String.format(Locale.US, "%.0f%%", metrics.dutyCyclePct)

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    InspectorMetricTile("OBW", obwText, Modifier.weight(1f))
                    InspectorMetricTile("SNR", snrText, Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    InspectorMetricTile("PAPR", paprText, Modifier.weight(1f))
                    InspectorMetricTile("DUTY", dutyText, Modifier.weight(1f))
                }
            }

            // Compact Gain Control Row: inline readout + [-] + slim Slider + [+]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = String.format(Locale.US, "+%.0fdB", uiState.gainDb),
                    style = TabularMonoStyle.copy(
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = SoftPeach
                    ),
                    modifier = Modifier.width(46.dp),
                    maxLines = 1
                )

                Box(
                    modifier = Modifier
                        .size(width = 30.dp, height = 26.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(WarmPillSurface)
                        .border(1.dp, PillBorder, RoundedCornerShape(7.dp))
                        .clickable { onStepGain(-1.0f) }
                        .testTag("gain_minus_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Remove,
                        contentDescription = stringResource(R.string.cd_gain_decrease),
                        tint = TextPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }

                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 26.dp) {
                    Slider(
                        value = uiState.gainDb,
                        onValueChange = onGainChange,
                        valueRange = 0f..49.6f,
                        thumb = {
                            Box(
                                modifier = Modifier
                                    .size(14.dp)
                                    .clip(CircleShape)
                                    .background(TextPrimary)
                                    .border(2.dp, SoftPeach, CircleShape)
                            )
                        },
                        track = { sliderState ->
                            SliderDefaults.Track(
                                sliderState = sliderState,
                                colors = SliderDefaults.colors(
                                    activeTrackColor = SoftPeach,
                                    inactiveTrackColor = PillBorder
                                ),
                                modifier = Modifier.height(4.dp),
                                drawStopIndicator = null,
                                thumbTrackGapSize = 0.dp
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(24.dp)
                            .testTag("gain_slider")
                    )
                }

                Box(
                    modifier = Modifier
                        .size(width = 30.dp, height = 26.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(WarmPillSurface)
                        .border(1.dp, PillBorder, RoundedCornerShape(7.dp))
                        .clickable { onStepGain(1.0f) }
                        .testTag("gain_plus_button"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = stringResource(R.string.cd_gain_increase),
                        tint = TextPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                }
            }

            // Demodulation & Recording Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1.75f)
                        .height(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(WarmPillSurface)
                        .border(1.dp, PillBorder, RoundedCornerShape(8.dp))
                ) {
                    val isFmBroadcast = uiState.cursorFreqHz in 87_500_000L..108_100_000L
                    val targetFmMode = if (isFmBroadcast) DemodMode.WFM else DemodMode.NFM
                    InspectorDemodSegment(
                        label = if (isFmBroadcast) "WFM" else "NFM",
                        selected = uiState.demodMode == DemodMode.NFM || uiState.demodMode == DemodMode.WFM,
                        onClick = { onDemodSelected(targetFmMode) },
                        modifier = Modifier.weight(1f),
                        testTag = "demod_nfm_button"
                    )
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(30.dp)
                            .background(PillBorder)
                    )
                    InspectorDemodSegment(
                        label = "AM",
                        selected = uiState.demodMode == DemodMode.AM || uiState.demodMode == DemodMode.OOK,
                        onClick = { onDemodSelected(DemodMode.AM) },
                        modifier = Modifier.weight(1f),
                        testTag = "demod_am_button"
                    )
                }

                val rec = uiState.recordingState.isRecording
                Row(
                    modifier = Modifier
                        .weight(1.1f)
                        .height(30.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (rec) RecordCoral.copy(alpha = 0.22f) else WarmPillSurface)
                        .border(
                            1.dp,
                            if (rec) RecordCoral else PillBorder,
                            RoundedCornerShape(8.dp)
                        )
                        .clickable(onClick = onToggleRecording)
                        .padding(horizontal = 6.dp)
                        .testTag("record_iq_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(RecordCoral)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (rec) {
                            "${uiState.recordingState.bytesWritten / 1024}K"
                        } else {
                            "REC IQ"
                        },
                        style = TabularMonoStyle.copy(
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (rec) RecordCoral else TextPrimary
                        ),
                        maxLines = 1
                    )
                }
            }

            // Compact Audio Volume Slider Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                    contentDescription = "Audio volume",
                    tint = if (uiState.demodMode != DemodMode.OFF) SoftPeach else TextSecondary,
                    modifier = Modifier.size(15.dp)
                )
                CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 24.dp) {
                    Slider(
                        value = uiState.audioVolume,
                        onValueChange = onVolumeChange,
                        valueRange = 0f..1f,
                        thumb = {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .clip(CircleShape)
                                    .background(TextPrimary)
                                    .border(1.5.dp, SoftPeach, CircleShape)
                            )
                        },
                        track = { sliderState ->
                            SliderDefaults.Track(
                                sliderState = sliderState,
                                colors = SliderDefaults.colors(
                                    activeTrackColor = SoftPeach,
                                    inactiveTrackColor = PillBorder
                                ),
                                modifier = Modifier.height(4.dp),
                                drawStopIndicator = null,
                                thumbTrackGapSize = 0.dp
                            )
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(22.dp)
                            .testTag("audio_volume_slider")
                    )
                }
            }
        }

        // BOTTOM CARD: Ask RF Copilot Preview (Soft Peach -> Terracotta gradient border)
        val copilotBorderBrush = Brush.linearGradient(
            colors = listOf(SoftPeach, TerracottaAccent)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(MutedSlateSurface, PlotDarkBg)
                    )
                )
                .border(1.2.dp, copilotBorderBrush, RoundedCornerShape(12.dp))
                .clickable(onClick = onOpenCopilot)
                .padding(horizontal = 10.dp, vertical = 7.dp)
                .testTag("ask_copilot_preview_card"),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.label_ask_copilot),
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 12.5.sp,
                    color = TextPrimary
                )
                Spacer(Modifier.width(5.dp))
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = SoftPeach,
                    modifier = Modifier.size(13.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .height(24.dp)
                        .background(TerracottaAccent)
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    text = uiState.copilotPreviewSnippet,
                    fontFamily = InterFontFamily,
                    fontSize = 10.5.sp,
                    lineHeight = 13.sp,
                    color = TextPrimary.copy(alpha = 0.90f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(30.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(WarmPillSurface)
                    .border(1.dp, PillBorder, RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenCopilot)
                    .padding(horizontal = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.placeholder_ask_copilot),
                    fontFamily = InterFontFamily,
                    fontSize = 11.sp,
                    color = TextSecondary
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Mic,
                        contentDescription = stringResource(R.string.cd_voice_input),
                        tint = TextSecondary,
                        modifier = Modifier
                            .size(15.dp)
                            .clickable(onClick = onVoiceInputClick)
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = stringResource(R.string.cd_send_prompt),
                        tint = SoftPeach,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun InspectorMetricTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(WarmPillSurface)
            .border(1.dp, PillBorder, RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            style = TabularMonoStyle.copy(
                fontSize = 8.sp,
                color = TextSecondary
            )
        )
        Text(
            text = value,
            style = TabularMonoStyle.copy(
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                color = TextPrimary
            ),
            maxLines = 1
        )
    }
}

@Composable
private fun InspectorDemodSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String
) {
    Box(
        modifier = modifier
            .height(30.dp)
            .background(if (selected) PeachGlow else Color.Transparent)
            .clickable(onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = TabularMonoStyle.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = if (selected) SoftPeach else TextPrimary
            )
        )
    }
}
