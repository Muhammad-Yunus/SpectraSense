package com.example.sdr.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.sdr.ui.components.BandAndTuneDialog
import com.example.sdr.ui.components.CopilotDrawerSidebar
import com.example.sdr.ui.components.HardwareSelectorDialog
import com.example.sdr.ui.components.SignalInspectorSidebar
import com.example.sdr.ui.components.SpectrumWaterfallViewport
import com.example.sdr.ui.components.SweepSpanDialog
import com.example.sdr.ui.components.TopControlBar
import com.example.ui.theme.CharcoalBg
import com.example.ui.theme.MutedSlateSurface
import com.example.ui.theme.SoftPeach
import com.example.ui.theme.TabularMonoStyle
import com.example.ui.theme.TextPrimary
import kotlinx.coroutines.launch

@Composable
fun SpectraSenseScreen(
    viewModel: SdrViewModel,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val spectrumState by viewModel.spectrumState.collectAsStateWithLifecycle()

    var showHardwareDialog by remember { mutableStateOf(false) }
    var showSpanDialog by remember { mutableStateOf(false) }
    var showBandsDialog by remember { mutableStateOf(false) }

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            val spoken = matches?.firstOrNull()?.trim()
            if (!spoken.isNullOrEmpty()) {
                viewModel.submitCopilotPrompt(spoken)
            }
        }
    }

    fun launchVoiceInput() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask RF Copilot about this signal")
        }
        try {
            speechLauncher.launch(intent)
        } catch (_: Exception) {
            viewModel.openCopilot()
            coroutineScope.launch {
                snackbarHostState.showSnackbar("Voice input unavailable on this device")
            }
        }
    }

    LaunchedEffect(uiState.statusBannerMessage) {
        val msg = uiState.statusBannerMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearStatusBanner()
    }

    if (uiState.isCopilotExpanded) {
        BackHandler { viewModel.closeCopilot() }
    }

    val leftWeight by animateFloatAsState(
        targetValue = if (uiState.isCopilotExpanded) 0.55f else 0.60f,
        animationSpec = tween(durationMillis = 240),
        label = "leftViewportWeight"
    )
    val rightWeight by animateFloatAsState(
        targetValue = if (uiState.isCopilotExpanded) 0.45f else 0.40f,
        animationSpec = tween(durationMillis = 240),
        label = "rightSidebarWeight"
    )

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .background(CharcoalBg)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        containerColor = CharcoalBg,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MutedSlateSurface,
                    contentColor = TextPrimary,
                    shadowElevation = 6.dp,
                    border = BorderStroke(1.dp, SoftPeach.copy(alpha = 0.55f)),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                ) {
                    Text(
                        text = data.visuals.message,
                        style = TabularMonoStyle.copy(color = TextPrimary),
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            TopControlBar(
                uiState = uiState,
                onHardwareClick = { showHardwareDialog = true },
                onSpanClick = { showSpanDialog = true },
                onBandsClick = { showBandsDialog = true },
                onModeSelected = viewModel::setOperatingMode,
                onToggleStreaming = viewModel::toggleStreaming,
                onGainChipClick = {
                    if (uiState.isCopilotExpanded) viewModel.closeCopilot()
                }
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(start = 10.dp, end = 10.dp, bottom = 10.dp, top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                SpectrumWaterfallViewport(
                    spectrumState = spectrumState,
                    cursorFreqHz = uiState.cursorFreqHz,
                    frequencyStep = uiState.frequencyStep,
                    metrics = uiState.signalMetrics,
                    usbConnected = uiState.usbConnected,
                    isStreaming = uiState.isStreaming,
                    baseEnabled = uiState.baseSubtractionEnabled,
                    peakEnabled = uiState.peakHoldEnabled,
                    onToggleBase = viewModel::toggleBaselineSubtraction,
                    onTogglePeak = viewModel::togglePeakHold,
                    onStepFrequency = viewModel::stepFrequency,
                    onSelectFrequencyStep = viewModel::setFrequencyStep,
                    onCursorFractionChange = viewModel::setCursorNormalized,
                    onScanUsbClick = viewModel::scanAndConnectUsb,
                    onResumeStreamingClick = viewModel::startStreaming,
                    modifier = Modifier.weight(leftWeight)
                )

                Box(
                    modifier = Modifier
                        .weight(rightWeight)
                        .fillMaxHeight()
                ) {
                    AnimatedContent(
                        targetState = uiState.isCopilotExpanded,
                        transitionSpec = {
                            fadeIn(tween(200)) togetherWith fadeOut(tween(160))
                        },
                        label = "sidebarModeSwitch"
                    ) { expanded ->
                        if (!expanded) {
                            SignalInspectorSidebar(
                                uiState = uiState,
                                onStepGain = viewModel::stepGain,
                                onGainChange = viewModel::setGainDb,
                                onDemodSelected = viewModel::setDemodMode,
                                onVolumeChange = viewModel::setAudioVolume,
                                onToggleRecording = viewModel::toggleRecording,
                                onOpenCopilot = viewModel::openCopilot,
                                onVoiceInputClick = ::launchVoiceInput
                            )
                        } else {
                            CopilotDrawerSidebar(
                                uiState = uiState,
                                onCloseCopilot = viewModel::closeCopilot,
                                onSubmitPrompt = viewModel::submitCopilotPrompt,
                                onVoiceInputClick = ::launchVoiceInput,
                                onExecuteAction = viewModel::executeCopilotAction
                            )
                        }
                    }
                }
            }
        }
    }

    if (showHardwareDialog) {
        HardwareSelectorDialog(
            selectedMode = uiState.hardwareMode,
            usbConnected = uiState.usbConnected,
            onSelectMode = viewModel::selectHardwareMode,
            onDismiss = { showHardwareDialog = false }
        )
    }

    if (showSpanDialog) {
        SweepSpanDialog(
            activeBand = uiState.activeBand,
            spanStartHz = uiState.spanStartHz,
            spanEndHz = uiState.spanEndHz,
            cursorFreqHz = uiState.cursorFreqHz,
            nativeBandwidthHz = SdrViewModel.SAMPLE_RATE_HZ.toLong(),
            onApplyCenterAndOffsetMhz = viewModel::setSweepSpanByCenterAndOffsetMhz,
            onApplyStartStopMhz = viewModel::setSweepSpanByStartStopMhz,
            onDismiss = { showSpanDialog = false }
        )
    }

    if (showBandsDialog) {
        BandAndTuneDialog(
            activeBand = uiState.activeBand,
            currentFreqHz = uiState.cursorFreqHz,
            onSelectBand = viewModel::selectBandPreset,
            onTuneCustomMhz = viewModel::tuneCustomFrequencyMhz,
            onDismiss = { showBandsDialog = false }
        )
    }
}
