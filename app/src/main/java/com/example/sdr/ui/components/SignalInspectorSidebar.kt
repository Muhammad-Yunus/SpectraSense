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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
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
import com.example.ui.theme.AmberGold
import com.example.ui.theme.CardBorder
import com.example.ui.theme.CyanGlow
import com.example.ui.theme.ElectricCyan
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.LiveGreen
import com.example.ui.theme.PillBorder
import com.example.ui.theme.PillSurface
import com.example.ui.theme.RecordCoral
import com.example.ui.theme.TabularMonoStyle
import com.example.ui.theme.TechSlateSurface
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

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
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // TOP CARD: Signal Inspector
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .background(TechSlateSurface)
                .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Header
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.CellTower,
                    contentDescription = "Detected modulation",
                    tint = ElectricCyan,
                    modifier = Modifier.size(22.dp)
                )
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (hasStream) "${metrics.modulation.label} " else "NO SIGNAL ",
                            style = TabularMonoStyle.copy(
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (hasStream) ElectricCyan else TextSecondary
                            )
                        )
                        Text(
                            text = if (hasStream) "• ${metrics.confidencePct}%" else "• USB OFF",
                            style = TabularMonoStyle.copy(
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (hasStream) AmberGold else TextSecondary
                            )
                        )
                    }
                    Text(
                        text = stringResource(R.string.label_signal_inspector),
                        fontFamily = InterFontFamily,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Medium,
                        letterSpacing = 0.6.sp,
                        color = TextSecondary
                    )
                }
            }

            // 2x2 Real DSP Metrics Grid
            val obwText = if (!hasStream) "--" else if (metrics.obwHz >= 1000.0) {
                String.format(Locale.US, "%.1f kHz", metrics.obwHz / 1000.0)
            } else {
                String.format(Locale.US, "%.0f Hz", metrics.obwHz)
            }
            val snrText = if (!hasStream) "--" else String.format(Locale.US, "+%.0f dB", metrics.snrDb)
            val paprText = if (!hasStream) "--" else String.format(Locale.US, "%.1f dB", metrics.paprDb)
            val dutyText = if (!hasStream) "--" else String.format(Locale.US, "%.0f%%", metrics.dutyCyclePct)

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    InspectorMetricTile("OBW:", obwText, Modifier.weight(1f))
                    InspectorMetricTile("SNR:", snrText, Modifier.weight(1f))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    InspectorMetricTile("PAPR:", paprText, Modifier.weight(1f))
                    InspectorMetricTile("DUTY:", dutyText, Modifier.weight(1f))
                }
            }

            // Gain Control Section
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = String.format(Locale.US, "+%.1f dB", uiState.gainDb),
                    style = TabularMonoStyle.copy(
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(PillSurface)
                            .border(1.dp, PillBorder, RoundedCornerShape(8.dp))
                            .clickable { onStepGain(-1.0f) }
                            .testTag("gain_minus_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Remove,
                            contentDescription = stringResource(R.string.cd_gain_decrease),
                            tint = TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Slider(
                        value = uiState.gainDb,
                        onValueChange = onGainChange,
                        valueRange = 0f..49.6f,
                        colors = SliderDefaults.colors(
                            thumbColor = TextPrimary,
                            activeTrackColor = ElectricCyan,
                            inactiveTrackColor = PillBorder
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(28.dp)
                            .testTag("gain_slider")
                    )

                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(40.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(PillSurface)
                            .border(1.dp, PillBorder, RoundedCornerShape(8.dp))
                            .clickable { onStepGain(1.0f) }
                            .testTag("gain_plus_button"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = stringResource(R.string.cd_gain_increase),
                            tint = TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (metrics.adcClipping) AlertCrimson else LiveGreen)
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = if (metrics.adcClipping) {
                            "ADC CLIPPING DETECTED"
                        } else {
                            "ADC OK (NO CLIPPING)"
                        },
                        style = TabularMonoStyle.copy(
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (metrics.adcClipping) AlertCrimson else TextSecondary
                        )
                    )
                }
            }

            // Demodulation & Recording Row + Volume Slider
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Joined NFM | AM segmented control matching reference mockup
                    Row(
                        modifier = Modifier
                            .weight(1.8f)
                            .height(38.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(PillSurface)
                            .border(1.dp, PillBorder, RoundedCornerShape(9.dp))
                    ) {
                        InspectorDemodSegment(
                            label = "NFM",
                            selected = uiState.demodMode == DemodMode.NFM,
                            onClick = { onDemodSelected(DemodMode.NFM) },
                            modifier = Modifier.weight(1f),
                            testTag = "demod_nfm_button"
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(38.dp)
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
                            .height(38.dp)
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (rec) RecordCoral.copy(alpha = 0.22f) else PillSurface)
                            .border(
                                1.dp,
                                if (rec) RecordCoral else PillBorder,
                                RoundedCornerShape(9.dp)
                            )
                            .clickable(onClick = onToggleRecording)
                            .padding(horizontal = 8.dp)
                            .testTag("record_iq_button"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(RecordCoral)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (rec) {
                                "${uiState.recordingState.bytesWritten / 1024}K"
                            } else {
                                "REC IQ"
                            },
                            style = TabularMonoStyle.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (rec) RecordCoral else TextPrimary
                            ),
                            maxLines = 1
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = "Audio volume",
                        tint = if (uiState.demodMode != DemodMode.OFF) ElectricCyan else TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Slider(
                        value = uiState.audioVolume,
                        onValueChange = onVolumeChange,
                        valueRange = 0f..1f,
                        colors = SliderDefaults.colors(
                            thumbColor = TextPrimary,
                            activeTrackColor = ElectricCyan,
                            inactiveTrackColor = PillBorder
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .height(22.dp)
                            .testTag("audio_volume_slider")
                    )
                }
            }
        }

        // BOTTOM CARD: Ask RF Copilot Preview (Cyan-to-Violet gradient border matching mockup)
        val copilotBorderBrush = Brush.linearGradient(
            colors = listOf(ElectricCyan, Color(0xFF7B61FF))
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(
                    Brush.verticalGradient(
                        colors = listOf(TechSlateSurface, Color(0xFF0E1B26))
                    )
                )
                .border(1.2.dp, copilotBorderBrush, RoundedCornerShape(12.dp))
                .clickable(onClick = onOpenCopilot)
                .padding(horizontal = 12.dp, vertical = 9.dp)
                .testTag("ask_copilot_preview_card"),
            verticalArrangement = Arrangement.spacedBy(6.dp)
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
                    fontSize = 13.5.sp,
                    color = TextPrimary
                )
                Spacer(Modifier.width(5.dp))
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = AmberGold,
                    modifier = Modifier.size(14.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .height(28.dp)
                        .background(ElectricCyan)
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = uiState.copilotPreviewSnippet,
                    fontFamily = InterFontFamily,
                    fontSize = 11.sp,
                    lineHeight = 14.sp,
                    color = TextPrimary.copy(alpha = 0.92f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(PillSurface)
                    .border(1.dp, PillBorder, RoundedCornerShape(8.dp))
                    .clickable(onClick = onOpenCopilot)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.placeholder_ask_copilot),
                    fontFamily = InterFontFamily,
                    fontSize = 11.5.sp,
                    color = TextSecondary
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Mic,
                        contentDescription = stringResource(R.string.cd_voice_input),
                        tint = TextSecondary,
                        modifier = Modifier
                            .size(16.dp)
                            .clickable(onClick = onVoiceInputClick)
                    )
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = stringResource(R.string.cd_send_prompt),
                        tint = TextSecondary,
                        modifier = Modifier.size(16.dp)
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
            .clip(RoundedCornerShape(9.dp))
            .background(PillSurface)
            .border(1.dp, PillBorder, RoundedCornerShape(9.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            style = TabularMonoStyle.copy(
                fontSize = 9.5.sp,
                color = TextSecondary
            )
        )
        Spacer(Modifier.height(1.dp))
        Text(
            text = value,
            style = TabularMonoStyle.copy(
                fontSize = 15.sp,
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
            .height(38.dp)
            .background(if (selected) CyanGlow else Color.Transparent)
            .clickable(onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = TabularMonoStyle.copy(
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (selected) ElectricCyan else TextPrimary
            )
        )
    }
}
