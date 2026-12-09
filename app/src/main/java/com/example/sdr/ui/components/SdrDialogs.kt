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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp)
            ) {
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

private enum class SpanInputMode {
    CENTER_OFFSET,
    START_STOP
}

private enum class ActiveSpanField {
    PRIMARY,
    SECONDARY
}

@Composable
fun SweepSpanDialog(
    activeBand: BandPreset,
    spanStartHz: Long,
    spanEndHz: Long,
    cursorFreqHz: Long,
    nativeBandwidthHz: Long,
    onApplyCenterAndOffsetMhz: (centerMhz: Double, halfSpanMhz: Double) -> Unit,
    onApplyStartStopMhz: (startMhz: Double, stopMhz: Double) -> Unit,
    onDismiss: () -> Unit
) {
    val initialCenterMhz = ((spanStartHz + spanEndHz) / 2.0) / 1_000_000.0
    val initialHalfMhz = ((spanEndHz - spanStartHz) / 2.0) / 1_000_000.0

    var inputMode by remember { mutableStateOf(SpanInputMode.CENTER_OFFSET) }
    var activeField by remember { mutableStateOf(ActiveSpanField.PRIMARY) }

    var centerInput by remember(spanStartHz, spanEndHz) {
        mutableStateOf(String.format(Locale.US, "%.3f", initialCenterMhz))
    }
    var halfSpanInput by remember(spanStartHz, spanEndHz) {
        mutableStateOf(String.format(Locale.US, "%.2f", initialHalfMhz))
    }
    var startInput by remember(spanStartHz) {
        mutableStateOf(String.format(Locale.US, "%.3f", spanStartHz / 1_000_000.0))
    }
    var stopInput by remember(spanEndHz) {
        mutableStateOf(String.format(Locale.US, "%.3f", spanEndHz / 1_000_000.0))
    }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    val nativeHalfMhz = (nativeBandwidthHz / 2.0) / 1_000_000.0

    // Live preview calculation
    val previewRange: Pair<Double, Double>? = if (inputMode == SpanInputMode.CENTER_OFFSET) {
        val c = centerInput.toDoubleOrNull()
        val h = halfSpanInput.toDoubleOrNull()
        if (c != null && h != null && h >= 0.1 && c in 0.6..1765.9) {
            (c - h).coerceAtLeast(0.5) to (c + h).coerceAtMost(1766.0)
        } else null
    } else {
        val s = startInput.toDoubleOrNull()
        val e = stopInput.toDoubleOrNull()
        if (s != null && e != null && s >= 0.5 && e <= 1766.0 && e - s >= 0.2) {
            s to e
        } else null
    }

    val previewSpanMhz = previewRange?.let { (s, e) -> (e - s).coerceAtLeast(0.0) } ?: 0.0
    val previewHops = when {
        previewSpanMhz <= 0.0 -> 0
        previewSpanMhz * 1_000_000.0 <= nativeBandwidthHz -> 1
        else -> (((previewSpanMhz * 1_000_000.0 + 1_999_999.0) / 2_000_000.0).toInt()).coerceIn(1, 64)
    }

    fun applyQuickWidth(totalWidthMhz: Double, useBandCenter: Boolean = false) {
        errorMessage = null
        val targetCenterMhz = if (useBandCenter) {
            activeBand.defaultCenterHz / 1_000_000.0
        } else if (inputMode == SpanInputMode.CENTER_OFFSET) {
            centerInput.toDoubleOrNull() ?: (cursorFreqHz / 1_000_000.0)
        } else {
            val s = startInput.toDoubleOrNull()
            val e = stopInput.toDoubleOrNull()
            if (s != null && e != null && e > s) (s + e) / 2.0 else (cursorFreqHz / 1_000_000.0)
        }
        val half = (totalWidthMhz / 2.0).coerceIn(0.1, 50.0)
        val s = (targetCenterMhz - half).coerceAtLeast(0.5)
        val e = (targetCenterMhz + half).coerceAtMost(1766.0)
        centerInput = String.format(Locale.US, "%.3f", targetCenterMhz)
        halfSpanInput = String.format(Locale.US, "%.2f", half)
        startInput = String.format(Locale.US, "%.3f", s)
        stopInput = String.format(Locale.US, "%.3f", e)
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
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "Sweep Width & Span",
                            fontFamily = InterFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                            color = TextPrimary
                        )
                        Text(
                            text = if (previewRange != null) {
                                val hopNote = if (previewHops <= 1) "1 hop (Native BW)" else "$previewHops hops"
                                String.format(
                                    Locale.US,
                                    "%.2f–%.2f MHz • Width %.2f MHz • %s",
                                    previewRange.first,
                                    previewRange.second,
                                    previewSpanMhz,
                                    hopNote
                                )
                            } else {
                                "Set valid range (0.2–100 MHz within 0.5–1766 MHz)"
                            },
                            style = TabularMonoStyle.copy(
                                fontSize = 10.5.sp,
                                color = if (previewHops <= 1 && previewRange != null) SoftPeach else TextSecondary
                            )
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = "Close sweep span dialog",
                            tint = TextSecondary
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Left Column: Mode Switch + Two Input Boxes + Quick Width Chips
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // Mode Tabs: CENTER ± | START - STOP
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp)
                                .clip(RoundedCornerShape(9.dp))
                                .background(CharcoalBg)
                                .border(1.dp, PillBorder, RoundedCornerShape(9.dp))
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            SpanModeTab(
                                label = "CENTER ± SPAN",
                                selected = inputMode == SpanInputMode.CENTER_OFFSET,
                                onClick = {
                                    errorMessage = null
                                    if (inputMode != SpanInputMode.CENTER_OFFSET) {
                                        val s = startInput.toDoubleOrNull()
                                        val e = stopInput.toDoubleOrNull()
                                        if (s != null && e != null && e > s) {
                                            centerInput = String.format(Locale.US, "%.3f", (s + e) / 2.0)
                                            halfSpanInput = String.format(Locale.US, "%.2f", (e - s) / 2.0)
                                        }
                                        inputMode = SpanInputMode.CENTER_OFFSET
                                        activeField = ActiveSpanField.PRIMARY
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                testTag = "span_mode_center_tab"
                            )
                            SpanModeTab(
                                label = "START – STOP",
                                selected = inputMode == SpanInputMode.START_STOP,
                                onClick = {
                                    errorMessage = null
                                    if (inputMode != SpanInputMode.START_STOP) {
                                        val c = centerInput.toDoubleOrNull()
                                        val h = halfSpanInput.toDoubleOrNull()
                                        if (c != null && h != null && h > 0.0) {
                                            startInput = String.format(Locale.US, "%.3f", (c - h).coerceAtLeast(0.5))
                                            stopInput = String.format(Locale.US, "%.3f", (c + h).coerceAtMost(1766.0))
                                        }
                                        inputMode = SpanInputMode.START_STOP
                                        activeField = ActiveSpanField.PRIMARY
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                testTag = "span_mode_start_stop_tab"
                            )
                        }

                        if (inputMode == SpanInputMode.CENTER_OFFSET) {
                            SpanValueFieldCard(
                                label = "CENTER FREQ (MHz)",
                                valueText = centerInput.ifEmpty { "0" },
                                unit = "MHz",
                                isActive = activeField == ActiveSpanField.PRIMARY,
                                isError = errorMessage != null,
                                onClick = { activeField = ActiveSpanField.PRIMARY },
                                testTag = "span_center_field"
                            )
                            SpanValueFieldCard(
                                label = "HALF-SPAN / ± OFFSET (MHz)",
                                valueText = "± ${halfSpanInput.ifEmpty { "0" }}",
                                unit = "MHz",
                                isActive = activeField == ActiveSpanField.SECONDARY,
                                isError = errorMessage != null,
                                onClick = { activeField = ActiveSpanField.SECONDARY },
                                testTag = "span_half_field"
                            )
                        } else {
                            SpanValueFieldCard(
                                label = "START FREQ (MHz)",
                                valueText = startInput.ifEmpty { "0" },
                                unit = "MHz",
                                isActive = activeField == ActiveSpanField.PRIMARY,
                                isError = errorMessage != null,
                                onClick = { activeField = ActiveSpanField.PRIMARY },
                                testTag = "span_start_field"
                            )
                            SpanValueFieldCard(
                                label = "STOP FREQ (MHz)",
                                valueText = stopInput.ifEmpty { "0" },
                                unit = "MHz",
                                isActive = activeField == ActiveSpanField.SECONDARY,
                                isError = errorMessage != null,
                                onClick = { activeField = ActiveSpanField.SECONDARY },
                                testTag = "span_stop_field"
                            )
                        }

                        Text(
                            text = errorMessage ?: "QUICK SWEEP WIDTH PRESETS",
                            style = TabularMonoStyle.copy(
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (errorMessage != null) com.example.ui.theme.AlertCrimson else TextSecondary
                            )
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            QuickWidthChip(
                                label = "2.4M RTL BW",
                                highlighted = previewHops == 1 && kotlin.math.abs(previewSpanMhz - nativeHalfMhz * 2.0) < 0.05,
                                onClick = { applyQuickWidth(nativeHalfMhz * 2.0) },
                                modifier = Modifier.weight(1.35f),
                                testTag = "span_preset_rtl_bw"
                            )
                            QuickWidthChip(
                                label = "4M",
                                highlighted = kotlin.math.abs(previewSpanMhz - 4.0) < 0.05,
                                onClick = { applyQuickWidth(4.0) },
                                modifier = Modifier.weight(0.75f),
                                testTag = "span_preset_4m"
                            )
                            QuickWidthChip(
                                label = "10M",
                                highlighted = kotlin.math.abs(previewSpanMhz - 10.0) < 0.05,
                                onClick = { applyQuickWidth(10.0) },
                                modifier = Modifier.weight(0.8f),
                                testTag = "span_preset_10m"
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            QuickWidthChip(
                                label = "20M",
                                highlighted = kotlin.math.abs(previewSpanMhz - 20.0) < 0.05,
                                onClick = { applyQuickWidth(20.0) },
                                modifier = Modifier.weight(1f),
                                testTag = "span_preset_20m"
                            )
                            QuickWidthChip(
                                label = "Full ${activeBand.label}",
                                highlighted = false,
                                onClick = {
                                    errorMessage = null
                                    val bandStartMhz = activeBand.startHz / 1_000_000.0
                                    val bandEndMhz = activeBand.endHz / 1_000_000.0
                                    startInput = String.format(Locale.US, "%.3f", bandStartMhz)
                                    stopInput = String.format(Locale.US, "%.3f", bandEndMhz)
                                    centerInput = String.format(Locale.US, "%.3f", (bandStartMhz + bandEndMhz) / 2.0)
                                    halfSpanInput = String.format(Locale.US, "%.2f", (bandEndMhz - bandStartMhz) / 2.0)
                                },
                                modifier = Modifier.weight(1.6f),
                                testTag = "span_preset_full_band"
                            )
                        }
                    }

                    // Right Column: Numeric Keypad + APPLY SWEEP button
                    Column(
                        modifier = Modifier.weight(0.9f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        fun updateActiveInput(transform: (String) -> String) {
                            errorMessage = null
                            when (inputMode) {
                                SpanInputMode.CENTER_OFFSET -> {
                                    if (activeField == ActiveSpanField.PRIMARY) {
                                        centerInput = transform(centerInput)
                                    } else {
                                        halfSpanInput = transform(halfSpanInput)
                                    }
                                }
                                SpanInputMode.START_STOP -> {
                                    if (activeField == ActiveSpanField.PRIMARY) {
                                        startInput = transform(startInput)
                                    } else {
                                        stopInput = transform(stopInput)
                                    }
                                }
                            }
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
                                            .height(42.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(WarmPillSurface)
                                            .border(1.dp, PillBorder, RoundedCornerShape(8.dp))
                                            .clickable {
                                                updateActiveInput { cur ->
                                                    when (key) {
                                                        "DEL" -> if (cur.isNotEmpty()) cur.dropLast(1) else ""
                                                        "." -> if ('.' in cur) cur else "$cur."
                                                        else -> if (cur.length < 10) "$cur$key" else cur
                                                    }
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
                                if (inputMode == SpanInputMode.CENTER_OFFSET) {
                                    val c = centerInput.toDoubleOrNull()
                                    val h = halfSpanInput.toDoubleOrNull()
                                    if (c == null || h == null || c !in 0.6..1765.9 || h !in 0.1..50.0) {
                                        errorMessage = "CENTER: 0.6–1765.9 MHz • ±: 0.1–50 MHz"
                                    } else {
                                        onApplyCenterAndOffsetMhz(c, h)
                                        onDismiss()
                                    }
                                } else {
                                    val s = startInput.toDoubleOrNull()
                                    val e = stopInput.toDoubleOrNull()
                                    if (s == null || e == null || s < 0.5 || e > 1766.0 || (e - s) < 0.2 || (e - s) > 100.0) {
                                        errorMessage = "START < STOP • SPAN 0.2–100 MHz"
                                    } else {
                                        onApplyStartStopMhz(s, e)
                                        onDismiss()
                                    }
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
                                .testTag("span_apply_button")
                        ) {
                            Text(
                                text = "APPLY SWEEP",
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

@Composable
private fun SpanModeTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String
) {
    Box(
        modifier = modifier
            .height(30.dp)
            .clip(RoundedCornerShape(7.dp))
            .background(if (selected) SoftPeach else CharcoalBg)
            .clickable(onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = TabularMonoStyle.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = if (selected) CharcoalBg else TextSecondary
            ),
            maxLines = 1
        )
    }
}

@Composable
private fun SpanValueFieldCard(
    label: String,
    valueText: String,
    unit: String,
    isActive: Boolean,
    isError: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val borderColor = when {
        isError -> com.example.ui.theme.AlertCrimson
        isActive -> SoftPeach
        else -> PillBorder
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(CharcoalBg)
            .border(if (isActive) 1.5.dp else 1.dp, borderColor, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp)
            .testTag(testTag)
    ) {
        Text(
            text = label,
            style = TabularMonoStyle.copy(
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                color = if (isActive) SoftPeach else TextSecondary
            )
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = valueText,
                style = TabularMonoStyle.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (isActive) SoftPeach else TextPrimary
                ),
                maxLines = 1
            )
            Text(
                text = unit,
                style = TabularMonoStyle.copy(
                    fontSize = 11.sp,
                    color = TextSecondary
                )
            )
        }
    }
}

@Composable
private fun QuickWidthChip(
    label: String,
    highlighted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    testTag: String
) {
    Box(
        modifier = modifier
            .height(36.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (highlighted) WarmPillSurface else CharcoalBg)
            .border(
                1.dp,
                if (highlighted) SoftPeach else PillBorder,
                RoundedCornerShape(8.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = TabularMonoStyle.copy(
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
                color = if (highlighted) SoftPeach else TextPrimary
            ),
            maxLines = 1
        )
    }
}
