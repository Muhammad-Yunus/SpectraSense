package com.example.sdr.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Usb
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.sdr.model.FrequencyStep
import com.example.sdr.model.SignalMetrics
import com.example.sdr.ui.SpectrumPlotState
import com.example.ui.theme.BaselineSlate
import com.example.ui.theme.CardBorder
import com.example.ui.theme.CharcoalBg
import com.example.ui.theme.GridLineColor
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.MutedSlateSurface
import com.example.ui.theme.PeachGlow
import com.example.ui.theme.PillBorder
import com.example.ui.theme.PlotDarkBg
import com.example.ui.theme.SoftPeach
import com.example.ui.theme.TabularMonoStyle
import com.example.ui.theme.TerracottaAccent
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmPillSurface
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SpectrumWaterfallViewport(
    spectrumState: SpectrumPlotState,
    cursorFreqHz: Long,
    frequencyStep: FrequencyStep,
    metrics: SignalMetrics,
    usbConnected: Boolean,
    isStreaming: Boolean,
    baseEnabled: Boolean,
    peakEnabled: Boolean,
    onToggleBase: () -> Unit,
    onTogglePeak: () -> Unit,
    onStepFrequency: (Int) -> Unit,
    onSelectFrequencyStep: (FrequencyStep) -> Unit,
    onCursorFractionChange: (Float) -> Unit,
    onScanUsbClick: () -> Unit,
    onResumeStreamingClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val spanHz = (spectrumState.spanEndHz - spectrumState.spanStartHz).coerceAtLeast(1L).toDouble()
    val cursorFrac = ((cursorFreqHz - spectrumState.spanStartHz).toDouble() / spanHz)
        .toFloat()
        .coerceIn(0f, 1f)

    val hasData = spectrumState.hasSignalData && usbConnected
    val psdBins = spectrumState.livePsd
    val cursorBinIdx = (cursorFrac * (psdBins.size - 1)).roundToInt().coerceIn(0, psdBins.size - 1)
    val cursorDb = psdBins[cursorBinIdx]

    val peakPath = remember { Path() }
    val livePath = remember { Path() }
    val fillPath = remember { Path() }
    val basePath = remember { Path() }
    val peakDashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(4f, 4f), 0f) }

    val yAxisWidth = 48.dp

    Column(
        modifier = modifier
            .fillMaxHeight()
            .padding(end = 2.dp)
    ) {
        // UPPER PLOT: Real-time PSD Spectrum (52% height)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.52f)
        ) {
            // Y-axis dBFS labels aligned with horizontal gridlines
            Column(
                modifier = Modifier
                    .width(yAxisWidth)
                    .fillMaxHeight()
                    .padding(top = 4.dp, bottom = 20.dp, end = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                listOf("0 dBFS", "-40 dBFS", "-80 dBFS", "-120 dBFS").forEach { label ->
                    Text(
                        text = label,
                        style = TabularMonoStyle.copy(
                            fontSize = 9.5.sp,
                            color = TextSecondary
                        ),
                        maxLines = 1
                    )
                }
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .clip(RoundedCornerShape(4.dp))
                        .background(CharcoalBg)
                        .border(1.dp, CardBorder, RoundedCornerShape(4.dp))
                        .pointerInput(Unit) {
                            detectTapGestures { offset ->
                                if (size.width > 0) {
                                    onCursorFractionChange((offset.x / size.width).coerceIn(0f, 1f))
                                }
                            }
                        }
                        .pointerInput(Unit) {
                            detectHorizontalDragGestures { change, _ ->
                                change.consume()
                                if (size.width > 0) {
                                    onCursorFractionChange(
                                        (change.position.x / size.width).coerceIn(0f, 1f)
                                    )
                                }
                            }
                        }
                        .testTag("psd_spectrum_plot")
                ) {
                    val plotWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                    val plotHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)

                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val w = size.width
                        val h = size.height

                        // Exact 4 horizontal intervals (0, -40, -80, -120) & 5 vertical intervals (6 X ticks)
                        for (row in 1..2) {
                            val y = h * (row / 3f)
                            drawLine(
                                color = GridLineColor,
                                start = Offset(0f, y),
                                end = Offset(w, y),
                                strokeWidth = 1.dp.toPx()
                            )
                        }
                        for (col in 1..4) {
                            val x = w * (col / 5f)
                            drawLine(
                                color = GridLineColor,
                                start = Offset(x, 0f),
                                end = Offset(x, h),
                                strokeWidth = 1.dp.toPx()
                            )
                        }

                        fun dbToY(db: Float): Float {
                            val norm = ((db - (-120f)) / 120f).coerceIn(0f, 1f)
                            return h * (1f - norm)
                        }

                        if (hasData) {
                            // Baseline Trace
                            val baseArr = spectrumState.baselinePsd
                            if (baseArr.isNotEmpty()) {
                                basePath.reset()
                                for (i in baseArr.indices) {
                                    val x = (i.toFloat() / (baseArr.size - 1)) * w
                                    val y = dbToY(baseArr[i])
                                    if (i == 0) basePath.moveTo(x, y) else basePath.lineTo(x, y)
                                }
                                drawPath(
                                    path = basePath,
                                    color = BaselineSlate.copy(alpha = 0.72f),
                                    style = Stroke(width = 1.1.dp.toPx())
                                )
                            }

                            // Peak Hold Dotted Trace
                            val peakArr = spectrumState.peakHoldPsd
                            if (peakEnabled && peakArr.isNotEmpty()) {
                                peakPath.reset()
                                for (i in peakArr.indices) {
                                    val x = (i.toFloat() / (peakArr.size - 1)) * w
                                    val y = dbToY(peakArr[i])
                                    if (i == 0) peakPath.moveTo(x, y) else peakPath.lineTo(x, y)
                                }
                                drawPath(
                                    path = peakPath,
                                    color = TerracottaAccent.copy(alpha = 0.92f),
                                    style = Stroke(
                                        width = 1.3.dp.toPx(),
                                        pathEffect = peakDashEffect
                                    )
                                )
                            }

                            // Live PSD Soft Peach Trace + Vertical Gradient Fill
                            if (psdBins.isNotEmpty()) {
                                livePath.reset()
                                fillPath.reset()
                                for (i in psdBins.indices) {
                                    val x = (i.toFloat() / (psdBins.size - 1)) * w
                                    val y = dbToY(psdBins[i])
                                    if (i == 0) {
                                        livePath.moveTo(x, y)
                                        fillPath.moveTo(x, h)
                                        fillPath.lineTo(x, y)
                                    } else {
                                        livePath.lineTo(x, y)
                                        fillPath.lineTo(x, y)
                                    }
                                }
                                fillPath.lineTo(w, h)
                                fillPath.close()

                                drawPath(
                                    path = fillPath,
                                    brush = Brush.verticalGradient(
                                        colors = listOf(
                                            SoftPeach.copy(alpha = 0.24f),
                                            Color.Transparent
                                        )
                                    )
                                )
                                drawPath(
                                    path = livePath,
                                    color = SoftPeach,
                                    style = Stroke(
                                        width = 1.8.dp.toPx(),
                                        cap = StrokeCap.Round,
                                        join = StrokeJoin.Round
                                    )
                                )
                            }
                        }

                        // Vertical Soft Peach Cursor Line with Glow
                        val cx = cursorFrac * w
                        drawLine(
                            color = SoftPeach.copy(alpha = 0.25f),
                            start = Offset(cx, 0f),
                            end = Offset(cx, h),
                            strokeWidth = 6.dp.toPx()
                        )
                        drawLine(
                            color = SoftPeach,
                            start = Offset(cx, 0f),
                            end = Offset(cx, h),
                            strokeWidth = 1.6.dp.toPx()
                        )

                        if (hasData) {
                            val cy = dbToY(cursorDb)
                            drawCircle(
                                color = SoftPeach.copy(alpha = 0.35f),
                                radius = 7.dp.toPx(),
                                center = Offset(cx, cy)
                            )
                            drawCircle(
                                color = SoftPeach,
                                radius = 3.8.dp.toPx(),
                                center = Offset(cx, cy)
                            )
                        }
                    }

                    // Top-left floating [BASE] and [PEAK] pills
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FloatingPlotToggle(
                            text = "[BASE]",
                            active = baseEnabled,
                            activeColor = SoftPeach,
                            onClick = onToggleBase,
                            testTag = "toggle_base_button"
                        )
                        FloatingPlotToggle(
                            text = "[PEAK]",
                            active = peakEnabled,
                            activeColor = TerracottaAccent,
                            onClick = onTogglePeak,
                            testTag = "toggle_peak_button"
                        )
                    }

                    // Top-right floating Frequency Stepper: [◀] [100 kHz ▾] [▶]
                    FrequencyStepCapsule(
                        frequencyStep = frequencyStep,
                        onStepDown = { onStepFrequency(-1) },
                        onStepUp = { onStepFrequency(1) },
                        onSelectStep = onSelectFrequencyStep,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                    )

                    if (!usbConnected) {
                        // Honest USB hardware standby prompt (no fake curve)
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MutedSlateSurface.copy(alpha = 0.94f))
                                .border(1.dp, PillBorder, RoundedCornerShape(10.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Usb,
                                    contentDescription = null,
                                    tint = SoftPeach,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "RTL-SDR USB Hardware Required",
                                    fontFamily = InterFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 12.sp,
                                    color = TextPrimary
                                )
                            }
                            Text(
                                text = "Connect an RTL-SDR V3 or V4 dongle via USB OTG to stream live I/Q samples.",
                                fontFamily = InterFontFamily,
                                fontSize = 10.5.sp,
                                color = TextSecondary
                            )
                            Button(
                                onClick = onScanUsbClick,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SoftPeach,
                                    contentColor = CharcoalBg
                                ),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .height(34.dp)
                                    .testTag("scan_usb_button")
                            ) {
                                Text(
                                    text = "SCAN & CONNECT USB",
                                    style = TabularMonoStyle.copy(
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                            }
                        }
                    } else if (!isStreaming && !hasData) {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .clip(RoundedCornerShape(10.dp))
                                .background(MutedSlateSurface.copy(alpha = 0.94f))
                                .border(1.dp, PillBorder, RoundedCornerShape(10.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "Streaming Stopped",
                                fontFamily = InterFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 12.sp,
                                color = TextPrimary
                            )
                            Button(
                                onClick = onResumeStreamingClick,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = SoftPeach,
                                    contentColor = CharcoalBg
                                ),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .height(34.dp)
                                    .testTag("resume_stream_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "START STREAM",
                                    style = TabularMonoStyle.copy(
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                            }
                        }
                    } else {
                        if (!isStreaming) {
                            Row(
                                modifier = Modifier
                                    .align(Alignment.TopCenter)
                                    .padding(top = 8.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(MutedSlateSurface.copy(alpha = 0.92f))
                                    .border(1.dp, SoftPeach.copy(alpha = 0.7f), RoundedCornerShape(6.dp))
                                    .clickable(onClick = onResumeStreamingClick)
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                    .testTag("stream_paused_badge"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.PlayArrow,
                                    contentDescription = null,
                                    tint = SoftPeach,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = "PAUSED",
                                    style = TabularMonoStyle.copy(
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = SoftPeach
                                    )
                                )
                            }
                        }

                        // Live Anchored Signal Callout Badge
                        val density = LocalDensity.current
                        val calloutX = (cursorFrac * plotWidthPx).roundToInt()
                        val normY = ((cursorDb - (-120f)) / 120f).coerceIn(0f, 1f)
                        val calloutY = ((1f - normY) * plotHeightPx).roundToInt()
                        val flipLeft = cursorFrac > 0.62f
                        val offsetXPx = if (flipLeft) {
                            (calloutX - with(density) { 174.dp.roundToPx() }).coerceAtLeast(8)
                        } else {
                            (calloutX + with(density) { 12.dp.roundToPx() }).coerceAtMost(
                                (plotWidthPx - with(density) { 166.dp.roundToPx() }).roundToInt().coerceAtLeast(8)
                            )
                        }
                        val offsetYPx = (calloutY - with(density) { 14.dp.roundToPx() })
                            .coerceIn(
                                with(density) { 42.dp.roundToPx() },
                                (plotHeightPx - with(density) { 32.dp.roundToPx() }).roundToInt().coerceAtLeast(44)
                            )

                        val calloutFreq = String.format(Locale.US, "%.2fM", cursorFreqHz / 1_000_000.0)
                        val calloutBadgeText = "$calloutFreq • ${metrics.modulation.badgeCode} • ${cursorDb.toInt()} dB"

                        Box(
                            modifier = Modifier
                                .offset { IntOffset(offsetXPx, offsetYPx) }
                                .clip(RoundedCornerShape(8.dp))
                                .background(MutedSlateSurface.copy(alpha = 0.94f))
                                .border(1.dp, PillBorder, RoundedCornerShape(8.dp))
                                .padding(horizontal = 9.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = calloutBadgeText,
                                style = TabularMonoStyle.copy(
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = SoftPeach
                                ),
                                maxLines = 1
                            )
                        }
                    }
                }

                // X-axis frequency tick labels
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(20.dp)
                        .padding(top = 3.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val startMhz = spectrumState.spanStartHz / 1_000_000.0
                    val endMhz = spectrumState.spanEndHz / 1_000_000.0
                    val spanMhz = endMhz - startMhz
                    val stepMhz = spanMhz / 5.0
                    val tickFmt = if (spanMhz < 5.0) "%.2f MHz" else "%.1f MHz"
                    for (t in 0..5) {
                        val f = startMhz + t * stepMhz
                        Text(
                            text = String.format(Locale.US, tickFmt, f),
                            style = TabularMonoStyle.copy(
                                fontSize = 9.5.sp,
                                color = TextSecondary
                            ),
                            maxLines = 1
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))

        // LOWER PLOT: High-Speed Waterfall Spectrogram (48% height)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .weight(0.48f)
        ) {
            Spacer(modifier = Modifier.width(yAxisWidth))

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .background(PlotDarkBg)
                    .border(1.dp, CardBorder, RoundedCornerShape(4.dp))
                    .pointerInput(Unit) {
                        detectTapGestures { offset ->
                            if (size.width > 0) {
                                onCursorFractionChange((offset.x / size.width).coerceIn(0f, 1f))
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures { change, _ ->
                            change.consume()
                            if (size.width > 0) {
                                onCursorFractionChange(
                                    (change.position.x / size.width).coerceIn(0f, 1f)
                                )
                            }
                        }
                    }
                    .testTag("waterfall_plot")
            ) {
                val wfWidthPx = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                val wfHeightPx = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                val bmp = spectrumState.waterfallBitmap
                val frameId = spectrumState.waterfallFrameId

                Canvas(modifier = Modifier.fillMaxSize()) {
                    @Suppress("UNUSED_EXPRESSION")
                    frameId
                    if (hasData && bmp != null) {
                        drawImage(
                            image = bmp.asImageBitmap(),
                            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                            filterQuality = FilterQuality.Low
                        )
                    } else {
                        for (col in 1..4) {
                            val x = size.width * (col / 5f)
                            drawLine(
                                color = GridLineColor.copy(alpha = 0.45f),
                                start = Offset(x, 0f),
                                end = Offset(x, size.height),
                                strokeWidth = 1.dp.toPx()
                            )
                        }
                    }

                    // Vertical soft peach cursor spanning waterfall
                    val cx = cursorFrac * size.width
                    drawLine(
                        color = SoftPeach.copy(alpha = 0.25f),
                        start = Offset(cx, 0f),
                        end = Offset(cx, size.height),
                        strokeWidth = 6.dp.toPx()
                    )
                    drawLine(
                        color = SoftPeach,
                        start = Offset(cx, 0f),
                        end = Offset(cx, size.height),
                        strokeWidth = 1.6.dp.toPx()
                    )
                }

                // Centered draggable < > thumb handle on cursor
                val density = LocalDensity.current
                val handleWidthPx = with(density) { 36.dp.roundToPx() }
                val handleHeightPx = with(density) { 28.dp.roundToPx() }
                val thumbX = (cursorFrac * wfWidthPx - handleWidthPx / 2f)
                    .roundToInt()
                    .coerceIn(2, (wfWidthPx - handleWidthPx - 2).roundToInt().coerceAtLeast(2))
                val thumbY = ((wfHeightPx - handleHeightPx) / 2f).roundToInt().coerceAtLeast(2)

                Box(
                    modifier = Modifier
                        .offset { IntOffset(thumbX, thumbY) }
                        .size(width = 36.dp, height = 28.dp)
                        .clip(RoundedCornerShape(7.dp))
                        .background(MutedSlateSurface.copy(alpha = 0.90f))
                        .border(1.5.dp, SoftPeach, RoundedCornerShape(7.dp))
                        .testTag("waterfall_cursor_thumb"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "< >",
                        style = TabularMonoStyle.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = SoftPeach
                        )
                    )
                }
            }
        }
    }
}

