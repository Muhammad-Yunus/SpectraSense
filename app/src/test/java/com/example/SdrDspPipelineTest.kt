package com.example

import com.example.sdr.dsp.FftProcessor
import com.example.sdr.dsp.ModulationClassifier
import com.example.sdr.model.ModulationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class SdrDspPipelineTest {

    @Test
    fun fftProcessor_detectsToneAtExpectedOffsetBin() {
        val fft = FftProcessor(2048)
        val iqBytes = ByteArray(2048 * 2)
        val sampleRate = 2_400_000.0
        val toneFreqOffset = 300_000.0 // +300 kHz -> bin 1024 + (0.3/2.4)*2048 = 1280

        for (n in 0 until 2048) {
            val phase = 2.0 * PI * toneFreqOffset * n / sampleRate
            val i = (127.5 + 80.0 * cos(phase)).toInt().coerceIn(0, 255)
            val q = (127.5 + 80.0 * sin(phase)).toInt().coerceIn(0, 255)
            iqBytes[n * 2] = i.toByte()
            iqBytes[n * 2 + 1] = q.toByte()
        }

        val psd = FloatArray(2048)
        fft.processFrame(iqBytes, 0, psd)

        var peakBin = 0
        var peakVal = -200f
        for (k in psd.indices) {
            if (psd[k] > peakVal) {
                peakVal = psd[k]
                peakBin = k
            }
        }

        assertEquals(1280, peakBin)
        assertTrue("Expected peak > -10 dBFS, got $peakVal", peakVal > -10f)
    }

    @Test
    fun modulationClassifier_identifiesOokBurstFromRawUint8IqBuffer() {
        val sampleRate = 2_400_000
        val samplePairs = 8192
        val iqBytes = ByteArray(samplePairs * 2)
        for (n in 0 until samplePairs) {
            // 25% duty cycle OOK keyed carrier at baseband
            val isOn = (n % 2048) in 200..712
            val env = if (isOn) 65.0 else 1.5
            val phase = 2.0 * PI * 12_000.0 * n / sampleRate.toDouble()
            val i = (127.5 + env * cos(phase)).toInt().coerceIn(0, 255)
            val q = (127.5 + env * sin(phase)).toInt().coerceIn(0, 255)
            iqBytes[n * 2] = i.toByte()
            iqBytes[n * 2 + 1] = q.toByte()
        }

        val fft = FftProcessor(2048)
        val psd = FloatArray(2048)
        fft.processFrame(iqBytes, 0, psd)

        val classifier = ModulationClassifier()
        val metrics = classifier.analyze(
            iqBytes = iqBytes,
            iqByteCount = iqBytes.size,
            sampleRateHz = sampleRate,
            targetOffsetHz = 0f,
            psdDbFs = psd,
            psdSpanStartHz = 433_920_000L - 1_200_000L,
            psdSpanEndHz = 433_920_000L + 1_200_000L,
            cursorFreqHz = 433_920_000L,
            adcClipped = fft.lastFrameClipped
        )

        assertTrue("Expected SNR > 10 dB, got ${metrics.snrDb}", metrics.snrDb > 10f)
        assertEquals(ModulationType.OOK_ASK, metrics.modulation)
        assertTrue("Expected duty cycle around 25%, got ${metrics.dutyCyclePct}", metrics.dutyCyclePct in 10f..45f)
    }

    @Test
    fun fftProcessor_processAveragedFrame_detectsWeakCarrierAboveNoiseFloor() {
        val fft = FftProcessor(2048)
        val iqBytes = ByteArray(16_384)
        val sampleRate = 2_400_000.0
        val toneFreqOffset = -300_000.0 // bin 1024 - 256 = 768

        var lfsr = 0xACE1
        for (n in 0 until (iqBytes.size / 2)) {
            lfsr = (lfsr ushr 1) xor (-(lfsr and 1) and 0xB400)
            val noiseI = ((lfsr and 0x07) - 3.5) * 1.2
            lfsr = (lfsr ushr 1) xor (-(lfsr and 1) and 0xB400)
            val noiseQ = ((lfsr and 0x07) - 3.5) * 1.2
            val phase = 2.0 * PI * toneFreqOffset * n / sampleRate
            val i = (127.5 + 32.0 * cos(phase) + noiseI).toInt().coerceIn(0, 255)
            val q = (127.5 + 32.0 * sin(phase) + noiseQ).toInt().coerceIn(0, 255)
            iqBytes[n * 2] = i.toByte()
            iqBytes[n * 2 + 1] = q.toByte()
        }

        val psd = FloatArray(2048)
        fft.processAveragedFrame(iqBytes, iqBytes.size, psd)

        var peakBin = 0
        var peakVal = -200f
        for (k in psd.indices) {
            if (psd[k] > peakVal) {
                peakVal = psd[k]
                peakBin = k
            }
        }

        assertEquals(768, peakBin)
        assertTrue("Expected averaged peak > -20 dBFS, got $peakVal", peakVal > -20f)
    }

    @Test
    fun modulationClassifier_identifiesWfmBroadcastSignal() {
        val sampleRate = 2_400_000
        val samplePairs = 8192
        val iqBytes = ByteArray(samplePairs * 2)
        var fmPhase = 0.0
        val deviationHz = 75_000.0
        val audioHz = 1_000.0

        for (n in 0 until samplePairs) {
            val instFreq = deviationHz * sin(2.0 * PI * audioHz * n / sampleRate.toDouble())
            fmPhase += 2.0 * PI * instFreq / sampleRate.toDouble()
            val i = (127.5 + 75.0 * cos(fmPhase)).toInt().coerceIn(0, 255)
            val q = (127.5 + 75.0 * sin(fmPhase)).toInt().coerceIn(0, 255)
            iqBytes[n * 2] = i.toByte()
            iqBytes[n * 2 + 1] = q.toByte()
        }

        val fft = FftProcessor(2048)
        val psd = FloatArray(2048)
        fft.processAveragedFrame(iqBytes, iqBytes.size, psd)

        val classifier = ModulationClassifier()
        val metrics = classifier.analyze(
            iqBytes = iqBytes,
            iqByteCount = iqBytes.size,
            sampleRateHz = sampleRate,
            targetOffsetHz = 0f,
            psdDbFs = psd,
            psdSpanStartHz = 100_000_000L - 1_200_000L,
            psdSpanEndHz = 100_000_000L + 1_200_000L,
            cursorFreqHz = 100_000_000L,
            adcClipped = fft.lastFrameClipped
        )

        assertTrue("Expected OBW > 85 kHz, got ${metrics.obwHz}", metrics.obwHz > 85_000.0)
        assertEquals(ModulationType.WFM_BROADCAST, metrics.modulation)
    }
}
