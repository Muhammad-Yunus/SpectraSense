package com.example.sdr.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Backspace
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.sdr.model.BandPreset
import com.example.sdr.model.HardwareMode
import com.example.ui.theme.CardBorder
import com.example.ui.theme.CharcoalBg
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.LiveGreen
import com.example.ui.theme.MutedSlateSurface
import com.example.ui.theme.PillBorder
import com.example.ui.theme.SoftPeach
import com.example.ui.theme.TabularMonoStyle
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmPillSurface
import java.util.Locale

@Composable
fun HardwareSelectorDialog(
    selectedMode: HardwareMode,
    usbConnected: Boolean,
    onSelectMode: (HardwareMode) -> Unit,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MutedSlateSurface,
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "RF Data Source",
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = TextPrimary
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close hardware dialog",
                            tint = TextSecondary
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                HardwareMode.entries.forEach { mode ->
                    val isSelected = mode == selectedMode
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 4.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(if (isSelected) WarmPillSurface else CharcoalBg)
                            .border(
                                1.dp,
                                if (isSelected) SoftPeach else PillBorder,
                                RoundedCornerShape(10.dp)
                            )
                            .clickable {
                                onSelectMode(mode)
                                onDismiss()
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                            .testTag("hw_option_${mode.name}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = mode.displayName,
                                    fontFamily = InterFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 13.sp,
                                    color = TextPrimary
                                )
                                if (usbConnected) {
                                    Spacer(Modifier.width(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .size(6.dp)
                                            .clip(CircleShape)
                                            .background(LiveGreen)
                                    )
                                }
                            }
                            Text(
                                text = mode.subtitle,
                                fontFamily = InterFontFamily,
                                fontSize = 11.sp,
                                color = TextSecondary
                            )
                        }
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Filled.CheckCircle,
                                contentDescription = "Active",
                                tint = SoftPeach,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))

                Button(
                    onClick = {
                        onSelectMode(selectedMode)
                        onDismiss()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = SoftPeach,
                        contentColor = CharcoalBg
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("dialog_connect_usb_button")
                ) {
                    Text(
                        text = "SCAN & CONNECT USB OTG",
                        style = TabularMonoStyle.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    )
                }
            }
        }
    }
}

@Composable
fun BandAndTuneDialog(
    activeBand: BandPreset,
    currentFreqHz: Long,
    onSelectBand: (BandPreset) -> Unit,
    onTuneCustomMhz: (Double) -> Unit,
    onDismiss: () -> Unit
) {
    var freqInput by remember(currentFreqHz) {
        mutableStateOf(String.format(Locale.US, "%.3f", currentFreqHz / 1_000_000.0))
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MutedSlateSurface,
            modifier = Modifier
                .fillMaxWidth(0.76f)
                .border(1.dp, CardBorder, RoundedCornerShape(14.dp))
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Band Presets & Direct Tune",
                        fontFamily = InterFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        color = TextPrimary
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close band selector",
                            tint = TextSecondary
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Left column: 6 Band Presets
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "QUICK BANDS",
                            style = TabularMonoStyle.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextSecondary
                            )
                        )
                        val rows = BandPreset.entries.chunked(2)
                        rows.forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                pair.forEach { preset ->
                                    val isSelected = preset == activeBand
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isSelected) WarmPillSurface else CharcoalBg)
                                            .border(
                                                1.dp,
                                                if (isSelected) SoftPeach else PillBorder,
                                                RoundedCornerShape(10.dp)
                                            )
                                            .clickable {
                                                onSelectBand(preset)
                                                onDismiss()
                                            }
                                            .padding(horizontal = 10.dp, vertical = 8.dp)
                                            .testTag("band_preset_${preset.name}"),
                                        verticalArrangement = Arrangement.Center
                                    ) {
                                        Text(
                                            text = preset.label,
                                            fontFamily = InterFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp,
                                            color = if (isSelected) SoftPeach else TextPrimary
                                        )
                                        Text(
                                            text = String.format(
                                                Locale.US,
                                                "%.1f–%.1fM",
                                                preset.startHz / 1_000_000.0,
                                                preset.endHz / 1_000_000.0
                                            ),
                                            style = TabularMonoStyle.copy(
                                                fontSize = 10.sp,
                                                color = TextSecondary
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // Right column: Quick-Tune Keypad (MHz)
                    var invalidRangeError by remember { mutableStateOf(false) }
                    Column(
                        modifier = Modifier.weight(0.95f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = if (invalidRangeError) "VALID RANGE: 0.5 – 1766.0 MHz" else "DIRECT TUNE (MHz)",
                            style = TabularMonoStyle.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (invalidRangeError) com.example.ui.theme.AlertCrimson else TextSecondary
                            )
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(CharcoalBg)
                                .border(
                                    1.dp,
                                    if (invalidRangeError) com.example.ui.theme.AlertCrimson else SoftPeach,
                                    RoundedCornerShape(10.dp)
                                )
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = "${freqInput.ifEmpty { "0" }} MHz",
                                style = TabularMonoStyle.copy(
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = SoftPeach
                                )
                            )
                        }

                        val keypadRows = listOf(
                            listOf("1", "2", "3"),
                            listOf("4", "5", "6"),
                            listOf("7", "8", "9"),
                            listOf(".", "0", "DEL")
                        )
                        keypadRows.forEach { keys ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                keys.forEach { key ->
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .height(40.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(WarmPillSurface)
                                            .border(1.dp, PillBorder, RoundedCornerShape(8.dp))
                                            .clickable {
                                                invalidRangeError = false
                                                freqInput = when (key) {
                                                    "DEL" -> if (freqInput.isNotEmpty()) freqInput.dropLast(1) else ""
                                                    "." -> if ('.' in freqInput) freqInput else "$freqInput."
                                                    else -> if (freqInput.length < 10) "$freqInput$key" else freqInput
                                                }
                                            },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (key == "DEL") {
                                            Icon(
                                                imageVector = Icons.AutoMirrored.Filled.Backspace,
                                                contentDescription = "Backspace",
                                                tint = TextSecondary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        } else {
                                            Text(
                                                text = key,
                                                style = TabularMonoStyle.copy(
                                                    fontSize = 14.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = TextPrimary
                                                )
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Button(
                            onClick = {
                                val parsed = freqInput.toDoubleOrNull()
                                if (parsed != null && parsed in 0.5..1766.0) {
                                    invalidRangeError = false
                                    onTuneCustomMhz(parsed)
                                    onDismiss()
                                } else {
                                    invalidRangeError = true
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = SoftPeach,
                                contentColor = CharcoalBg
                            ),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("tune_confirm_button")
                        ) {
                            Text(
                                text = "TUNE FREQUENCY",
                                style = TabularMonoStyle.copy(
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            )
                        }
                    }
                }
            }
        }
    }
}
