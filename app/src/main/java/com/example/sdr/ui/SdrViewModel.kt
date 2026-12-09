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
import com.example.sdr.model.HardwareMode
import com.example.sdr.model.ModulationType
import com.example.sdr.model.OperatingMode
import com.example.sdr.model.RecordingState
import com.example.sdr.model.RfTelemetryPayload
import com.example.sdr.model.SignalMetrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    val spanStartHz: Long = BandPreset.ISM_433.startHz,
    val spanEndHz: Long = BandPreset.ISM_433.endHz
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
    val batteryLevelPct: Int = 100,
    val activeBand: BandPreset = BandPreset.ISM_433,
    val operatingMode: OperatingMode = OperatingMode.SWEEP,
    val spanStartHz: Long = BandPreset.ISM_433.startHz,
    val spanEndHz: Long = BandPreset.ISM_433.endHz,
    val cursorFreqHz: Long = BandPreset.ISM_433.defaultCenterHz,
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
        private const val SAMPLE_RATE_HZ = 2_400_000
        private const val USABLE_HOP_BW_HZ = 2_000_000L
        private const val PANORAMA_BINS = 512
        private const val FFT_BINS = FftProcessor.DEFAULT_FFT_SIZE
        private const val IQ_FRAME_BYTES = 16_384
        private const val LOCK_CHUNKS_PER_FRAME = 4
    }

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

    private val usbDriver: UsbRtlSdrDriver
    private var dspJob: Job? = null
    private var batteryJob: Job? = null

    private val iqBuffer = ByteArray(IQ_FRAME_BYTES)
    private val lockFrameBuffer = ByteArray(IQ_FRAME_BYTES * LOCK_CHUNKS_PER_FRAME)
    private val fftOutput = FloatArray(FFT_BINS)
    private val panoramaRaw = FloatArray(PANORAMA_BINS) { -120f }
    private val panoramaDisplay = FloatArray(PANORAMA_BINS) { -120f }
    private val peakHoldArray = FloatArray(PANORAMA_BINS) { -120f }
    private val baselineArray = FloatArray(PANORAMA_BINS) { -120f }
    private var baselineCaptured = false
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
                if (_uiState.value.demodMode != DemodMode.OFF) {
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
            if (_uiState.value.demodMode != DemodMode.OFF) {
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
        startDspLoop()
    }

    private fun resetToDisconnectedState(banner: String? = null) {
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

    private fun startDspLoop() {
        dspJob = viewModelScope.launch(Dispatchers.Default) {
            var consecutiveReadErrors = 0
            var lastSweepHopFreqHz = -1L

            while (isActive) {
                if (!usbDriver.isHardwareConnected) {
                    consecutiveReadErrors = 0
                    lastSweepHopFreqHz = -1L
                    delay(200L)
                    continue
                }

                val ui = _uiState.value
                val expectedTag = usbDriver.hardwareTag
                if (!ui.usbConnected || ui.hardwareStatusTag != expectedTag) {
                    _uiState.update {
                        it.copy(usbConnected = true, hardwareStatusTag = expectedTag)
                    }
                }

                val spanStart = ui.spanStartHz
                val spanEnd = ui.spanEndHz
                val totalSpan = (spanEnd - spanStart).coerceAtLeast(SAMPLE_RATE_HZ.toLong())
                val cursorFreq = ui.cursorFreqHz.coerceIn(spanStart, spanEnd)

                var frameClipped = false
                var cursorCaptured = false
                var receivedAnySamples = false

                if (ui.operatingMode == OperatingMode.LOCK) {
                    val lockStart = (cursorFreq - SAMPLE_RATE_HZ / 2L).coerceAtLeast(500_000L)
                    val lockEnd = lockStart + SAMPLE_RATE_HZ
                    if (lastSweepHopFreqHz != cursorFreq) {
                        usbDriver.setCenterFrequencyHz(cursorFreq)
                        lastSweepHopFreqHz = cursorFreq
                    }

                    var lockBytes = 0
                    for (chunk in 0 until LOCK_CHUNKS_PER_FRAME) {
                        if (!isActive || !usbDriver.isHardwareConnected) break
                        val read = usbDriver.readIqSamples(iqBuffer)
                        if (read >= FFT_BINS * 2) {
                            consecutiveReadErrors = 0
                            receivedAnySamples = true
                            val copyLen = read.coerceAtMost(lockFrameBuffer.size - lockBytes)
                            if (copyLen > 0) {
                                System.arraycopy(iqBuffer, 0, lockFrameBuffer, lockBytes, copyLen)
                                lockBytes += copyLen
                            }
                            audioDemodulator.processAndPlay(
                                iqBytes = iqBuffer,
                                iqByteCount = read,
                                sampleRateHz = SAMPLE_RATE_HZ,
                                targetOffsetHz = 0f
                            )
                            if (iqRecorder.isRecording) {
                                val totalBytes = iqRecorder.writeChunk(iqBuffer, read)
                                _uiState.update {
                                    it.copy(recordingState = it.recordingState.copy(bytesWritten = totalBytes))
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
                                delay(25L)
                            }
                            break
                        }
                    }

                    if (lockBytes >= FFT_BINS * 2 && usbDriver.isHardwareConnected) {
                        fftProcessor.processAveragedFrame(lockFrameBuffer, lockBytes, fftOutput)
                        frameClipped = fftProcessor.lastFrameClipped
                        resampleFftToPanorama(fftOutput, panoramaRaw)
                        runChannelAnalysis(
                            iqBytes = lockFrameBuffer,
                            iqByteCount = lockBytes,
                            targetOffsetHz = 0f,
                            cursorFreqHz = cursorFreq,
                            spanStartHz = lockStart,
                            spanEndHz = lockEnd,
                            adcClipped = frameClipped
                        )
                        publishSpectrumFrame(lockStart, lockEnd, ui)
                    }
                } else {
                    val hopCount = ((totalSpan + USABLE_HOP_BW_HZ - 1L) / USABLE_HOP_BW_HZ)
                        .toInt()
                        .coerceIn(1, 16)

                    for (hop in 0 until hopCount) {
                        if (!isActive || !usbDriver.isHardwareConnected) break
                        val hopStartHz = spanStart + hop * USABLE_HOP_BW_HZ
                        val hopEndHz = (hopStartHz + USABLE_HOP_BW_HZ).coerceAtMost(spanEnd)
                        val hopCenterHz = (hopStartHz + hopEndHz) / 2L

                        if (lastSweepHopFreqHz != hopCenterHz) {
                            usbDriver.setCenterFrequencyHz(hopCenterHz)
                            lastSweepHopFreqHz = hopCenterHz
                            if (hopCount > 1) {
                                // Flush one stale USB FIFO frame from the previous hop frequency
                                usbDriver.readIqSamples(iqBuffer)
                            }
                        }

                        val read = usbDriver.readIqSamples(iqBuffer)
                        if (read >= FFT_BINS * 2) {
                            consecutiveReadErrors = 0
                            receivedAnySamples = true
                            fftProcessor.processAveragedFrame(iqBuffer, read, fftOutput)
                            if (fftProcessor.lastFrameClipped) frameClipped = true
                            stitchHopIntoPanorama(
                                fftDb = fftOutput,
                                hopCenterHz = hopCenterHz,
                                spanStartHz = spanStart,
                                spanEndHz = spanEnd,
                                panoramaOut = panoramaRaw
                            )

                            val halfHopSpan = SAMPLE_RATE_HZ / 2L
                            if (!cursorCaptured && abs(cursorFreq - hopCenterHz) <= halfHopSpan) {
                                val offsetHz = (cursorFreq - hopCenterHz).toFloat()
                                audioDemodulator.processAndPlay(
                                    iqBytes = iqBuffer,
                                    iqByteCount = read,
                                    sampleRateHz = SAMPLE_RATE_HZ,
                                    targetOffsetHz = offsetHz
                                )
                                runChannelAnalysis(
                                    iqBytes = iqBuffer,
                                    iqByteCount = read,
                                    targetOffsetHz = offsetHz,
                                    cursorFreqHz = cursorFreq,
                                    spanStartHz = spanStart,
                                    spanEndHz = spanEnd,
                                    adcClipped = frameClipped
                                )
                                if (iqRecorder.isRecording) {
                                    val totalBytes = iqRecorder.writeChunk(iqBuffer, read)
                                    _uiState.update {
                                        it.copy(recordingState = it.recordingState.copy(bytesWritten = totalBytes))
                                    }
                                }
                                // Keep audio flowing slightly longer on active cursor hop during multi-hop sweeps
                                if (hopCount > 1 && ui.demodMode != DemodMode.OFF) {
                                    for (extra in 0 until 2) {
                                        if (!isActive || !usbDriver.isHardwareConnected) break
                                        val extraRead = usbDriver.readIqSamples(iqBuffer)
                                        if (extraRead > 0) {
                                            audioDemodulator.processAndPlay(
                                                iqBytes = iqBuffer,
                                                iqByteCount = extraRead,
                                                sampleRateHz = SAMPLE_RATE_HZ,
                                                targetOffsetHz = offsetHz
                                            )
                                        }
                                    }
                                }
                                cursorCaptured = true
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
                                delay(25L)
                            }
                            break
                        }
                    }
                    if (receivedAnySamples && usbDriver.isHardwareConnected) {
                        publishSpectrumFrame(spanStart, spanEnd, ui)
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
        val usableStartHz = (hopCenterHz - USABLE_HOP_BW_HZ / 2L).coerceAtLeast(spanStartHz)
        val usableEndHz = (hopCenterHz + USABLE_HOP_BW_HZ / 2L).coerceAtMost(spanEndHz)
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

    fun scanAndConnectUsb() {
        when (usbDriver.requestOrOpenDetailed()) {
            UsbConnectResult.CONNECTED -> {
                syncDriverParams()
                if (_uiState.value.demodMode != DemodMode.OFF) {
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
                if (_uiState.value.demodMode != DemodMode.OFF) {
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
            (ui.cursorFreqHz - SAMPLE_RATE_HZ / 2L).coerceAtLeast(500_000L)
        } else {
            ui.spanStartHz
        }
        val newEnd = if (mode == OperatingMode.LOCK) newStart + SAMPLE_RATE_HZ else ui.spanEndHz
        panoramaRaw.fill(-120f)
        panoramaDisplay.fill(-120f)
        _spectrumState.update {
            it.copy(spanStartHz = newStart, spanEndHz = newEnd)
        }
        waterfallBuffer.clear()
        resetPeakHold()
    }

    fun selectBandPreset(preset: BandPreset) {
        val syncedDemod = syncFmDemodForFrequency(_uiState.value.demodMode, preset.defaultCenterHz)
        _uiState.update {
            it.copy(
                activeBand = preset,
                spanStartHz = preset.startHz,
                spanEndHz = preset.endHz,
                cursorFreqHz = preset.defaultCenterHz,
                demodMode = syncedDemod
            )
        }
        panoramaRaw.fill(-120f)
        panoramaDisplay.fill(-120f)
        _spectrumState.update {
            it.copy(spanStartHz = preset.startHz, spanEndHz = preset.endHz)
        }
        baselineCaptured = false
        waterfallBuffer.clear()
        resetPeakHold()
        if (usbDriver.isHardwareConnected) {
            usbDriver.setCenterFrequencyHz(preset.defaultCenterHz)
        }
    }

    fun tuneCustomFrequencyMhz(freqMhz: Double) {
        val freqHz = (freqMhz * 1_000_000.0).toLong().coerceIn(500_000L, 1_766_000_000L)
        val currentSpan = (_uiState.value.spanEndHz - _uiState.value.spanStartHz).coerceIn(2_000_000L, 20_000_000L)
        val halfSpan = currentSpan / 2L
        val newStart = (freqHz - halfSpan).coerceAtLeast(500_000L)
        val newEnd = newStart + currentSpan
        val syncedDemod = syncFmDemodForFrequency(_uiState.value.demodMode, freqHz)
        _uiState.update {
            it.copy(
                spanStartHz = newStart,
                spanEndHz = newEnd,
                cursorFreqHz = freqHz,
                demodMode = syncedDemod
            )
        }
        panoramaRaw.fill(-120f)
        panoramaDisplay.fill(-120f)
        _spectrumState.update {
            it.copy(spanStartHz = newStart, spanEndHz = newEnd)
        }
        baselineCaptured = false
        waterfallBuffer.clear()
        resetPeakHold()
        if (usbDriver.isHardwareConnected) {
            usbDriver.setCenterFrequencyHz(freqHz)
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
        usbDriver.setGainDb(clamped)
    }

    fun stepGain(deltaDb: Float) {
        setGainDb(_uiState.value.gainDb + deltaDb)
    }

    fun setDemodMode(mode: DemodMode) {
        val next = if (_uiState.value.demodMode == mode) DemodMode.OFF else mode
        audioDemodulator.mode = next
        if (next == DemodMode.OFF) {
            audioDemodulator.stop()
        } else if (usbDriver.isHardwareConnected) {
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
                val lockStart = (action.freqHz - SAMPLE_RATE_HZ / 2L).coerceAtLeast(500_000L)
                val lockEnd = lockStart + SAMPLE_RATE_HZ
                _uiState.update {
                    it.copy(
                        operatingMode = OperatingMode.LOCK,
                        cursorFreqHz = action.freqHz,
                        demodMode = action.demodMode,
                        statusBannerMessage = "Locked ${String.format(java.util.Locale.US, "%.3f MHz", action.freqHz / 1_000_000.0)} • ${action.demodMode.label}"
                    )
                }
                _spectrumState.update {
                    it.copy(spanStartHz = lockStart, spanEndHz = lockEnd)
                }
                audioDemodulator.mode = action.demodMode
                if (action.demodMode != DemodMode.OFF && usbDriver.isHardwareConnected) {
                    audioDemodulator.start()
                }
                if (usbDriver.isHardwareConnected) {
                    usbDriver.setCenterFrequencyHz(action.freqHz)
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
        dspJob?.cancel()
        batteryJob?.cancel()
        if (iqRecorder.isRecording) {
            iqRecorder.stopRecording()
        }
        audioDemodulator.stop()
        usbDriver.unregisterUsbReceiver()
        usbDriver.close()
    }
}
