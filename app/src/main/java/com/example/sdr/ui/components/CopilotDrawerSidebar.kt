package com.example.sdr.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.sdr.ai.CopilotAction
import com.example.sdr.ai.CopilotMessage
import com.example.sdr.ui.SdrUiState
import com.example.ui.theme.CardBorder
import com.example.ui.theme.CharcoalBg
import com.example.ui.theme.InterFontFamily
import com.example.ui.theme.MutedSlateSurface
import com.example.ui.theme.PeachGlow
import com.example.ui.theme.PillBorder
import com.example.ui.theme.RecordCoral
import com.example.ui.theme.SoftPeach
import com.example.ui.theme.TabularMonoStyle
import com.example.ui.theme.TerracottaAccent
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmPillSurface
import java.util.Locale

@Composable
fun CopilotDrawerSidebar(
    uiState: SdrUiState,
    onCloseCopilot: () -> Unit,
    onSubmitPrompt: (String) -> Unit,
    onVoiceInputClick: () -> Unit,
    onExecuteAction: (CopilotAction) -> Unit,
    modifier: Modifier = Modifier
) {
    var promptText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(uiState.copilotMessages.size) {
        if (uiState.copilotMessages.isNotEmpty()) {
            listState.animateScrollToItem(uiState.copilotMessages.lastIndex)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .imePadding()
            .clip(RoundedCornerShape(12.dp))
            .background(MutedSlateSurface)
            .border(1.dp, CardBorder, RoundedCornerShape(12.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = SoftPeach,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = stringResource(R.string.label_rf_copilot),
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = TextPrimary
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!uiState.isLiveGeminiEnabled) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(TerracottaAccent.copy(alpha = 0.16f))
                            .border(1.dp, TerracottaAccent.copy(alpha = 0.55f), RoundedCornerShape(6.dp))
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "LOCAL DSP • GEMINI OFF",
                            style = TabularMonoStyle.copy(
                                fontSize = 8.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = SoftPeach
                            )
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                }
                IconButton(
                    onClick = onCloseCopilot,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("close_copilot_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.cd_close_copilot),
                        tint = TextSecondary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Attached Telemetry Context Card
        val metrics = uiState.signalMetrics
        val hasStream = uiState.usbConnected
        val freqMhz = String.format(Locale.US, "%.3f MHz", uiState.cursorFreqHz / 1_000_000.0)
        val obwKhz = String.format(Locale.US, "%.1f kHz", metrics.obwHz / 1000.0)

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(WarmPillSurface)
                .border(1.dp, PillBorder, RoundedCornerShape(10.dp))
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val crop = uiState.contextWaterfallCrop
            if (crop != null && hasStream) {
                Image(
                    bitmap = crop.asImageBitmap(),
                    contentDescription = "Waterfall spectrogram crop",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(width = 62.dp, height = 38.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .border(1.dp, CardBorder, RoundedCornerShape(6.dp))
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (hasStream) {
                        "$freqMhz • ${metrics.modulation.label}"
                    } else {
                        "$freqMhz • NO USB STREAM"
                    },
                    style = TabularMonoStyle.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = TextPrimary
                    ),
                    maxLines = 1
                )
                Text(
                    text = if (hasStream) {
                        "SNR +${metrics.snrDb.toInt()}dB • $obwKhz OBW"
                    } else {
                        "Connect RTL-SDR V3/V4 USB dongle via OTG"
                    },
                    style = TabularMonoStyle.copy(
                        fontSize = 10.5.sp,
                        color = TextSecondary
                    ),
                    maxLines = 1
                )
            }
        }

        // Scrollable Chat Stream
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 2.dp)
        ) {
            items(uiState.copilotMessages, key = { it.id }) { msg ->
                CopilotAnalysisCard(message = msg)
            }
            if (uiState.isCopilotGenerating) {
                item(key = "loading_indicator") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            color = SoftPeach,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "Analyzing baseband telemetry...",
                            fontFamily = InterFontFamily,
                            fontSize = 11.sp,
                            color = TextSecondary
                        )
                    }
                }
            }
        }

        // Action Chips Row
        val latestActions = uiState.copilotMessages.lastOrNull { !it.isUser }?.actions.orEmpty()
        if (latestActions.isNotEmpty()) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(latestActions) { action ->
                    val isPrimary = action is CopilotAction.LockAndDemod
                    val isSave = action is CopilotAction.SaveIq
                    Row(
                        modifier = Modifier
                            .height(34.dp)
                            .clip(RoundedCornerShape(17.dp))
                            .background(if (isPrimary) PeachGlow else WarmPillSurface)
                            .border(
                                1.2.dp,
                                if (isPrimary) SoftPeach else PillBorder,
                                RoundedCornerShape(17.dp)
                            )
                            .clickable { onExecuteAction(action) }
                            .padding(horizontal = 12.dp)
                            .testTag("copilot_action_chip"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isSave) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(RecordCoral)
                            )
                            Spacer(Modifier.width(5.dp))
                        }
                        Text(
                            text = action.label,
                            style = TabularMonoStyle.copy(
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isPrimary) SoftPeach else TextPrimary
                            ),
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Bottom Prompt Input Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(WarmPillSurface)
                .border(1.dp, PillBorder, RoundedCornerShape(10.dp))
                .padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BasicTextField(
                value = promptText,
                onValueChange = { promptText = it },
                singleLine = true,
                textStyle = TabularMonoStyle.copy(
                    fontFamily = InterFontFamily,
                    fontSize = 12.sp,
                    color = TextPrimary
                ),
                cursorBrush = SolidColor(SoftPeach),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (promptText.isNotBlank()) {
                            onSubmitPrompt(promptText)
                            promptText = ""
                        }
                    }
                ),
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (promptText.isEmpty()) {
                            Text(
                                text = stringResource(R.string.placeholder_ask_signal),
                                fontFamily = InterFontFamily,
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                        }
                        innerTextField()
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("copilot_prompt_input")
            )

            IconButton(
                onClick = onVoiceInputClick,
                modifier = Modifier.size(40.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.Mic,
                    contentDescription = stringResource(R.string.cd_voice_input),
                    tint = TextSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }

            IconButton(
                onClick = {
                    val toSend = promptText.ifBlank { "Analyze current peak signal" }
                    onSubmitPrompt(toSend)
                    promptText = ""
                },
                modifier = Modifier
                    .size(40.dp)
                    .testTag("copilot_send_button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.Send,
                    contentDescription = stringResource(R.string.cd_send_prompt),
                    tint = SoftPeach,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun CopilotAnalysisCard(message: CopilotMessage) {
    if (message.isUser) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.CenterEnd
        ) {
            Text(
                text = message.summaryText,
                fontFamily = InterFontFamily,
                fontSize = 11.5.sp,
                color = CharcoalBg,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(SoftPeach)
                    .padding(horizontal = 10.dp, vertical = 7.dp)
            )
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(CharcoalBg)
                .border(1.dp, CardBorder, RoundedCornerShape(10.dp))
                .padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = Icons.Filled.AutoAwesome,
                    contentDescription = null,
                    tint = SoftPeach,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = "RF Copilot AI • ${message.timestampLabel}",
                    fontFamily = InterFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 11.sp,
                    color = SoftPeach
                )
            }

            Text(
                text = message.summaryText,
                fontFamily = InterFontFamily,
                fontSize = 11.5.sp,
                lineHeight = 15.sp,
                color = TextPrimary
            )

            message.sections?.let { s ->
                CopilotBulletRow("Protocol", s.protocol)
                CopilotBulletRow("Modulation", s.modulation)
                CopilotBulletRow("Packet Timing", s.packetTiming)
                CopilotBulletRow("Symbol Rate Estimate", s.symbolRateEstimate)
                CopilotBulletRow("Signal Quality", s.signalQuality)
                CopilotBulletRow("Recommendation", s.recommendation)
            }

            if (message.isSamplePreview) {
                Text(
                    text = stringResource(R.string.notice_sample_ai),
                    style = TabularMonoStyle.copy(
                        fontSize = 9.5.sp,
                        color = TerracottaAccent
                    ),
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun CopilotBulletRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            text = "•",
            fontFamily = InterFontFamily,
            fontSize = 11.sp,
            color = TextSecondary
        )
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = TextPrimary)) {
                    append("$label: ")
                }
                withStyle(SpanStyle(color = TextPrimary.copy(alpha = 0.88f))) {
                    append(value)
                }
            },
            fontFamily = InterFontFamily,
            fontSize = 11.sp,
            lineHeight = 15.sp
        )
    }
}
