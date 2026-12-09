package com.example

import com.example.sdr.dsp.AudioDemodulator
import com.example.sdr.dsp.FftProcessor
import com.example.sdr.dsp.ModulationClassifier
import com.example.sdr.model.DemodMode
import com.example.sdr.model.FrequencyStep
import com.example.sdr.model.ModulationType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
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

    @Test
    fun audioDemodulator_carriesOverDecimationAcrossNonMultipleChunksWithoutDroppingSamples() {
        val sampleRate = 2_400_000
        val chunkCount = 4
        val chunkBytes = 16_384 // 8192 I/Q pairs per chunk (not divisible by 50)
        val totalPairs = (chunkCount * chunkBytes) / 2
        val fullIq = ByteArray(chunkCount * chunkBytes)

        var fmPhase = 0.0
        val carrierOffsetHz = 250_000.0
        val deviationHz = 60_000.0
        val audioHz = 800.0

        for (n in 0 until totalPairs) {
            val instFreq = carrierOffsetHz + deviationHz * sin(2.0 * PI * audioHz * n / sampleRate.toDouble())
            fmPhase += 2.0 * PI * instFreq / sampleRate.toDouble()
            fullIq[n * 2] = (127.5 + 70.0 * cos(fmPhase)).toInt().coerceIn(0, 255).toByte()
            fullIq[n * 2 + 1] = (127.5 + 70.0 * sin(fmPhase)).toInt().coerceIn(0, 255).toByte()
        }

        val demod = AudioDemodulator(48_000).apply {
            mode = DemodMode.WFM
            volume = 0.8f
        }

        val chunkBuf = ByteArray(chunkBytes)
        val pcmChunkOut = ShortArray(512)
        val allPcm = mutableListOf<Short>()

        for (c in 0 until chunkCount) {
            System.arraycopy(fullIq, c * chunkBytes, chunkBuf, 0, chunkBytes)
            val count = demod.demodulateToPcm(
                iqBytes = chunkBuf,
                iqByteCount = chunkBytes,
                sampleRateHz = sampleRate,
                targetOffsetHz = carrierOffsetHz.toFloat(),
                outPcm = pcmChunkOut
            )
            for (k in 0 until count) {
                allPcm.add(pcmChunkOut[k])
            }
        }

        // Exact sample preservation: 32,768 I/Q pairs / 50 = 655 PCM samples (0 boundary drops)
        assertEquals(totalPairs / 50, allPcm.size)

        // Check continuity across chunk boundaries after initial DC/de-emphasis settling
        var maxBoundaryJump = 0
        val boundaryIndices = listOf(163, 327, 491)
        for (idx in boundaryIndices) {
            val jump = abs(allPcm[idx].toInt() - allPcm[idx - 1].toInt())
            if (jump > maxBoundaryJump) maxBoundaryJump = jump
        }
        assertTrue("Expected smooth transition across chunk boundaries, got jump=$maxBoundaryJump", maxBoundaryJump < 4000)

        // Verify audible demodulated 800 Hz tone amplitude
        val peakAmp = allPcm.drop(80).maxOf { abs(it.toInt()) }
        assertTrue("Expected strong WFM demodulated audio > 2500, got $peakAmp", peakAmp > 2500)
    }

    @Test
    fun frequencyStepPresets_matchExpectedKhzAndMhzIncrements() {
        assertEquals(10_000L, FrequencyStep.STEP_10_KHZ.stepHz)
        assertEquals(100_000L, FrequencyStep.STEP_100_KHZ.stepHz)
        assertEquals(1_000_000L, FrequencyStep.STEP_1_MHZ.stepHz)
    }

    @Test
    fun modulationClassifier_identifiesNoisyOffAirWfmBroadcastWithDcBias() {
        val sampleRate = 2_400_000
        val samplePairs = 16_384
        val iqBytes = ByteArray(samplePairs * 2)
        var fmPhase = 0.0
        val deviationHz = 75_000.0
        val audioHz = 1_500.0
        var lfsr = 0xBEEF

        for (n in 0 until samplePairs) {
            lfsr = (lfsr ushr 1) xor (-(lfsr and 1) and 0xB400)
            val noiseI = ((lfsr and 0x0F) - 7.5) * 1.4
            lfsr = (lfsr ushr 1) xor (-(lfsr and 1) and 0xB400)
            val noiseQ = ((lfsr and 0x0F) - 7.5) * 1.4
            val instFreq = deviationHz * sin(2.0 * PI * audioHz * n / sampleRate.toDouble())
            fmPhase += 2.0 * PI * instFreq / sampleRate.toDouble()
            // Include realistic RTL2832U amplitude + DC offset + noise floor
            val i = (129.0 + 38.0 * cos(fmPhase) + noiseI).toInt().coerceIn(0, 255)
            val q = (126.0 + 38.0 * sin(fmPhase) + noiseQ).toInt().coerceIn(0, 255)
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
            psdSpanStartHz = 101_000_000L - 1_200_000L,
            psdSpanEndHz = 101_000_000L + 1_200_000L,
            cursorFreqHz = 101_000_000L,
            adcClipped = fft.lastFrameClipped
        )

        assertEquals(ModulationType.WFM_BROADCAST, metrics.modulation)
        assertTrue("Expected realistic WFM OBW <= 300 kHz, got ${metrics.obwHz}", metrics.obwHz in 85_000.0..300_000.0)
        assertTrue("Expected continuous duty >= 80%, got ${metrics.dutyCyclePct}", metrics.dutyCyclePct >= 80f)
    }

    @Test
    fun modulationClassifier_identifiesNfmVoiceAcross430To476WideSweepAnd142To148() {
        val sampleRate = 2_400_000
        val samplePairs = 16_384
        val iqBytes = ByteArray(samplePairs * 2)
        var fmPhase = 0.0
        val deviationHz = 3_500.0
        val audioHz = 1_100.0
        var lfsr = 0xCAFE

        for (n in 0 until samplePairs) {
            lfsr = (lfsr ushr 1) xor (-(lfsr and 1) and 0xB400)
            val noiseI = ((lfsr and 0x07) - 3.5) * 1.4
            lfsr = (lfsr ushr 1) xor (-(lfsr and 1) and 0xB400)
            val noiseQ = ((lfsr and 0x07) - 3.5) * 1.4
            val instFreq = deviationHz * sin(2.0 * PI * audioHz * n / sampleRate.toDouble())
            fmPhase += 2.0 * PI * instFreq / sampleRate.toDouble()
            val i = (128.0 + 48.0 * cos(fmPhase) + noiseI).toInt().coerceIn(0, 255)
            val q = (128.0 + 48.0 * sin(fmPhase) + noiseQ).toInt().coerceIn(0, 255)
            iqBytes[n * 2] = i.toByte()
            iqBytes[n * 2 + 1] = q.toByte()
        }

        // Simulate 512-bin coarse panorama across 430-476 MHz (90 kHz/bin)
        val coarsePanorama = FloatArray(512) { -96f }
        val peakBin = (((446_000_000.0 - 430_000_000.0) / 46_000_000.0) * 511.0).toInt()
        coarsePanorama[peakBin] = -28f

        val classifier = ModulationClassifier()
        val metrics = classifier.analyze(
            iqBytes = iqBytes,
            iqByteCount = iqBytes.size,
            sampleRateHz = sampleRate,
            targetOffsetHz = 0f,
            psdDbFs = coarsePanorama,
            psdSpanStartHz = 430_000_000L,
            psdSpanEndHz = 476_000_000L,
            cursorFreqHz = 446_000_000L,
            adcClipped = false
        )

        assertEquals(ModulationType.NFM_VOICE, metrics.modulation)
        assertTrue("Expected narrowband OBW < 35 kHz even during 46 MHz sweep, got ${metrics.obwHz}", metrics.obwHz < 35_000.0)
    }

    @Test
    fun modulationClassifier_identifiesAirbandAmCarrierWithNoise() {
        val sampleRate = 2_400_000
        val samplePairs = 16_384
        val iqBytes = ByteArray(samplePairs * 2)
        val audioHz = 950.0
        val modIndex = 0.50
        var lfsr = 0x5150

        for (n in 0 until samplePairs) {
            lfsr = (lfsr ushr 1) xor (-(lfsr and 1) and 0xB400)
            val noiseI = ((lfsr and 0x07) - 3.5) * 1.1
            lfsr = (lfsr ushr 1) xor (-(lfsr and 1) and 0xB400)
            val noiseQ = ((lfsr and 0x07) - 3.5) * 1.1
            val env = 42.0 * (1.0 + modIndex * sin(2.0 * PI * audioHz * n / sampleRate.toDouble()))
            val phase = 2.0 * PI * 2_500.0 * n / sampleRate.toDouble()
            val i = (128.0 + env * cos(phase) + noiseI).toInt().coerceIn(0, 255)
            val q = (128.0 + env * sin(phase) + noiseQ).toInt().coerceIn(0, 255)
            iqBytes[n * 2] = i.toByte()
            iqBytes[n * 2 + 1] = q.toByte()
        }

        val fft = FftProcessor(2048)
        val psd = FloatArray(2048)
        fft.processAveragedFrame(iqBytes, iqBytes.size, psd)

        val classifier = ModulationClassifier()
        val metricsLock = classifier.analyze(
            iqBytes = iqBytes,
            iqByteCount = iqBytes.size,
            sampleRateHz = sampleRate,
            targetOffsetHz = 0f,
            psdDbFs = psd,
            psdSpanStartHz = 127_850_000L - 1_200_000L,
            psdSpanEndHz = 127_850_000L + 1_200_000L,
            cursorFreqHz = 127_850_000L,
            adcClipped = fft.lastFrameClipped
        )
        assertEquals(ModulationType.AM, metricsLock.modulation)

        // Also verify during wide 118-137 MHz Airband SWEEP panorama
        val airPanorama = FloatArray(512) { -96f }
        val airPeakBin = (((127_850_000.0 - 118_000_000.0) / 19_000_000.0) * 511.0).toInt()
        airPanorama[airPeakBin] = -30f
        val metricsSweep = classifier.analyze(
            iqBytes = iqBytes,
            iqByteCount = iqBytes.size,
            sampleRateHz = sampleRate,
            targetOffsetHz = 0f,
            psdDbFs = airPanorama,
            psdSpanStartHz = 118_000_000L,
            psdSpanEndHz = 137_000_000L,
            cursorFreqHz = 127_850_000L,
            adcClipped = false
        )
        assertEquals(ModulationType.AM, metricsSweep.modulation)
    }

    @Test
    fun audioDemodulator_producesClearAudioForNfmNarrowbandVhfUhfVoice() {
        val sampleRate = 2_400_000
        val totalPairs = 32_768
        val iqBytes = ByteArray(totalPairs * 2)
        var fmPhase = 0.0
        val deviationHz = 3_500.0
        val audioHz = 1_000.0

        for (n in 0 until totalPairs) {
            val instFreq = deviationHz * sin(2.0 * PI * audioHz * n / sampleRate.toDouble())
            fmPhase += 2.0 * PI * instFreq / sampleRate.toDouble()
            iqBytes[n * 2] = (127.5 + 65.0 * cos(fmPhase)).toInt().coerceIn(0, 255).toByte()
            iqBytes[n * 2 + 1] = (127.5 + 65.0 * sin(fmPhase)).toInt().coerceIn(0, 255).toByte()
        }

        val demod = AudioDemodulator(48_000).apply {
            mode = DemodMode.NFM
            volume = 0.8f
        }
        val outPcm = ShortArray(totalPairs / 50 + 16)
        val count = demod.demodulateToPcm(
            iqBytes = iqBytes,
            iqByteCount = iqBytes.size,
            sampleRateHz = sampleRate,
            targetOffsetHz = 0f,
            outPcm = outPcm
        )

        assertEquals(totalPairs / 50, count)
        val peakAmp = (80 until count).maxOf { abs(outPcm[it].toInt()) }
        assertTrue("Expected audible NFM output > 2200, got $peakAmp", peakAmp > 2200)
    }

    @Test
    fun bandPresets_includeAllRequestedVhfUhfFmHfBandsWithoutLockingToFmOnly() {
        val vhf2m = com.example.sdr.model.BandPreset.VHF_2M
        val uhf70 = com.example.sdr.model.BandPreset.UHF_70CM
        val fm = com.example.sdr.model.BandPreset.FM_BROADCAST
        assertEquals(142_000_000L, vhf2m.startHz)
        assertEquals(148_000_000L, vhf2m.endHz)
        assertEquals(430_000_000L, uhf70.startHz)
        assertEquals(476_000_000L, uhf70.endHz)
        assertEquals(88_000_000L, fm.startHz)
        assertEquals(108_000_000L, fm.endHz)
        assertEquals(8, com.example.sdr.model.BandPreset.entries.size)
    }
}
