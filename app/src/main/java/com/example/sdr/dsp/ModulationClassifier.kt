package com.example.sdr.dsp

import com.example.sdr.model.ModulationType
import com.example.sdr.model.SignalMetrics
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deterministic + statistical Automatic Modulation Classifier (AMC) and RF parameter extractor.
 * Computes 99% OBW, SNR, PAPR, Duty Cycle, Burst Duration, Symbol Rate estimate, and modulation
 * classification directly from live uint8 I/Q frames + centered FFT PSD bins.
 */
class ModulationClassifier(
    private val maxChannelSamples: Int = 24_000
) {
    private val chanI = FloatArray(maxChannelSamples)
    private val chanQ = FloatArray(maxChannelSamples)
    private val envelope = FloatArray(maxChannelSamples)
    private val instFreq = FloatArray(maxChannelSamples)
    private val sortedPsd = FloatArray(2048)

    /**
     * Mixes the raw uint8 I/Q stream to baseband around [targetOffsetHz], decimates 10x
     * (2.4 MSPS -> 240 kSPS), and computes authentic time-domain & spectral signal metrics.
     */
    fun analyze(
        iqBytes: ByteArray,
        iqByteCount: Int,
        sampleRateHz: Int,
        targetOffsetHz: Float,
        psdDbFs: FloatArray,
        psdSpanStartHz: Long,
        psdSpanEndHz: Long,
        cursorFreqHz: Long,
        adcClipped: Boolean
    ): SignalMetrics {
        val psdLen = psdDbFs.size
        if (psdLen < 16 || iqByteCount < 64) {
            return SignalMetrics(peakFreqHz = cursorFreqHz, adcClipping = adcClipped)
        }

        // 1. Robust noise floor estimation from 30th percentile of PSD
        val copyLen = psdLen.coerceAtMost(sortedPsd.size)
        System.arraycopy(psdDbFs, 0, sortedPsd, 0, copyLen)
        sortedPsd.sort(0, copyLen)
        val noiseFloorDb = sortedPsd[(copyLen * 0.30f).toInt().coerceIn(0, copyLen - 1)]

        // 2. Locate peak bin in +/- 300 kHz search window around cursor on panorama PSD
        val spanHz = (psdSpanEndHz - psdSpanStartHz).coerceAtLeast(1L).toDouble()
        val cursorNorm = ((cursorFreqHz - psdSpanStartHz).toDouble() / spanHz).coerceIn(0.0, 1.0)
        val cursorBin = (cursorNorm * (psdLen - 1)).roundToInt().coerceIn(0, psdLen - 1)
        val binHz = spanHz / psdLen
        val searchRadiusBins = ((250_000.0 / binHz).roundToInt()).coerceIn(3, psdLen / 16)
        val lowBin = (cursorBin - searchRadiusBins).coerceAtLeast(0)
        val highBin = (cursorBin + searchRadiusBins).coerceAtMost(psdLen - 1)

        var peakBin = cursorBin
        var peakDb = -120f
        for (b in lowBin..highBin) {
            if (psdDbFs[b] > peakDb) {
                peakDb = psdDbFs[b]
                peakBin = b
            }
        }
        val peakFreqHz = (psdSpanStartHz + (peakBin.toDouble() / (psdLen - 1)) * spanHz).toLong()
        val snrDb = (peakDb - noiseFloorDb).coerceAtLeast(0f)

        // 3. Compute 99% Occupied Bandwidth (OBW) around peakBin above noise floor + 4 dB
        val noiseLin = 10.0.pow(noiseFloorDb / 10.0)
        val obwRadius = (searchRadiusBins * 2).coerceAtMost(psdLen / 8)
        val obwLow = (peakBin - obwRadius).coerceAtLeast(0)
        val obwHigh = (peakBin + obwRadius).coerceAtMost(psdLen - 1)
        var totalExcessPower = 0.0
        for (b in obwLow..obwHigh) {
            val pLin = 10.0.pow(psdDbFs[b] / 10.0)
            val excess = (pLin - noiseLin * 2.0).coerceAtLeast(0.0)
            totalExcessPower += excess
        }

        var obwHz = 0.0
        if (totalExcessPower > 0.0 && snrDb >= 4.0f) {
            var accPower = 0.0
            var leftEdge = peakBin
            var rightEdge = peakBin
            val targetEnergy = totalExcessPower * 0.99
            accPower += (10.0.pow(psdDbFs[peakBin] / 10.0) - noiseLin * 2.0).coerceAtLeast(0.0)
            while (accPower < targetEnergy && (leftEdge > obwLow || rightEdge < obwHigh)) {
                val pLeft = if (leftEdge > obwLow) {
                    (10.0.pow(psdDbFs[leftEdge - 1] / 10.0) - noiseLin * 2.0).coerceAtLeast(0.0)
                } else 0.0
                val pRight = if (rightEdge < obwHigh) {
                    (10.0.pow(psdDbFs[rightEdge + 1] / 10.0) - noiseLin * 2.0).coerceAtLeast(0.0)
                } else 0.0
                if (pLeft >= pRight && leftEdge > obwLow) {
                    leftEdge--
                    accPower += pLeft
                } else if (rightEdge < obwHigh) {
                    rightEdge++
                    accPower += pRight
                } else {
                    break
                }
            }
            obwHz = ((rightEdge - leftEdge + 1) * binHz).coerceAtLeast(binHz)
        }

        // 4. Mix and decimate 10x around targetOffsetHz -> ~240 kSPS complex channel
        val decimation = 10
        val totalIqPairs = iqByteCount / 2
        val outCount = (totalIqPairs / decimation).coerceAtMost(maxChannelSamples)
        if (outCount < 32) {
            return SignalMetrics(
                obwHz = obwHz,
                snrDb = snrDb,
                peakDbFs = peakDb,
                peakFreqHz = peakFreqHz,
                noiseFloorDbFs = noiseFloorDb,
                adcClipping = adcClipped
            )
        }

        val omegaStep = -2.0 * PI * targetOffsetHz / sampleRateHz.toDouble()
        var phase = 0.0
        var idx = 0
        for (m in 0 until outCount) {
            var sumI = 0f
            var sumQ = 0f
            for (d in 0 until decimation) {
                val rawI = ((iqBytes[idx++].toInt() and 0xFF) - 127.5f) / 127.5f
                val rawQ = ((iqBytes[idx++].toInt() and 0xFF) - 127.5f) / 127.5f
                val c = cos(phase).toFloat()
                val s = sin(phase).toFloat()
                sumI += rawI * c - rawQ * s
                sumQ += rawI * s + rawQ * c
                phase += omegaStep
            }
            if (phase > PI || phase < -PI) {
                phase %= (2.0 * PI)
            }
            val iVal = sumI / decimation
            val qVal = sumQ / decimation
            chanI[m] = iVal
            chanQ[m] = qVal
            envelope[m] = sqrt(iVal * iVal + qVal * qVal)
        }

        // 5. Time-domain envelope stats: PAPR, Duty Cycle, Kurtosis, Burst Duration, Symbol Rate
        var sumP = 0.0
        var maxP = 1e-12
        var maxEnv = 0f
        var sumEnv = 0.0
        for (m in 0 until outCount) {
            val e = envelope[m]
            val p = (e * e).toDouble()
            sumP += p
            if (p > maxP) maxP = p
            if (e > maxEnv) maxEnv = e
            sumEnv += e
        }
        val meanP = (sumP / outCount).coerceAtLeast(1e-12)
        val meanEnv = (sumEnv / outCount).toFloat()
        val paprDb = (10.0 * log10(maxP / meanP)).toFloat().coerceIn(0f, 30f)

        // Adaptive burst threshold between noise floor envelope and peak envelope
        val activeThreshold = (maxEnv * 0.28f).coerceAtLeast(meanEnv * 0.65f)
        var activeSamples = 0
        var currentBurstLen = 0
        var maxBurstLen = 0
        var transitions = 0
        var prevActive = false

        var sumActiveEnv = 0.0
        var sumActiveEnvSq = 0.0
        var freqSamples = 0
        var sumInstFreq = 0.0
        var sumInstFreqSq = 0.0

        val chanSampleRateHz = sampleRateHz / decimation.toFloat()

        for (m in 0 until outCount) {
            val e = envelope[m]
            val isActive = e >= activeThreshold
            if (isActive != prevActive) {
                transitions++
                prevActive = isActive
            }
            if (isActive) {
                activeSamples++
                currentBurstLen++
                if (currentBurstLen > maxBurstLen) maxBurstLen = currentBurstLen
                sumActiveEnv += e
                sumActiveEnvSq += e * e

                if (m > 0 && envelope[m - 1] >= activeThreshold) {
                    val i0 = chanI[m - 1]
                    val q0 = chanQ[m - 1]
                    val i1 = chanI[m]
                    val q1 = chanQ[m]
                    val cross = i1 * q0 - q1 * i0
                    val dot = i1 * i0 + q1 * q0
                    val dPhase = atan2(cross, dot)
                    val hz = (dPhase / (2.0 * PI)) * chanSampleRateHz
                    instFreq[freqSamples++] = hz.toFloat()
                    sumInstFreq += hz
                    sumInstFreqSq += hz * hz
                }
            } else {
                currentBurstLen = 0
            }
        }

        val dutyCyclePct = ((activeSamples.toFloat() / outCount) * 100f).coerceIn(0f, 100f)
        val burstDurationMs = (maxBurstLen / chanSampleRateHz) * 1000f

        val activeMeanEnv = if (activeSamples > 0) sumActiveEnv / activeSamples else 0.0
        val activeEnvVar = if (activeSamples > 1) {
            ((sumActiveEnvSq / activeSamples) - activeMeanEnv * activeMeanEnv).coerceAtLeast(0.0)
        } else 0.0
        val activeEnvCv = if (activeMeanEnv > 1e-6) sqrt(activeEnvVar) / activeMeanEnv else 0.0

        val meanFreq = if (freqSamples > 0) sumInstFreq / freqSamples else 0.0
        val freqStdHz = if (freqSamples > 1) {
            sqrt(((sumInstFreqSq / freqSamples) - meanFreq * meanFreq).coerceAtLeast(0.0))
        } else 0.0

        val windowSec = outCount / chanSampleRateHz
        val estSymbolRateBps = if (transitions >= 4 && windowSec > 0f) {
            ((transitions / 2.0) / windowSec).roundToInt()
        } else 0

        // 6. Deterministic + statistical AMC classification
        val (modulation, confidence) = classifyModulation(
            snrDb = snrDb,
            obwHz = obwHz,
            paprDb = paprDb,
            dutyCyclePct = dutyCyclePct,
            activeEnvCv = activeEnvCv,
            freqStdHz = freqStdHz
        )

        return SignalMetrics(
            obwHz = obwHz,
            snrDb = snrDb,
            paprDb = paprDb,
            dutyCyclePct = dutyCyclePct,
            peakDbFs = peakDb,
            peakFreqHz = peakFreqHz,
            modulation = modulation,
            confidencePct = confidence,
            adcClipping = adcClipped,
            noiseFloorDbFs = noiseFloorDb,
            burstDurationMs = burstDurationMs,
            symbolRateEstBps = estSymbolRateBps
        )
    }

    private fun classifyModulation(
        snrDb: Float,
        obwHz: Double,
        paprDb: Float,
        dutyCyclePct: Float,
        activeEnvCv: Double,
        freqStdHz: Double
    ): Pair<ModulationType, Int> {
        if (snrDb < 6.0f) {
            return ModulationType.NOISE_FLOOR to 92
        }

        // Wideband FM broadcast
        if (obwHz > 85_000.0 && dutyCyclePct > 80f && paprDb < 3.5f) {
            return ModulationType.WFM_BROADCAST to 91
        }

        // Intermittent bursty OOK/ASK (e.g., 433.92 MHz ISM telemetry, ADS-B PPM)
        if (dutyCyclePct < 75f && (activeEnvCv > 0.22 || paprDb >= 3.0f)) {
            val conf = (82 + ((snrDb - 8f) * 0.6f).toInt()).coerceIn(76, 97)
            return ModulationType.OOK_ASK to conf
        }

        // FSK / GFSK: high instantaneous frequency deviation, relatively constant active envelope
        if (freqStdHz > 4_000.0 && activeEnvCv < 0.35 && obwHz in 4_000.0..85_000.0) {
            val conf = if (dutyCyclePct < 80f) 90 else 86
            return ModulationType.FSK_GFSK to conf
        }

        // Narrowband FM voice
        if (obwHz in 3_500.0..30_000.0 && freqStdHz > 1_200.0 && paprDb < 3.0f && dutyCyclePct >= 75f) {
            return ModulationType.NFM_VOICE to 89
        }

        // AM voice/carrier: continuous carrier with envelope modulation
        if (activeEnvCv in 0.10..0.65 && dutyCyclePct >= 75f && freqStdHz < 2_500.0) {
            return ModulationType.AM to 87
        }

        // Narrow CW beacon
        if (obwHz < 4_000.0 && freqStdHz < 900.0) {
            return ModulationType.CW_CARRIER to 90
        }

        return ModulationType.OOK_ASK to 78
    }
}
