package com.example.sdr.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.os.BatteryManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.sdr.ai.CopilotAction
import com.example.sdr.ai.CopilotMessage
import com.example.sdr.ai.RfCopilotRepository
import com.example.sdr.ai.SampleRfCopilotRepository
import com.example.sdr.driver.UsbConnectResult
import com.example.sdr.driver.UsbRtlSdrDriver
import com.example.sdr.dsp.AudioDemodulator
import com.example.sdr.dsp.FftProcessor
import com.example.sdr.dsp.IqRecorder
import com.example.sdr.dsp.ModulationClassifier
import com.example.sdr.dsp.WaterfallBuffer
import com.example.sdr.model.BandPreset
import com.example.sdr.model.DemodMode
import com.example.sdr.model.FrequencyStep
import com.example.sdr.model.HardwareMode
import com.example.sdr.model.ModulationType
import com.example.sdr.model.OperatingMode
import com.example.sdr.model.RecordingState
import com.example.sdr.model.RfTelemetryPayload
import com.example.sdr.model.SignalMetrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

data class SpectrumPlotState(
    val hasSignalData: Boolean = false,
    val livePsd: FloatArray = FloatArray(512) { -120f },
    val peakHoldPsd: FloatArray = FloatArray(512) { -120f },
    val baselinePsd: FloatArray = FloatArray(512) { -120f },
    val waterfallBitmap: Bitmap? = null,
    val waterfallFrameId: Long = 0L,
    val spanStartHz: Long = BandPreset.ISM_433.defaultCenterHz - 1_200_000L,
    val spanEndHz: Long = BandPreset.ISM_433.defaultCenterHz + 1_200_000L
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SpectrumPlotState) return false
        return hasSignalData == other.hasSignalData &&
            waterfallFrameId == other.waterfallFrameId &&
            spanStartHz == other.spanStartHz &&
            spanEndHz == other.spanEndHz
    }

    override fun hashCode(): Int {
        var result = hasSignalData.hashCode()
        result = 31 * result + waterfallFrameId.hashCode()
        result = 31 * result + spanStartHz.hashCode()
        result = 31 * result + spanEndHz.hashCode()
        return result
    }
}

data class SdrUiState(
    val hardwareMode: HardwareMode = HardwareMode.RTL_SDR_V3,
    val hardwareStatusTag: String = "V3 • NO USB",
    val usbConnected: Boolean = false,
    val isStreaming: Boolean = true,
    val batteryLevelPct: Int = 100,
    val activeBand: BandPreset = BandPreset.ISM_433,
    val operatingMode: OperatingMode = OperatingMode.SWEEP,
    val spanStartHz: Long = BandPreset.ISM_433.defaultCenterHz - 1_200_000L,
    val spanEndHz: Long = BandPreset.ISM_433.defaultCenterHz + 1_200_000L,
    val cursorFreqHz: Long = BandPreset.ISM_433.defaultCenterHz,
    val frequencyStep: FrequencyStep = FrequencyStep.STEP_100_KHZ,
    val gainDb: Float = 28.0f,
    val demodMode: DemodMode = DemodMode.OFF,
    val audioVolume: Float = 0.65f,
    val baseSubtractionEnabled: Boolean = false,
    val peakHoldEnabled: Boolean = true,
    val signalMetrics: SignalMetrics = SignalMetrics(
        peakFreqHz = BandPreset.ISM_433.defaultCenterHz,
        modulation = ModulationType.NOISE_FLOOR,
        confidencePct = 0
    ),
    val recordingState: RecordingState = RecordingState(),
    val isCopilotExpanded: Boolean = false,
    val isCopilotGenerating: Boolean = false,
    val isLiveGeminiEnabled: Boolean = false,
    val copilotPreviewSnippet: String = "Waiting for RTL-SDR V3/V4 USB dongle. Attach via USB OTG to inspect live I/Q signals.",
    val copilotMessages: List<CopilotMessage> = emptyList(),
    val contextWaterfallCrop: Bitmap? = null,
    val statusBannerMessage: String? = null
)

class SdrViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        const val SAMPLE_RATE_HZ = 2_400_000
        private const val USABLE_HOP_BW_HZ = 2_000_000L
        private const val MIN_SWEEP_SPAN_HZ = 200_000L
        private const val MAX_SWEEP_SPAN_HZ = 100_000_000L
        private const val PANORAMA_BINS = 512
        private const val FFT_BINS = FftProcessor.DEFAULT_FFT_SIZE
        private const val IQ_FRAME_BYTES = 32_768
        private const val MIN_LOCK_PUBLISH_INTERVAL_NS = 24_000_000L
    }

    private class DspPacket(
        val iqBytes: ByteArray,
        val byteCount: Int,
        val operatingMode: OperatingMode,
        val hopCenterHz: Long,
        val spanStartHz: Long,
        val spanEndHz: Long,
        val cursorFreqHz: Long,
        val targetOffsetHz: Float,
        val isCursorHop: Boolean,
        val isSweepEnd: Boolean
    )

    private val appContext: Context = application.applicationContext
    private val copilotRepository: RfCopilotRepository = SampleRfCopilotRepository()

    private val _uiState = MutableStateFlow(
        SdrUiState(isLiveGeminiEnabled = copilotRepository.isLiveGeminiEnabled)
    )
    val uiState: StateFlow<SdrUiState> = _uiState.asStateFlow()

    private val _spectrumState = MutableStateFlow(SpectrumPlotState())
    val spectrumState: StateFlow<SpectrumPlotState> = _spectrumState.asStateFlow()

    private val fftProcessor = FftProcessor(FFT_BINS)
    private val modulationClassifier = ModulationClassifier()
    private val audioDemodulator = AudioDemodulator()
    private val iqRecorder = IqRecorder(appContext)
    private val waterfallBuffer = WaterfallBuffer(width = PANORAMA_BINS, height = 180)

    private val dspChannel = Channel<DspPacket>(
        capacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )

    private val usbDriver: UsbRtlSdrDriver
    private var usbReaderJob: Job? = null
    private var dspJob: Job? = null
    private var batteryJob: Job? = null

    private val fftOutput = FloatArray(FFT_BINS)
    private val panoramaRaw = FloatArray(PANORAMA_BINS) { -120f }
    private val panoramaDisplay = FloatArray(PANORAMA_BINS) { -120f }
    private val peakHoldArray = FloatArray(PANORAMA_BINS) { -120f }
    private val baselineArray = FloatArray(PANORAMA_BINS) { -120f }
    @Volatile
    private var baselineCaptured = false
    @Volatile
    private var frameCounter = 0L

    init {
        usbDriver = UsbRtlSdrDriver(
            context = appContext,
            preferredVariant = HardwareMode.RTL_SDR_V3
        ) { connected, deviceName ->
            if (connected) {
                syncDriverParams()
                baselineCaptured = false
                waterfallBuffer.clear()
                if (_uiState.value.isStreaming && _uiState.value.demodMode != DemodMode.OFF) {
                    audioDemodulator.start()
                }
                val diag = usbDriver.tunerDiagnosticSummary(_uiState.value.cursorFreqHz)
                _uiState.update {
                    it.copy(
                        usbConnected = true,
                        hardwareStatusTag = usbDriver.hardwareTag,
                        statusBannerMessage = diag ?: "Connected ${deviceName ?: "RTL-SDR USB"}"
                    )
                }
            } else {
                if (iqRecorder.isRecording) {
                    iqRecorder.stopRecording()
                }
                audioDemodulator.stop()
                resetToDisconnectedState("RTL-SDR USB detached")
            }
        }
        usbDriver.registerUsbReceiver()
        if (usbDriver.open()) {
            syncDriverParams()
            if (_uiState.value.isStreaming && _uiState.value.demodMode != DemodMode.OFF) {
                audioDemodulator.start()
            }
            _uiState.update {
                it.copy(
                    usbConnected = true,
                    hardwareStatusTag = usbDriver.hardwareTag
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    usbConnected = false,
                    hardwareStatusTag = usbDriver.hardwareTag
                )
            }
        }

        startBatteryMonitor()
        startStreamingLoops()
    }

    private fun resetToDisconnectedState(banner: String? = null) {
        drainDspChannel()
        panoramaRaw.fill(-120f)
        panoramaDisplay.fill(-120f)
        peakHoldArray.fill(-120f)
        baselineArray.fill(-120f)
        baselineCaptured = false
        waterfallBuffer.clear()
        val ui = _uiState.value
        _spectrumState.value = SpectrumPlotState(
            hasSignalData = false,
            waterfallBitmap = waterfallBuffer.bitmap,
            waterfallFrameId = ++frameCounter,
            spanStartHz = ui.spanStartHz,
            spanEndHz = ui.spanEndHz
        )
        _uiState.update {
            it.copy(
                usbConnected = false,
                hardwareStatusTag = usbDriver.hardwareTag,
                recordingState = RecordingState(isRecording = false),
                signalMetrics = SignalMetrics(
                    peakFreqHz = it.cursorFreqHz,
                    modulation = ModulationType.NOISE_FLOOR,
                    confidencePct = 0
                ),
                copilotPreviewSnippet = copilotRepository.buildLivePreviewSnippet(
                    buildTelemetryPayload(it),
                    hasHardwareStream = false
                ),
                statusBannerMessage = banner
            )
        }
    }

    private fun drainDspChannel() {
        while (dspChannel.tryReceive().isSuccess) {
            // discard queued stale frames
        }
    }

    private fun startBatteryMonitor() {
        batteryJob = viewModelScope.launch(Dispatchers.Default) {
            while (isActive) {
                val intent = appContext.registerReceiver(
                    null,
                    IntentFilter(Intent.ACTION_BATTERY_CHANGED)
                )
                val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                val pct = if (level >= 0 && scale > 0) ((level * 100f) / scale).roundToInt() else 100
                _uiState.update { it.copy(batteryLevelPct = pct.coerceIn(0, 100)) }
                delay(15_000L)
            }
        }
    }

    /**
     * Decouples USB I/Q acquisition (Dispatchers.IO) from FFT/AMC/Waterfall rendering
     * (Dispatchers.Default) so bulk transfers and audio demodulation never stall during UI or FFT bursts.
     */
    private fun startStreamingLoops() {
        usbReaderJob = viewModelScope.launch(Dispatchers.IO) {
            val readBuffer = ByteArray(IQ_FRAME_BYTES)
            var consecutiveReadErrors = 0
            var lastTunedFreqHz = -1L
            var recordingUiCounter = 0

            while (isActive) {
                val ui = _uiState.value
                if (!usbDriver.isHardwareConnected || !ui.isStreaming) {
                    consecutiveReadErrors = 0
                    lastTunedFreqHz = -1L
                    delay(60L)
                    continue
                }

                val expectedTag = usbDriver.hardwareTag
                if (!ui.usbConnected || ui.hardwareStatusTag != expectedTag) {
                    _uiState.update {
                        it.copy(usbConnected = true, hardwareStatusTag = expectedTag)
                    }
                }

                val spanStart = ui.spanStartHz
                val spanEnd = ui.spanEndHz
                val totalSpan = (spanEnd - spanStart).coerceAtLeast(MIN_SWEEP_SPAN_HZ)
                val cursorFreq = ui.cursorFreqHz.coerceIn(spanStart, spanEnd)

                if (ui.operatingMode == OperatingMode.LOCK) {
                    val lockStart = (cursorFreq - SAMPLE_RATE_HZ / 2L).coerceAtLeast(0L)
                    val lockEnd = lockStart + SAMPLE_RATE_HZ

                    if (lastTunedFreqHz != cursorFreq) {
                        usbDriver.setCenterFrequencyHz(cursorFreq)
                        lastTunedFreqHz = cursorFreq
                        // Discard 1 post-retune FIFO buffer so old-frequency samples don't glitch audio/plot
                        usbDriver.readIqSamples(readBuffer)
                    }

                    val read = usbDriver.readIqSamples(readBuffer)
                    if (read >= FFT_BINS * 2) {
                        consecutiveReadErrors = 0

                        val latestUi = _uiState.value
                        if (latestUi.isStreaming && latestUi.demodMode != DemodMode.OFF) {
                            audioDemodulator.enqueueIq(
                                iqBytes = readBuffer,
                                iqByteCount = read,
                                sampleRateHz = SAMPLE_RATE_HZ,
                                targetOffsetHz = 0f
                            )
                        }
                        if (iqRecorder.isRecording) {
                            val totalBytes = iqRecorder.writeChunk(readBuffer, read)
                            if ((++recordingUiCounter and 7) == 0) {
                                _uiState.update {
                                    it.copy(recordingState = it.recordingState.copy(bytesWritten = totalBytes))
                                }
                            }
                        }

                        val snapshot = ByteArray(read)
                        System.arraycopy(readBuffer, 0, snapshot, 0, read)
                        dspChannel.trySend(
                            DspPacket(
                                iqBytes = snapshot,
                                byteCount = read,
                                operatingMode = OperatingMode.LOCK,
                                hopCenterHz = cursorFreq,
                                spanStartHz = lockStart,
                                spanEndHz = lockEnd,
                                cursorFreqHz = cursorFreq,
                                targetOffsetHz = 0f,
                                isCursorHop = true,
                                isSweepEnd = true
                            )
                        )
                    } else if (read <= 0) {
                        consecutiveReadErrors++
                        if (consecutiveReadErrors == 3) {
                            usbDriver.recoverBulkEndpoint()
                        } else if (consecutiveReadErrors >= 6 || !usbDriver.isAttachedDeviceStillPresent()) {
                            usbDriver.close()
                            resetToDisconnectedState("USB bulk transfer interrupted")
                            consecutiveReadErrors = 0
                        } else {
                            delay(20L)
                        }
                    }
                } else {
                    val hopCount = if (totalSpan <= SAMPLE_RATE_HZ.toLong()) {
                        1
                    } else {
                        ((totalSpan + USABLE_HOP_BW_HZ - 1L) / USABLE_HOP_BW_HZ)
                            .toInt()
                            .coerceIn(1, 64)
                    }
                    var cursorCaptured = false

                    for (hop in 0 until hopCount) {
                        val currentUi = _uiState.value
                        if (!isActive || !usbDriver.isHardwareConnected || !currentUi.isStreaming) break
                        if (currentUi.operatingMode != OperatingMode.SWEEP ||
                            currentUi.spanStartHz != spanStart ||
                            currentUi.spanEndHz != spanEnd
                        ) {
                            break
                        }

                        val hopStartHz = if (hopCount == 1) spanStart else spanStart + hop * USABLE_HOP_BW_HZ
                        val hopEndHz = if (hopCount == 1) spanEnd else (hopStartHz + USABLE_HOP_BW_HZ).coerceAtMost(spanEnd)
                        val hopCenterHz = (hopStartHz + hopEndHz) / 2L

                        if (lastTunedFreqHz != hopCenterHz) {
                            usbDriver.setCenterFrequencyHz(hopCenterHz)
                            lastTunedFreqHz = hopCenterHz
                            if (hopCount > 1) {
                                usbDriver.readIqSamples(readBuffer)
                            }
                        }

                        val read = usbDriver.readIqSamples(readBuffer)
                        if (read >= FFT_BINS * 2) {
                            consecutiveReadErrors = 0
                            val activeCursor = currentUi.cursorFreqHz.coerceIn(spanStart, spanEnd)
                            val halfUsableHop = USABLE_HOP_BW_HZ / 2L
                            val isCursorHop = !cursorCaptured && (
                                abs(activeCursor - hopCenterHz) <= halfUsableHop ||
                                    (hop == hopCount - 1 && abs(activeCursor - hopCenterHz) <= SAMPLE_RATE_HZ / 2L)
                                )
                            val offsetHz = (activeCursor - hopCenterHz).toFloat()

                            if (isCursorHop) {
                                cursorCaptured = true
                                if (currentUi.demodMode != DemodMode.OFF) {
                                    audioDemodulator.enqueueIq(
                                        iqBytes = readBuffer,
                                        iqByteCount = read,
                                        sampleRateHz = SAMPLE_RATE_HZ,
                                        targetOffsetHz = offsetHz
                                    )
                                }
                                if (iqRecorder.isRecording) {
                                    val totalBytes = iqRecorder.writeChunk(readBuffer, read)
                                    if ((++recordingUiCounter and 3) == 0) {
                                        _uiState.update {
                                            it.copy(recordingState = it.recordingState.copy(bytesWritten = totalBytes))
                                        }
                                    }
                                }
                            }

                            val snapshot = ByteArray(read)
                            System.arraycopy(readBuffer, 0, snapshot, 0, read)
                            dspChannel.trySend(
                                DspPacket(
                                    iqBytes = snapshot,
                                    byteCount = read,
                                    operatingMode = OperatingMode.SWEEP,
                                    hopCenterHz = hopCenterHz,
                                    spanStartHz = spanStart,
                                    spanEndHz = spanEnd,
                                    cursorFreqHz = activeCursor,
                                    targetOffsetHz = offsetHz,
                                    isCursorHop = isCursorHop,
                                    isSweepEnd = hop == hopCount - 1
                                )
                            )

                            if (hopCount > 1 && isCursorHop && currentUi.demodMode != DemodMode.OFF) {
                                for (extra in 0 until 2) {
                                    if (!isActive || !usbDriver.isHardwareConnected || !_uiState.value.isStreaming) break
                                    val extraRead = usbDriver.readIqSamples(readBuffer)
                                    if (extraRead > 0) {
                                        audioDemodulator.enqueueIq(
                                            iqBytes = readBuffer,
                                            iqByteCount = extraRead,
                                            sampleRateHz = SAMPLE_RATE_HZ,
                                            targetOffsetHz = offsetHz
                                        )
                                    }
                                }
                            }
                        } else if (read <= 0) {
                            consecutiveReadErrors++
                            if (consecutiveReadErrors == 3) {
                                usbDriver.recoverBulkEndpoint()
                            } else if (consecutiveReadErrors >= 6 || !usbDriver.isAttachedDeviceStillPresent()) {
                                usbDriver.close()
                                resetToDisconnectedState("USB bulk transfer interrupted")
                                consecutiveReadErrors = 0
                            } else {
                                delay(20L)
                            }
                            break
                        }
                    }
                }
            }
        }

        dspJob = viewModelScope.launch(Dispatchers.Default) {
            var lastLockPublishNs = 0L
            var sweepClipped = false
            var sweepCursorPacket: DspPacket? = null

            for (pkt in dspChannel) {
                val ui = _uiState.value
                if (!usbDriver.isHardwareConnected || !ui.isStreaming) continue

                fftProcessor.processAveragedFrame(pkt.iqBytes, pkt.byteCount, fftOutput)
                val frameClipped = fftProcessor.lastFrameClipped

                if (pkt.operatingMode == OperatingMode.LOCK) {
                    if (ui.operatingMode != OperatingMode.LOCK) continue
                    resampleFftToPanorama(fftOutput, panoramaRaw)
                    val nowNs = System.nanoTime()
                    if (nowNs - lastLockPublishNs >= MIN_LOCK_PUBLISH_INTERVAL_NS) {
                        lastLockPublishNs = nowNs
                        runChannelAnalysis(
                            iqBytes = pkt.iqBytes,
                            iqByteCount = pkt.byteCount,
                            targetOffsetHz = 0f,
                            cursorFreqHz = pkt.cursorFreqHz,
                            spanStartHz = pkt.spanStartHz,
                            spanEndHz = pkt.spanEndHz,
                            adcClipped = frameClipped
                        )
                        publishSpectrumFrame(pkt.spanStartHz, pkt.spanEndHz, ui)
                    }
                } else {
                    if (ui.operatingMode != OperatingMode.SWEEP ||
                        pkt.spanStartHz != ui.spanStartHz ||
                        pkt.spanEndHz != ui.spanEndHz
                    ) {
                        sweepClipped = false
                        sweepCursorPacket = null
                        continue
                    }

                    if (frameClipped) sweepClipped = true
                    stitchHopIntoPanorama(
                        fftDb = fftOutput,
                        hopCenterHz = pkt.hopCenterHz,
                        spanStartHz = pkt.spanStartHz,
                        spanEndHz = pkt.spanEndHz,
                        panoramaOut = panoramaRaw
                    )
                    if (pkt.isCursorHop) {
                        sweepCursorPacket = pkt
                    }
                    if (pkt.isSweepEnd) {
                        sweepCursorPacket?.let { cp ->
                            runChannelAnalysis(
                                iqBytes = cp.iqBytes,
                                iqByteCount = cp.byteCount,
                                targetOffsetHz = cp.targetOffsetHz,
                                cursorFreqHz = cp.cursorFreqHz,
                                spanStartHz = cp.spanStartHz,
                                spanEndHz = cp.spanEndHz,
                                adcClipped = sweepClipped
                            )
                        }
                        publishSpectrumFrame(pkt.spanStartHz, pkt.spanEndHz, ui)
                        sweepClipped = false
                        sweepCursorPacket = null
                    }
                }
            }
        }
    }

    private fun runChannelAnalysis(
        iqBytes: ByteArray,
        iqByteCount: Int,
        targetOffsetHz: Float,
        cursorFreqHz: Long,
        spanStartHz: Long,
        spanEndHz: Long,
        adcClipped: Boolean
    ) {
        if (frameCounter % 2L == 0L) {
            val metrics = modulationClassifier.analyze(
                iqBytes = iqBytes,
                iqByteCount = iqByteCount,
                sampleRateHz = SAMPLE_RATE_HZ,
                targetOffsetHz = targetOffsetHz,
                psdDbFs = panoramaDisplay,
                psdSpanStartHz = spanStartHz,
                psdSpanEndHz = spanEndHz,
                cursorFreqHz = cursorFreqHz,
                adcClipped = adcClipped
            )
            _uiState.update { current ->
                val payload = buildTelemetryPayload(current, metrics)
                current.copy(
                    signalMetrics = metrics,
                    copilotPreviewSnippet = if (!current.isCopilotExpanded) {
                        copilotRepository.buildLivePreviewSnippet(payload, hasHardwareStream = true)
                    } else current.copilotPreviewSnippet
                )
            }
        }
    }

    private fun publishSpectrumFrame(spanStart: Long, spanEnd: Long, ui: SdrUiState) {
        frameCounter++
        if (!baselineCaptured && frameCounter >= 6L) {
            System.arraycopy(panoramaRaw, 0, baselineArray, 0, PANORAMA_BINS)
            baselineCaptured = true
        }

        for (i in 0 until PANORAMA_BINS) {
            val v = if (ui.baseSubtractionEnabled) {
                (-110f + (panoramaRaw[i] - baselineArray[i])).coerceIn(-120f, 0f)
            } else {
                panoramaRaw[i]
            }
            panoramaDisplay[i] = v
            if (v > peakHoldArray[i]) {
                peakHoldArray[i] = v
            } else if (ui.peakHoldEnabled) {
                peakHoldArray[i] = (peakHoldArray[i] - 0.04f).coerceAtLeast(v)
            }
        }

        waterfallBuffer.pushRow(panoramaDisplay)

        _spectrumState.value = SpectrumPlotState(
            hasSignalData = true,
            livePsd = panoramaDisplay.copyOf(),
            peakHoldPsd = peakHoldArray.copyOf(),
            baselinePsd = baselineArray.copyOf(),
            waterfallBitmap = waterfallBuffer.bitmap,
            waterfallFrameId = frameCounter,
            spanStartHz = spanStart,
            spanEndHz = spanEnd
        )
    }

    private fun resampleFftToPanorama(fftDb: FloatArray, out: FloatArray) {
        val srcLen = fftDb.size
        val dstLen = out.size
        val binsPerPixel = srcLen.toFloat() / dstLen.toFloat()
        for (i in 0 until dstLen) {
            val startIdx = (i * binsPerPixel).toInt().coerceIn(0, srcLen - 1)
            val endIdx = (((i + 1) * binsPerPixel).toInt() - 1).coerceIn(startIdx, srcLen - 1)
            var maxVal = -120f
            for (k in startIdx..endIdx) {
                if (fftDb[k] > maxVal) maxVal = fftDb[k]
            }
            out[i] = if (out[i] <= -119.5f) maxVal else (out[i] * 0.25f + maxVal * 0.75f)
        }
    }

    private fun stitchHopIntoPanorama(
        fftDb: FloatArray,
        hopCenterHz: Long,
        spanStartHz: Long,
        spanEndHz: Long,
        panoramaOut: FloatArray
    ) {
        val spanHz = (spanEndHz - spanStartHz).coerceAtLeast(1L).toDouble()
        val isSingleNativeHop = (spanEndHz - spanStartHz) <= SAMPLE_RATE_HZ.toLong()
        val usableStartHz = if (isSingleNativeHop) {
            spanStartHz
        } else {
            (hopCenterHz - USABLE_HOP_BW_HZ / 2L).coerceAtLeast(spanStartHz)
        }
        val usableEndHz = if (isSingleNativeHop) {
            spanEndHz
        } else {
            (hopCenterHz + USABLE_HOP_BW_HZ / 2L).coerceAtMost(spanEndHz)
        }
        val startBin = (((usableStartHz - spanStartHz) / spanHz) * (PANORAMA_BINS - 1)).toInt()
            .coerceIn(0, PANORAMA_BINS - 1)
        val endBin = (((usableEndHz - spanStartHz) / spanHz) * (PANORAMA_BINS - 1)).toInt()
            .coerceIn(startBin, PANORAMA_BINS - 1)

        val fftLowHz = hopCenterHz - SAMPLE_RATE_HZ / 2.0
        val binHz = spanHz / (PANORAMA_BINS - 1)
        val halfBinHz = binHz * 0.5
        for (b in startBin..endBin) {
            val freqHz = spanStartHz + b * binHz
            val fLow = (((freqHz - halfBinHz - fftLowHz) / SAMPLE_RATE_HZ.toDouble()) * (fftDb.size - 1))
                .toInt().coerceIn(0, fftDb.size - 1)
            val fHigh = (((freqHz + halfBinHz - fftLowHz) / SAMPLE_RATE_HZ.toDouble()) * (fftDb.size - 1))
                .toInt().coerceIn(fLow, fftDb.size - 1)

            var peakDb = -120f
            for (k in fLow..fHigh) {
                if (fftDb[k] > peakDb) peakDb = fftDb[k]
            }
            panoramaOut[b] = if (panoramaOut[b] <= -119.5f) {
                peakDb
            } else {
                panoramaOut[b] * 0.25f + peakDb * 0.75f
            }
        }
    }

    private fun syncDriverParams() {
        val ui = _uiState.value
        usbDriver.setSampleRateHz(SAMPLE_RATE_HZ)
        usbDriver.setGainDb(ui.gainDb)
        usbDriver.setCenterFrequencyHz(ui.cursorFreqHz)
    }

    fun toggleStreaming() {
        if (_uiState.value.isStreaming) {
            stopStreaming()
        } else {
            startStreaming()
        }
    }

    fun startStreaming() {
        if (!usbDriver.isHardwareConnected) {
            _uiState.update { it.copy(isStreaming = true) }
            scanAndConnectUsb()
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            usbDriver.recoverBulkEndpoint()
        }
        if (_uiState.value.demodMode != DemodMode.OFF) {
            audioDemodulator.start()
        }
        _uiState.update {
            it.copy(
                isStreaming = true,
                statusBannerMessage = "Live streaming started"
            )
        }
    }

    fun stopStreaming() {
        if (iqRecorder.isRecording) {
            val stop = iqRecorder.stopRecording()
            _uiState.update {
                it.copy(
                    recordingState = RecordingState(
                        isRecording = false,
                        lastSavedMessage = stop?.let { res ->
                            "Saved ${res.bytesWritten / 1024} KB to ${res.locationLabel}"
                        }
                    )
                )
            }
        }
        audioDemodulator.stop()
        drainDspChannel()
        _uiState.update {
            it.copy(
                isStreaming = false,
                statusBannerMessage = "Streaming paused"
            )
        }
    }

    fun scanAndConnectUsb() {
        when (usbDriver.requestOrOpenDetailed()) {
            UsbConnectResult.CONNECTED -> {
                syncDriverParams()
                if (_uiState.value.isStreaming && _uiState.value.demodMode != DemodMode.OFF) {
                    audioDemodulator.start()
                }
                val diag = usbDriver.tunerDiagnosticSummary(_uiState.value.cursorFreqHz)
                _uiState.update {
                    it.copy(
                        hardwareStatusTag = usbDriver.hardwareTag,
                        usbConnected = true,
                        statusBannerMessage = diag ?: "Connected RTL-SDR USB dongle"
                    )
                }
            }
            UsbConnectResult.PERMISSION_REQUESTED -> {
                _uiState.update {
                    it.copy(
                        hardwareStatusTag = usbDriver.hardwareTag,
                        statusBannerMessage = "Grant USB OTG permission in system dialog"
                    )
                }
            }
            UsbConnectResult.NO_DEVICE -> {
                _uiState.update {
                    it.copy(
                        usbConnected = false,
                        hardwareStatusTag = usbDriver.hardwareTag,
                        statusBannerMessage = "No RTL-SDR USB dongle detected on OTG"
                    )
                }
            }
            UsbConnectResult.OPEN_FAILED -> {
                _uiState.update {
                    it.copy(
                        usbConnected = false,
                        hardwareStatusTag = usbDriver.hardwareTag,
                        statusBannerMessage = "Failed to initialize RTL2832U USB device"
                    )
                }
            }
        }
    }

    fun selectHardwareMode(mode: HardwareMode) {
        usbDriver.setPreferredVariant(mode)
        when (usbDriver.requestOrOpenDetailed()) {
            UsbConnectResult.CONNECTED -> {
                syncDriverParams()
                if (_uiState.value.isStreaming && _uiState.value.demodMode != DemodMode.OFF) {
                    audioDemodulator.start()
                }
                val diag = usbDriver.tunerDiagnosticSummary(_uiState.value.cursorFreqHz)
                _uiState.update {
                    it.copy(
                        hardwareMode = mode,
                        usbConnected = true,
                        hardwareStatusTag = usbDriver.hardwareTag,
                        statusBannerMessage = diag ?: "Active hardware: ${mode.displayName}"
                    )
                }
            }
            UsbConnectResult.PERMISSION_REQUESTED -> {
                _uiState.update {
                    it.copy(
                        hardwareMode = mode,
                        hardwareStatusTag = usbDriver.hardwareTag,
                        statusBannerMessage = "Grant USB OTG permission to use ${mode.shortLabel}"
                    )
                }
            }
            UsbConnectResult.NO_DEVICE -> {
                _uiState.update {
                    it.copy(
                        hardwareMode = mode,
                        usbConnected = false,
                        hardwareStatusTag = usbDriver.hardwareTag,
                        statusBannerMessage = "No RTL-SDR USB dongle detected on OTG"
                    )
                }
            }
            UsbConnectResult.OPEN_FAILED -> {
                _uiState.update {
                    it.copy(
                        hardwareMode = mode,
                        usbConnected = false,
                        hardwareStatusTag = usbDriver.hardwareTag,
                        statusBannerMessage = "Failed to open ${mode.displayName} over USB"
                    )
                }
            }
        }
    }

    fun setOperatingMode(mode: OperatingMode) {
        val ui = _uiState.value
        _uiState.update { it.copy(operatingMode = mode) }
        val newStart = if (mode == OperatingMode.LOCK) {
            (ui.cursorFreqHz - SAMPLE_RATE_HZ / 2L).coerceAtLeast(0L)
        } else {
            ui.spanStartHz
        }
        val newEnd = if (mode == OperatingMode.LOCK) newStart + SAMPLE_RATE_HZ else ui.spanEndHz
        drainDspChannel()
        panoramaRaw.fill(-120f)
        panoramaDisplay.fill(-120f)
        _spectrumState.update {
            it.copy(spanStartHz = newStart, spanEndHz = newEnd)
        }
        waterfallBuffer.clear()
        resetPeakHold()
    }

    fun selectBandPreset(preset: BandPreset) {
        val currentDemod = _uiState.value.demodMode
        val syncedDemod = if (currentDemod == DemodMode.OFF) {
            DemodMode.OFF
        } else {
            preset.defaultDemod.also { audioDemodulator.mode = it }
        }
        // Default sweep width equals the active RTL-SDR bandwidth (2.4 MHz) centered on preset frequency
        val defaultStart = (preset.defaultCenterHz - SAMPLE_RATE_HZ / 2L).coerceAtLeast(500_000L)
        val defaultEnd = (defaultStart + SAMPLE_RATE_HZ).coerceAtMost(1_766_000_000L)
        drainDspChannel()
        _uiState.update {
            it.copy(
                activeBand = preset,
                operatingMode = OperatingMode.SWEEP,
                spanStartHz = defaultStart,
                spanEndHz = defaultEnd,
                cursorFreqHz = preset.defaultCenterHz,
                demodMode = syncedDemod
            )
        }
        panoramaRaw.fill(-120f)
        panoramaDisplay.fill(-120f)
        _spectrumState.update {
            it.copy(spanStartHz = defaultStart, spanEndHz = defaultEnd)
        }
        baselineCaptured = false
        waterfallBuffer.clear()
        resetPeakHold()
        if (!_uiState.value.isStreaming && usbDriver.isHardwareConnected) {
            viewModelScope.launch(Dispatchers.IO) {
                usbDriver.setCenterFrequencyHz(preset.defaultCenterHz)
            }
        }
    }

    fun tuneCustomFrequencyMhz(freqMhz: Double) {
        val ui = _uiState.value
        val freqHz = (freqMhz * 1_000_000.0).toLong().coerceIn(500_000L, 1_766_000_000L)
        val matchedBand = findMatchingBandPreset(freqHz, ui.activeBand)
        val currentSpan = (ui.spanEndHz - ui.spanStartHz).coerceIn(MIN_SWEEP_SPAN_HZ, MAX_SWEEP_SPAN_HZ)
        val halfSpan = currentSpan / 2L
        val newStart = (freqHz - halfSpan).coerceAtLeast(500_000L)
        val newEnd = (newStart + currentSpan).coerceAtMost(1_766_000_000L)
        val syncedDemod = syncFmDemodForFrequency(ui.demodMode, freqHz)
        val plotStart = if (ui.operatingMode == OperatingMode.LOCK) {
            (freqHz - SAMPLE_RATE_HZ / 2L).coerceAtLeast(0L)
        } else {
            newStart
        }
        val plotEnd = if (ui.operatingMode == OperatingMode.LOCK) plotStart + SAMPLE_RATE_HZ else newEnd

        drainDspChannel()
        _uiState.update {
            it.copy(
                activeBand = matchedBand,
                spanStartHz = newStart,
                spanEndHz = newEnd,
                cursorFreqHz = freqHz,
                demodMode = syncedDemod
            )
        }
        panoramaRaw.fill(-120f)
        panoramaDisplay.fill(-120f)
        _spectrumState.update {
            it.copy(spanStartHz = plotStart, spanEndHz = plotEnd)
        }
        baselineCaptured = false
        waterfallBuffer.clear()
        resetPeakHold()
        if (!ui.isStreaming && usbDriver.isHardwareConnected) {
            viewModelScope.launch(Dispatchers.IO) {
                usbDriver.setCenterFrequencyHz(freqHz)
            }
        }
    }

    fun setSweepSpanByStartStopMhz(startMhz: Double, stopMhz: Double) {
        val rawStart = (startMhz * 1_000_000.0).toLong().coerceIn(500_000L, 1_765_800_000L)
        val rawEnd = (stopMhz * 1_000_000.0).toLong()
            .coerceIn(rawStart + MIN_SWEEP_SPAN_HZ, (rawStart + MAX_SWEEP_SPAN_HZ).coerceAtMost(1_766_000_000L))
        val center = (rawStart + rawEnd) / 2L
        applySweepSpanHz(startHz = rawStart, endHz = rawEnd, targetCursorHz = center)
    }

    fun setSweepSpanByCenterAndOffsetMhz(centerMhz: Double, halfSpanMhz: Double) {
        val centerHz = (centerMhz * 1_000_000.0).toLong().coerceIn(600_000L, 1_765_900_000L)
        val halfHz = (halfSpanMhz * 1_000_000.0).toLong().coerceIn(MIN_SWEEP_SPAN_HZ / 2L, MAX_SWEEP_SPAN_HZ / 2L)
        val startHz = (centerHz - halfHz).coerceAtLeast(500_000L)
        val endHz = (centerHz + halfHz).coerceIn(startHz + MIN_SWEEP_SPAN_HZ, 1_766_000_000L)
        applySweepSpanHz(startHz = startHz, endHz = endHz, targetCursorHz = centerHz)
    }

    private fun applySweepSpanHz(startHz: Long, endHz: Long, targetCursorHz: Long) {
        val ui = _uiState.value
        val clampedCursor = targetCursorHz.coerceIn(startHz, endHz)
        val matchedBand = findMatchingBandPreset(clampedCursor, ui.activeBand)
        val syncedDemod = syncFmDemodForFrequency(ui.demodMode, clampedCursor)
        drainDspChannel()
        _uiState.update {
            it.copy(
                activeBand = matchedBand,
                operatingMode = OperatingMode.SWEEP,
                spanStartHz = startHz,
                spanEndHz = endHz,
                cursorFreqHz = clampedCursor,
                demodMode = syncedDemod
            )
        }
        panoramaRaw.fill(-120f)
        panoramaDisplay.fill(-120f)
        _spectrumState.update {
            it.copy(spanStartHz = startHz, spanEndHz = endHz)
        }
        baselineCaptured = false
        waterfallBuffer.clear()
        resetPeakHold()
        if (!ui.isStreaming && usbDriver.isHardwareConnected) {
            viewModelScope.launch(Dispatchers.IO) {
                usbDriver.setCenterFrequencyHz(clampedCursor)
            }
        }
    }

    private fun findMatchingBandPreset(freqHz: Long, current: BandPreset): BandPreset {
        val matches = BandPreset.entries.filter { freqHz in it.startHz..it.endHz }
        if (matches.isEmpty()) return current
        if (current in matches && matches.size > 1) return current
        return matches.minByOrNull { it.endHz - it.startHz } ?: current
    }

    fun setFrequencyStep(step: FrequencyStep) {
        _uiState.update { it.copy(frequencyStep = step) }
    }

    fun cycleFrequencyStep() {
        val entries = FrequencyStep.entries
        val next = entries[(_uiState.value.frequencyStep.ordinal + 1) % entries.size]
        _uiState.update { it.copy(frequencyStep = next) }
    }

    fun stepFrequency(direction: Int) {
        if (direction == 0) return
        val ui = _uiState.value
        val stepHz = ui.frequencyStep.stepHz * if (direction > 0) 1L else -1L
        val newFreq = (ui.cursorFreqHz + stepHz).coerceIn(500_000L, 1_766_000_000L)
        if (newFreq == ui.cursorFreqHz) return

        val syncedDemod = syncFmDemodForFrequency(ui.demodMode, newFreq)

        if (ui.operatingMode == OperatingMode.LOCK) {
            val lockStart = (newFreq - SAMPLE_RATE_HZ / 2L).coerceAtLeast(0L)
            val lockEnd = lockStart + SAMPLE_RATE_HZ
            val currentSpan = (ui.spanEndHz - ui.spanStartHz).coerceIn(MIN_SWEEP_SPAN_HZ, MAX_SWEEP_SPAN_HZ)
            val spanShiftStart = if (newFreq < ui.spanStartHz || newFreq > ui.spanEndHz) {
                (newFreq - currentSpan / 2L).coerceIn(500_000L, 1_766_000_000L - currentSpan)
            } else {
                ui.spanStartHz
            }
            val spanShiftEnd = if (newFreq < ui.spanStartHz || newFreq > ui.spanEndHz) {
                (spanShiftStart + currentSpan).coerceAtMost(1_766_000_000L)
            } else {
                ui.spanEndHz
            }
            drainDspChannel()
            panoramaRaw.fill(-120f)
            panoramaDisplay.fill(-120f)
            baselineCaptured = false
            waterfallBuffer.clear()
            resetPeakHold()
            _uiState.update {
                it.copy(
                    spanStartHz = spanShiftStart,
                    spanEndHz = spanShiftEnd,
                    cursorFreqHz = newFreq,
                    demodMode = syncedDemod
                )
            }
            _spectrumState.update {
                it.copy(spanStartHz = lockStart, spanEndHz = lockEnd)
            }
        } else {
            val currentSpan = (ui.spanEndHz - ui.spanStartHz).coerceIn(MIN_SWEEP_SPAN_HZ, MAX_SWEEP_SPAN_HZ)
            if (newFreq < ui.spanStartHz || newFreq > ui.spanEndHz) {
                val newStart = (newFreq - currentSpan / 2L).coerceIn(500_000L, 1_766_000_000L - currentSpan)
                val newEnd = (newStart + currentSpan).coerceAtMost(1_766_000_000L)
                drainDspChannel()
                panoramaRaw.fill(-120f)
                panoramaDisplay.fill(-120f)
                baselineCaptured = false
                waterfallBuffer.clear()
                resetPeakHold()
                _uiState.update {
                    it.copy(
                        spanStartHz = newStart,
                        spanEndHz = newEnd,
                        cursorFreqHz = newFreq,
                        demodMode = syncedDemod
                    )
                }
                _spectrumState.update {
                    it.copy(spanStartHz = newStart, spanEndHz = newEnd)
                }
            } else {
                _uiState.update {
                    it.copy(
                        cursorFreqHz = newFreq,
                        demodMode = syncedDemod
                    )
                }
            }
        }

        if (!ui.isStreaming && usbDriver.isHardwareConnected) {
            viewModelScope.launch(Dispatchers.IO) {
                usbDriver.setCenterFrequencyHz(newFreq)
            }
        }
    }

    fun setCursorNormalized(fraction: Float) {
        val spec = _spectrumState.value
        val clamped = fraction.coerceIn(0f, 1f)
        val newFreq = (spec.spanStartHz + clamped * (spec.spanEndHz - spec.spanStartHz)).toLong()
        val syncedDemod = syncFmDemodForFrequency(_uiState.value.demodMode, newFreq)
        _uiState.update { it.copy(cursorFreqHz = newFreq, demodMode = syncedDemod) }
    }

    private fun syncFmDemodForFrequency(current: DemodMode, freqHz: Long): DemodMode {
        val next = when {
            current != DemodMode.NFM && current != DemodMode.WFM -> current
            freqHz in 87_500_000L..108_100_000L -> DemodMode.WFM
            else -> DemodMode.NFM
        }
        if (next != audioDemodulator.mode) {
            audioDemodulator.mode = next
        }
        return next
    }

    fun setGainDb(gainDb: Float) {
        val clamped = gainDb.coerceIn(0f, 49.6f)
        _uiState.update { it.copy(gainDb = clamped) }
        if (usbDriver.isHardwareConnected) {
            viewModelScope.launch(Dispatchers.IO) {
                usbDriver.setGainDb(clamped)
            }
        }
    }

    fun stepGain(deltaDb: Float) {
        setGainDb(_uiState.value.gainDb + deltaDb)
    }

    fun setDemodMode(mode: DemodMode) {
        val next = if (_uiState.value.demodMode == mode) DemodMode.OFF else mode
        audioDemodulator.mode = next
        if (next == DemodMode.OFF) {
            audioDemodulator.stop()
        } else if (usbDriver.isHardwareConnected && _uiState.value.isStreaming) {
            audioDemodulator.start()
        }
        _uiState.update { it.copy(demodMode = next) }
    }

    fun setAudioVolume(volume: Float) {
        val clamped = volume.coerceIn(0f, 1f)
        audioDemodulator.volume = clamped
        _uiState.update { it.copy(audioVolume = clamped) }
    }

    fun toggleBaselineSubtraction() {
        val next = !_uiState.value.baseSubtractionEnabled
        if (next && _spectrumState.value.hasSignalData) {
            System.arraycopy(panoramaRaw, 0, baselineArray, 0, PANORAMA_BINS)
            baselineCaptured = true
        }
        _uiState.update { it.copy(baseSubtractionEnabled = next) }
    }

    fun togglePeakHold() {
        val next = !_uiState.value.peakHoldEnabled
        if (next && _spectrumState.value.hasSignalData) {
            System.arraycopy(panoramaDisplay, 0, peakHoldArray, 0, PANORAMA_BINS)
        }
        _uiState.update { it.copy(peakHoldEnabled = next) }
    }

    private fun resetPeakHold() {
        if (_spectrumState.value.hasSignalData) {
            System.arraycopy(panoramaDisplay, 0, peakHoldArray, 0, PANORAMA_BINS)
        } else {
            peakHoldArray.fill(-120f)
        }
    }

    fun toggleRecording() {
        if (!usbDriver.isHardwareConnected && !iqRecorder.isRecording) {
            _uiState.update {
                it.copy(statusBannerMessage = "Connect an RTL-SDR USB dongle before recording IQ")
            }
            return
        }
        if (iqRecorder.isRecording) {
            val stop = iqRecorder.stopRecording()
            _uiState.update {
                it.copy(
                    recordingState = RecordingState(
                        isRecording = false,
                        lastSavedMessage = stop?.let { res ->
                            "Saved ${res.bytesWritten / 1024} KB to ${res.locationLabel}"
                        }
                    ),
                    statusBannerMessage = stop?.let { res -> "Saved ${res.locationLabel}" }
                )
            }
        } else {
            val res = iqRecorder.startRecording(_uiState.value.cursorFreqHz)
            res.onSuccess { start ->
                _uiState.update {
                    it.copy(
                        recordingState = RecordingState(
                            isRecording = true,
                            fileName = start.fileName,
                            bytesWritten = 0L
                        ),
                        statusBannerMessage = "Recording .cu8 IQ: ${start.fileName}"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        recordingState = RecordingState(
                            isRecording = false,
                            errorMessage = err.localizedMessage ?: "Recording failed"
                        )
                    )
                }
            }
        }
    }

    fun openCopilot() {
        val crop = if (_spectrumState.value.hasSignalData) {
            waterfallBuffer.cropAroundCursor(cursorFraction())
        } else null
        _uiState.update {
            it.copy(
                isCopilotExpanded = true,
                contextWaterfallCrop = crop
            )
        }
        if (_uiState.value.copilotMessages.isEmpty()) {
            submitCopilotPrompt("")
        }
    }

    fun closeCopilot() {
        _uiState.update { it.copy(isCopilotExpanded = false) }
    }

    fun submitCopilotPrompt(promptText: String) {
        val trimmed = promptText.trim()
        val hasStream = _spectrumState.value.hasSignalData
        val crop = if (hasStream) waterfallBuffer.cropAroundCursor(cursorFraction()) else null
        val telemetry = buildTelemetryPayload()

        if (trimmed.isNotEmpty()) {
            val userMsg = CopilotMessage(
                id = System.currentTimeMillis(),
                isUser = true,
                timestampLabel = "Now",
                summaryText = trimmed
            )
            _uiState.update {
                it.copy(
                    isCopilotExpanded = true,
                    isCopilotGenerating = true,
                    contextWaterfallCrop = crop,
                    copilotMessages = it.copilotMessages + userMsg
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    isCopilotExpanded = true,
                    isCopilotGenerating = true,
                    contextWaterfallCrop = crop
                )
            }
        }

        viewModelScope.launch {
            val reply = copilotRepository.analyzeSignal(
                prompt = trimmed,
                waterfallCrop = crop,
                telemetry = telemetry,
                hasHardwareStream = hasStream,
                history = _uiState.value.copilotMessages
            )
            _uiState.update {
                it.copy(
                    isCopilotGenerating = false,
                    copilotMessages = it.copilotMessages + reply,
                    copilotPreviewSnippet = copilotRepository.buildLivePreviewSnippet(
                        telemetry,
                        hasHardwareStream = hasStream
                    )
                )
            }
        }
    }

    fun executeCopilotAction(action: CopilotAction) {
        when (action) {
            is CopilotAction.LockAndDemod -> {
                val lockStart = (action.freqHz - SAMPLE_RATE_HZ / 2L).coerceAtLeast(0L)
                val lockEnd = lockStart + SAMPLE_RATE_HZ
                val ui = _uiState.value
                val sweepSpan = (ui.spanEndHz - ui.spanStartHz).coerceIn(SAMPLE_RATE_HZ.toLong(), 50_000_000L)
                val keepSweepStart = if (action.freqHz in ui.spanStartHz..ui.spanEndHz) {
                    ui.spanStartHz
                } else {
                    (action.freqHz - sweepSpan / 2L).coerceAtLeast(500_000L)
                }
                val keepSweepEnd = if (action.freqHz in ui.spanStartHz..ui.spanEndHz) {
                    ui.spanEndHz
                } else {
                    keepSweepStart + sweepSpan
                }
                drainDspChannel()
                _uiState.update {
                    it.copy(
                        operatingMode = OperatingMode.LOCK,
                        cursorFreqHz = action.freqHz,
                        spanStartHz = keepSweepStart,
                        spanEndHz = keepSweepEnd,
                        demodMode = action.demodMode,
                        statusBannerMessage = "Locked ${String.format(java.util.Locale.US, "%.3f MHz", action.freqHz / 1_000_000.0)} • ${action.demodMode.label}"
                    )
                }
                _spectrumState.update {
                    it.copy(spanStartHz = lockStart, spanEndHz = lockEnd)
                }
                audioDemodulator.mode = action.demodMode
                if (action.demodMode != DemodMode.OFF && usbDriver.isHardwareConnected && _uiState.value.isStreaming) {
                    audioDemodulator.start()
                }
                if (!_uiState.value.isStreaming && usbDriver.isHardwareConnected) {
                    viewModelScope.launch(Dispatchers.IO) {
                        usbDriver.setCenterFrequencyHz(action.freqHz)
                    }
                }
            }
            is CopilotAction.SetGain -> {
                setGainDb(action.gainDb)
                _uiState.update {
                    it.copy(statusBannerMessage = "Gain set to ${action.gainDb.toInt()} dB")
                }
            }
            is CopilotAction.SaveIq -> {
                toggleRecording()
            }
        }
    }

    fun clearStatusBanner() {
        _uiState.update { it.copy(statusBannerMessage = null) }
    }

    private fun cursorFraction(): Float {
        val spec = _spectrumState.value
        val span = (spec.spanEndHz - spec.spanStartHz).coerceAtLeast(1L).toFloat()
        return ((_uiState.value.cursorFreqHz - spec.spanStartHz).toFloat() / span).coerceIn(0f, 1f)
    }

    private fun buildTelemetryPayload(
        state: SdrUiState = _uiState.value,
        metrics: SignalMetrics = state.signalMetrics
    ): RfTelemetryPayload {
        return RfTelemetryPayload(
            centerFreqHz = state.cursorFreqHz,
            spanStartHz = state.spanStartHz,
            spanEndHz = state.spanEndHz,
            obwHz = metrics.obwHz,
            snrDb = metrics.snrDb,
            paprDb = metrics.paprDb,
            dutyCyclePct = metrics.dutyCyclePct,
            peakDbFs = metrics.peakDbFs,
            detectedModulation = metrics.modulation.label,
            modulationBadge = metrics.modulation.badgeCode,
            confidencePct = metrics.confidencePct,
            gainDb = state.gainDb,
            hardwareMode = state.hardwareMode.displayName,
            operatingMode = state.operatingMode.name,
            adcClipping = metrics.adcClipping,
            burstDurationMs = metrics.burstDurationMs,
            symbolRateEstBps = metrics.symbolRateEstBps
        )
    }

    override fun onCleared() {
        super.onCleared()
        usbReaderJob?.cancel()
        dspJob?.cancel()
        batteryJob?.cancel()
        dspChannel.close()
        if (iqRecorder.isRecording) {
            iqRecorder.stopRecording()
        }
        audioDemodulator.stop()
        usbDriver.unregisterUsbReceiver()
        usbDriver.close()
    }
}