@Composable
private fun FrequencyStepCapsule(
    frequencyStep: FrequencyStep,
    onStepDown: () -> Unit,
    onStepUp: () -> Unit,
    onSelectStep: (FrequencyStep) -> Unit,
    modifier: Modifier = Modifier
) {
    var stepMenuExpanded by remember { mutableStateOf(false) }
    val cdStepDown = stringResource(R.string.cd_freq_step_down)
    val cdStepUp = stringResource(R.string.cd_freq_step_up)
    val cdSelectStep = stringResource(R.string.cd_freq_step_select)

    Box(modifier = modifier) {
        Row(
            modifier = Modifier
                .height(28.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(WarmPillSurface.copy(alpha = 0.92f))
                .border(1.dp, PillBorder, RoundedCornerShape(7.dp)),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Left triangle arrow (◀)
            Box(
                modifier = Modifier
                    .width(28.dp)
                    .fillMaxHeight()
                    .clickable(onClick = onStepDown)
                    .semantics {
                        role = Role.Button
                        contentDescription = cdStepDown
                    }
                    .testTag("freq_step_down_button"),
                contentAlignment = Alignment.Center
            ) {
                TriangleArrowIcon(pointingRight = false, color = SoftPeach)
            }

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(PillBorder)
            )

            // Center step preset selector (10 kHz / 100 kHz / 1 MHz)
            Row(
                modifier = Modifier
                    .fillMaxHeight()
                    .clickable { stepMenuExpanded = true }
                    .padding(horizontal = 7.dp)
                    .semantics {
                        role = Role.Button
                        contentDescription = cdSelectStep
                    }
                    .testTag("freq_step_selector_button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = frequencyStep.label,
                    style = TabularMonoStyle.copy(
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    ),
                    maxLines = 1
                )
                Icon(
                    imageVector = Icons.Filled.KeyboardArrowDown,
                    contentDescription = null,
                    tint = TextSecondary,
                    modifier = Modifier.size(12.dp)
                )
            }

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(PillBorder)
            )

            // Right triangle arrow (▶)
            Box(
                modifier = Modifier
                    .width(28.dp)
                    .fillMaxHeight()
                    .clickable(onClick = onStepUp)
                    .semantics {
                        role = Role.Button
                        contentDescription = cdStepUp
                    }
                    .testTag("freq_step_up_button"),
                contentAlignment = Alignment.Center
            ) {
                TriangleArrowIcon(pointingRight = true, color = SoftPeach)
            }
        }

        DropdownMenu(
            expanded = stepMenuExpanded,
            onDismissRequest = { stepMenuExpanded = false },
            modifier = Modifier
                .background(MutedSlateSurface)
                .border(1.dp, PillBorder, RoundedCornerShape(8.dp))
        ) {
            FrequencyStep.entries.forEach { option ->
                val selected = option == frequencyStep
                DropdownMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = option.label,
                                style = TabularMonoStyle.copy(
                                    fontSize = 11.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) SoftPeach else TextPrimary
                                )
                            )
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = null,
                                    tint = SoftPeach,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                    },
                    onClick = {
                        onSelectStep(option)
                        stepMenuExpanded = false
                    },
                    modifier = Modifier.testTag(
                        "freq_step_option_${option.label.lowercase(Locale.US).replace(" ", "_")}"
                    )
                )
            }
        }
    }
}

@Composable
private fun TriangleArrowIcon(
    pointingRight: Boolean,
    color: Color
) {
    Canvas(modifier = Modifier.size(9.dp)) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            if (pointingRight) {
                moveTo(w * 0.15f, h * 0.08f)
                lineTo(w * 0.90f, h * 0.50f)
                lineTo(w * 0.15f, h * 0.92f)
            } else {
                moveTo(w * 0.85f, h * 0.08f)
                lineTo(w * 0.10f, h * 0.50f)
                lineTo(w * 0.85f, h * 0.92f)
            }
            close()
        }
        drawPath(path = path, color = color)
    }
}

@Composable
private fun FloatingPlotToggle(
    text: String,
    active: Boolean,
    activeColor: Color,
    onClick: () -> Unit,
    testTag: String
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (active) PeachGlow else WarmPillSurface.copy(alpha = 0.88f))
            .border(
                1.dp,
                if (active) activeColor.copy(alpha = 0.85f) else PillBorder,
                RoundedCornerShape(6.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = text,
            style = TabularMonoStyle.copy(
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                color = if (active) activeColor else TextSecondary
            )
        )
    }
}
