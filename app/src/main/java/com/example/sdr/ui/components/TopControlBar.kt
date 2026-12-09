package com.example.sdr.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryFull
import androidx.compose.material.icons.filled.BatteryStd
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.sdr.model.OperatingMode
import com.example.sdr.ui.SdrUiState
import com.example.ui.theme.AlertCrimson
import com.example.ui.theme.CharcoalBg
import com.example.ui.theme.GridLineColor
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.LiveGreen
import com.example.ui.theme.MutedSlateSurface
import com.example.ui.theme.PillBorder
import com.example.ui.theme.RecordCoral
import com.example.ui.theme.SoftPeach
import com.example.ui.theme.TabularMonoStyle
import com.example.ui.theme.TerracottaAccent
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmPillSurface
import java.util.Locale

@Composable
fun TopControlBar(
    uiState: SdrUiState,
    onHardwareClick: () -> Unit,
    onSpanClick: () -> Unit,
    onBandsClick: () -> Unit,
    onModeSelected: (OperatingMode) -> Unit,
    onToggleStreaming: () -> Unit,
    onGainChipClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth().background(CharcoalBg)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(46.dp)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            // Left Group: Hardware Selector Chip + Frequency Span (SPAN popup) + BANDS pill
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(WarmPillSurface)
                        .border(1.dp, PillBorder, RoundedCornerShape(10.dp))
                        .clickable(onClick = onHardwareClick)
                        .padding(horizontal = 8.dp)
                        .testTag("hardware_selector_chip"),
                    contentAlignment = Alignment.Center
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = uiState.hardwareStatusTag,
                            style = TabularMonoStyle.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                color = TextPrimary
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(Modifier.width(3.dp))
                        Icon(
                            imageVector = Icons.Filled.KeyboardArrowDown,
                            contentDescription = "Select SDR hardware",
                            tint = TextSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 4.dp)
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(if (uiState.usbConnected) LiveGreen else TextMuted)
                    )
                }

                val spanHz = (uiState.spanEndHz - uiState.spanStartHz).coerceAtLeast(1L)
                val spanLabel = if (uiState.operatingMode == OperatingMode.SWEEP) {
                    val fmt = if (spanHz <= 6_000_000L) "%.2f - %.2fM" else "%.1f - %.1fM"
                    String.format(
                        Locale.US,
                        fmt,
                        uiState.spanStartHz / 1_000_000.0,
                        uiState.spanEndHz / 1_000_000.0
                    )
                } else {
                    String.format(
                        Locale.US,
                        "%.3fM LOCK",
                        uiState.cursorFreqHz / 1_000_000.0
                    )
                }

                Row(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(WarmPillSurface)
                        .border(1.dp, PillBorder, RoundedCornerShape(10.dp))
                        .padding(start = 8.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxHeight()
                            .clickable(onClick = onSpanClick)
                            .padding(vertical = 4.dp)
                            .testTag("sweep_span_chip"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = spanLabel,
                            style = TabularMonoStyle.copy(
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Medium,
                                color = TextPrimary
                            ),
                            maxLines = 1
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .border(1.dp, SoftPeach.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                                .padding(horizontal = 5.dp, vertical = 2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = stringResource(R.string.label_span),
                                fontFamily = InterFontFamily,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                                color = SoftPeach
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(7.dp))
                            .background(SoftPeach)
                            .clickable(onClick = onBandsClick)
                            .padding(horizontal = 7.dp, vertical = 4.dp)
                            .testTag("bands_chip"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.label_bands),
                            fontFamily = InterFontFamily,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = CharcoalBg
                        )
                    }
                }
            }

            // Center Mode Segmented Switch: SWEEP | LOCK
            Row(
                modifier = Modifier
                    .height(34.dp)
                    .clip(RoundedCornerShape(17.dp))
                    .background(MutedSlateSurface)
                    .border(1.dp, PillBorder, RoundedCornerShape(17.dp))
                    .padding(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OperatingModeSegment(
                    label = stringResource(R.string.mode_sweep),
                    selected = uiState.operatingMode == OperatingMode.SWEEP,
                    onClick = { onModeSelected(OperatingMode.SWEEP) },
                    testTag = "mode_sweep_button"
                )
                OperatingModeSegment(
                    label = stringResource(R.string.mode_lock),
                    selected = uiState.operatingMode == OperatingMode.LOCK,
                    onClick = { onModeSelected(OperatingMode.LOCK) },
                    testTag = "mode_lock_button"
                )
            }

            // Right Status: START/STOP Streaming + GAIN + ADC indicator + USB + Battery
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                val isActivelyStreaming = uiState.usbConnected && uiState.isStreaming
                val streamBg by animateColorAsState(
                    targetValue = when {
                        isActivelyStreaming -> RecordCoral.copy(alpha = 0.20f)
                        uiState.usbConnected -> SoftPeach
                        else -> WarmPillSurface
                    },
                    label = "streamToggleBg"
                )
                val streamBorder = when {
                    isActivelyStreaming -> RecordCoral
                    uiState.usbConnected -> SoftPeach
                    else -> PillBorder
                }
                val streamContentColor = when {
                    isActivelyStreaming -> RecordCoral
                    uiState.usbConnected -> CharcoalBg
                    else -> SoftPeach
                }

                Row(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(streamBg)
                        .border(1.dp, streamBorder, RoundedCornerShape(10.dp))
                        .clickable(onClick = onToggleStreaming)
                        .padding(horizontal = 9.dp)
                        .testTag("stream_toggle_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (isActivelyStreaming) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                        contentDescription = stringResource(R.string.cd_stream_toggle),
                        tint = streamContentColor,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = stringResource(
                            if (isActivelyStreaming) R.string.action_stop_stream else R.string.action_start_stream
                        ),
                        style = TabularMonoStyle.copy(
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = streamContentColor
                        ),
                        maxLines = 1
                    )
                }

                val isClip = uiState.signalMetrics.adcClipping
                Row(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(WarmPillSurface)
                        .border(
                            1.dp,
                            if (isClip) AlertCrimson else PillBorder,
                            RoundedCornerShape(10.dp)
                        )
                        .clickable(onClick = onGainChipClick)
                        .padding(horizontal = 8.dp)
                        .testTag("top_gain_pill"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "GAIN ",
                                style = TabularMonoStyle.copy(
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = TextPrimary
                                )
                            )
                            Text(
                                text = "${uiState.gainDb.toInt()}dB",
                                style = TabularMonoStyle.copy(
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SoftPeach
                                )
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(5.dp)
                                    .clip(CircleShape)
                                    .background(if (isClip) AlertCrimson else TerracottaAccent)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (isClip) "ADC CLIP" else "ADC OK",
                                style = TabularMonoStyle.copy(
                                    fontSize = 8.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isClip) AlertCrimson else TerracottaAccent
                                )
                            )
                        }
                    }
                }

                Icon(
                    imageVector = Icons.Filled.Usb,
                    contentDescription = stringResource(R.string.cd_usb_status),
                    tint = if (uiState.usbConnected) SoftPeach else TextSecondary,
                    modifier = Modifier
                        .size(19.dp)
                        .clickable(onClick = onHardwareClick)
                )

                Icon(
                    imageVector = if (uiState.batteryLevelPct > 85) Icons.Filled.BatteryFull else Icons.Filled.BatteryStd,
                    contentDescription = stringResource(R.string.cd_battery_status),
                    tint = TextSecondary,
                    modifier = Modifier.size(17.dp)
                )
            }
        }
        HorizontalDivider(thickness = 1.dp, color = GridLineColor)
    }
}

@Composable
private fun OperatingModeSegment(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) SoftPeach else Color.Transparent,
        label = "modeSegmentBg"
    )
    val textColor by animateColorAsState(
        targetValue = if (selected) CharcoalBg else TextSecondary,
        label = "modeSegmentText"
    )

    Box(
        modifier = Modifier
            .fillMaxHeight()
            .clip(RoundedCornerShape(14.dp))
            .background(bgColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            fontFamily = InterFontFamily,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = textColor
        )
    }
}
