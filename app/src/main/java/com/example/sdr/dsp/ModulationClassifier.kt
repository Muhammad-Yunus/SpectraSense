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
 * Computes Occupied Bandwidth (OBW), SNR, robust PAPR, Duty Cycle, Burst Duration,
 * Symbol Rate estimate, and modulation classification directly from live uint8 I/Q frames
 * and centered FFT PSD bins.
 */
class ModulationClassifier(
    private val maxChannelSamples: Int = 24_000
) {
    companion object {
        private const val BB_FFT_SIZE = 256
    }

    private val chanI = FloatArray(maxChannelSamples)
    private val chanQ = FloatArray(maxChannelSamples)
    private val envelope = FloatArray(maxChannelSamples)
    private val sortedEnv = FloatArray(maxChannelSamples)
    private val instFreq = FloatArray(maxChannelSamples)
    private val sortedPsd = FloatArray(2048)

    private val bbHann = FloatArray(BB_FFT_SIZE) { n ->
        (0.5 * (1.0 - cos(2.0 * PI * n / (BB_FFT_SIZE - 1)))).toFloat()
    }
    private val bbRe = FloatArray(BB_FFT_SIZE)
    private val bbIm = FloatArray(BB_FFT_SIZE)
    private val bbPower = DoubleArray(BB_FFT_SIZE)
    private val bbSortedPower = DoubleArray(BB_FFT_SIZE)
    private val bbBitRev = IntArray(BB_FFT_SIZE).also { table ->
        val bits = 8
        for (i in 0 until BB_FFT_SIZE) {
            var rev = 0
            var x = i
            for (b in 0 until bits) {
                rev = (rev shl 1) or (x and 1)
                x = x ushr 1
            }
            table[i] = rev
        }
    }
    private val bbCos = FloatArray(BB_FFT_SIZE / 2) { k -> cos(-2.0 * PI * k / BB_FFT_SIZE).toFloat() }
    private val bbSin = FloatArray(BB_FFT_SIZE / 2) { k -> sin(-2.0 * PI * k / BB_FFT_SIZE).toFloat() }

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

        // 2. Locate peak bin in +/- 250 kHz search window around cursor on panorama PSD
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

        // 3. Coarse OBW from panorama PSD (used only as fallback for short frames)
        val noiseLin = 10.0.pow(noiseFloorDb / 10.0)
        val peakLin = 10.0.pow(peakDb / 10.0)
        val obwThreshLin = maxOf(noiseLin * 3.2, peakLin * 0.005)
        val obwRadius = (searchRadiusBins * 2).coerceAtMost(psdLen / 8)
        val obwLow = (peakBin - obwRadius).coerceAtLeast(0)
        val obwHigh = (peakBin + obwRadius).coerceAtMost(psdLen - 1)
        var totalExcessPower = 0.0
        for (b in obwLow..obwHigh) {
            val pLin = 10.0.pow(psdDbFs[b] / 10.0)
            totalExcessPower += (pLin - obwThreshLin).coerceAtLeast(0.0)
        }

        var coarseObwHz = 0.0
        if (totalExcessPower > 0.0 && snrDb >= 4.0f) {
            var accPower = 0.0
            var leftEdge = peakBin
            var rightEdge = peakBin
            val targetEnergy = totalExcessPower * 0.99
            accPower += (10.0.pow(psdDbFs[peakBin] / 10.0) - obwThreshLin).coerceAtLeast(0.0)
            while (accPower < targetEnergy && (leftEdge > obwLow || rightEdge < obwHigh)) {
                val pLeft = if (leftEdge > obwLow) {
                    (10.0.pow(psdDbFs[leftEdge - 1] / 10.0) - obwThreshLin).coerceAtLeast(0.0)
                } else 0.0
                val pRight = if (rightEdge < obwHigh) {
                    (10.0.pow(psdDbFs[rightEdge + 1] / 10.0) - obwThreshLin).coerceAtLeast(0.0)
                } else 0.0
                if (pLeft <= 0.0 && pRight <= 0.0) break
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
            coarseObwHz = ((rightEdge - leftEdge + 1) * binHz).coerceAtLeast(binHz)
        }

        // 4. Mix and decimate 10x around targetOffsetHz -> ~240 kSPS complex channel
        val decimation = 10
        val totalIqPairs = iqByteCount / 2
        val outCount = (totalIqPairs / decimation).coerceAtMost(maxChannelSamples)
        if (outCount < 32) {
            return SignalMetrics(
                obwHz = coarseObwHz,
                snrDb = snrDb,
                peakDbFs = peakDb,
                peakFreqHz = peakFreqHz,
                noiseFloorDbFs = noiseFloorDb,
                adcClipping = adcClipped
            )
        }

        val shiftZero = abs(targetOffsetHz) < 1f
        val omegaStep = if (shiftZero) 0.0 else (-2.0 * PI * targetOffsetHz / sampleRateHz.toDouble())
        val cosStep = if (shiftZero) 1.0 else cos(omegaStep)
        val sinStep = if (shiftZero) 0.0 else sin(omegaStep)
        var oscRe = 1.0
        var oscIm = 0.0

        var idx = 0
        var sumBlockI = 0.0
        var sumBlockQ = 0.0
        for (m in 0 until outCount) {
            var sumI = 0f
            var sumQ = 0f
            for (d in 0 until decimation) {
                val rawI = ((iqBytes[idx++].toInt() and 0xFF) - 127.5f) / 127.5f
                val rawQ = ((iqBytes[idx++].toInt() and 0xFF) - 127.5f) / 127.5f
                if (shiftZero) {
                    sumI += rawI
                    sumQ += rawQ
                } else {
                    sumI += (rawI * oscRe - rawQ * oscIm).toFloat()
                    sumQ += (rawI * oscIm + rawQ * oscRe).toFloat()
                    val nextRe = oscRe * cosStep - oscIm * sinStep
                    val nextIm = oscRe * sinStep + oscIm * cosStep
                    oscRe = nextRe
                    oscIm = nextIm
                    if (((m * decimation + d) and 63) == 63) {
                        val mag = sqrt(oscRe * oscRe + oscIm * oscIm)
                        if (mag > 1e-9) {
                            oscRe /= mag
                            oscIm /= mag
                        }
                    }
                }
            }
            val iVal = sumI / decimation
            val qVal = sumQ / decimation
            chanI[m] = iVal
            chanQ[m] = qVal
            sumBlockI += iVal
            sumBlockQ += qVal
        }

        // Compute span-independent high-res OBW (~937.5 Hz/bin at 240 kSPS) from 256-pt averaged FFT
        val chanSampleRateHz = sampleRateHz / decimation.toFloat()
        val bbObw = estimateBasebandObw(
            outCount = outCount,
            chanSampleRateHz = chanSampleRateHz.toDouble()
        )
        val obwHz = if (bbObw > 0.0) bbObw else coarseObwHz

        // Remove RTL2832U ADC DC offset for wideband FM signals while preserving AM/CW carriers
        val removeDc = obwHz >= 45_000.0
        val dcI = if (removeDc) (sumBlockI / outCount).toFloat() else 0f
        val dcQ = if (removeDc) (sumBlockQ / outCount).toFloat() else 0f

        // Apply an adaptive channel LPF at 240 kSPS when the signal OBW is narrowband (< 45 kHz)
        // so out-of-band wideband noise doesn't inflate PAPR/freqStdHz on 142-148 MHz NFM,
        // 430-476 MHz UHF, Airband AM, or HF signals.
        val useNarrowLpf = obwHz in 1_000.0..45_000.0
        val chanLpAlpha = if (useNarrowLpf) {
            (obwHz / 50_000.0).toFloat().coerceIn(0.30f, 0.72f)
        } else {
            1.0f
        }
        var lpI = 0f
        var lpQ = 0f

        for (m in 0 until outCount) {
            val rawCi = chanI[m] - dcI
            val rawCq = chanQ[m] - dcQ
            if (useNarrowLpf) {
                if (m == 0) {
                    lpI = rawCi
                    lpQ = rawCq
                } else {
                    lpI += chanLpAlpha * (rawCi - lpI)
                    lpQ += chanLpAlpha * (rawCq - lpQ)
                }
                chanI[m] = lpI
                chanQ[m] = lpQ
            } else {
                chanI[m] = rawCi
                chanQ[m] = rawCq
            }
            val env = sqrt(chanI[m] * chanI[m] + chanQ[m] * chanQ[m])
            envelope[m] = env
            sortedEnv[m] = env
        }

        // 5. Outlier-resistant percentile envelope stats: PAPR, extinction ratio, Duty Cycle
        sortedEnv.sort(0, outCount)
        val p10Env = sortedEnv[(outCount * 0.10f).toInt().coerceIn(0, outCount - 1)]
        val p95Env = sortedEnv[(outCount * 0.95f).toInt().coerceIn(0, outCount - 1)]
        val p99Env = sortedEnv[(outCount * 0.99f).toInt().coerceIn(0, outCount - 1)]
        val extinctionRatio = p95Env / p10Env.coerceAtLeast(1e-4f)

        var sumP = 0.0
        for (m in 0 until outCount) {
            val e = envelope[m]
            sumP += (e * e).toDouble()
        }
        val meanP = (sumP / outCount).coerceAtLeast(1e-12)
        val p99Power = (p99Env * p99Env).toDouble().coerceAtLeast(meanP)
        val paprDb = (10.0 * log10(p99Power / meanP)).toFloat().coerceIn(0f, 30f)

        // Threshold based on p95 (immune to single-sample ADC spikes and continuous-FM envelope ripple)
        val activeThreshold = (p95Env * 0.26f).coerceAtLeast(1e-4f)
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
                    val dPhase = if (dot == 0f && cross == 0f) 0.0 else atan2(cross.toDouble(), dot.toDouble())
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
            freqStdHz = freqStdHz,
            extinctionRatio = extinctionRatio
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
        freqStdHz: Double,
        extinctionRatio: Float
    ): Pair<ModulationType, Int> {
        if (snrDb < 6.0f) {
            return ModulationType.NOISE_FLOOR to 92
        }

        // Wideband FM broadcast: wide continuous channel (>= 80 kHz OBW) with high FM deviation
        // and non-keyed carrier continuity (distinguishes broadcast FM from bursty OOK/ASK)
        if (obwHz >= 80_000.0 && dutyCyclePct >= 65f && extinctionRatio < 5.0f &&
            (freqStdHz >= 6_000.0 || paprDb < 5.5f)
        ) {
            val conf = (85 + ((snrDb - 6f) * 0.5f).toInt()).coerceIn(84, 97)
            return ModulationType.WFM_BROADCAST to conf
        }

        // Intermittent bursty OOK/ASK (true ON/OFF keying contrast or high-PAPR pulsed bursts)
        if (dutyCyclePct < 75f && (extinctionRatio >= 2.8f || activeEnvCv > 0.30 || paprDb >= 3.5f)) {
            val conf = (82 + ((snrDb - 8f) * 0.6f).toInt()).coerceIn(76, 97)
            return ModulationType.OOK_ASK to conf
        }

        // FSK / GFSK: high instantaneous frequency deviation, relatively constant active envelope
        if (freqStdHz > 4_500.0 && activeEnvCv < 0.40 && obwHz in 4_000.0..85_000.0) {
            val conf = if (dutyCyclePct < 80f) 90 else 86
            return ModulationType.FSK_GFSK to conf
        }

        // Narrowband FM voice (2m VHF 142-148, Marine VHF, 70cm UHF 430-476, PMR/FRS/LMR)
        if (obwHz in 3_500.0..40_000.0 && freqStdHz >= 900.0 && paprDb < 5.0f && dutyCyclePct >= 65f) {
            val conf = (84 + ((snrDb - 6f) * 0.4f).toInt()).coerceIn(82, 95)
            return ModulationType.NFM_VOICE to conf
        }

        // AM voice/carrier: continuous carrier with envelope modulation (Airband 118-137, HF AM)
        if (activeEnvCv in 0.08..0.68 && dutyCyclePct >= 65f && freqStdHz < 2_500.0) {
            return ModulationType.AM to 87
        }

        // Narrow CW beacon
        if (obwHz < 4_500.0 && freqStdHz < 900.0) {
            return ModulationType.CW_CARRIER to 90
        }

        // Fallback based on bandwidth & frequency variance rather than defaulting blindly to OOK
        return if (obwHz >= 80_000.0 && freqStdHz >= 4_000.0) {
            ModulationType.WFM_BROADCAST to 80
        } else if (freqStdHz > 1_200.0) {
            ModulationType.NFM_VOICE to 78
        } else {
            ModulationType.AM to 74
        }
    }

    /**
     * Computes span-independent 99% Occupied Bandwidth from the 240 kSPS complex baseband stream
     * using averaged Hann-windowed 256-pt FFTs (~937.5 Hz/bin). Prevents coarse panorama bins on
     * wide sweeps (e.g. 430-476 MHz) from inflating narrowband OBW into WFM thresholds.
     */
    private fun estimateBasebandObw(
        outCount: Int,
        chanSampleRateHz: Double
    ): Double {
        val blockCount = (outCount / BB_FFT_SIZE).coerceAtMost(8)
        if (blockCount <= 0) return 0.0

        bbPower.fill(0.0)
        for (blk in 0 until blockCount) {
            val base = blk * BB_FFT_SIZE
            for (i in 0 until BB_FFT_SIZE) {
                val rev = bbBitRev[i]
                val w = bbHann[i]
                bbRe[rev] = chanI[base + i] * w
                bbIm[rev] = chanQ[base + i] * w
            }

            var len = 2
            while (len <= BB_FFT_SIZE) {
                val half = len ushr 1
                val step = BB_FFT_SIZE / len
                var i = 0
                while (i < BB_FFT_SIZE) {
                    var twIdx = 0
                    for (j in 0 until half) {
                        val wr = bbCos[twIdx]
                        val wi = bbSin[twIdx]
                        val o = i + j + half
                        val e = i + j
                        val tr = wr * bbRe[o] - wi * bbIm[o]
                        val ti = wr * bbIm[o] + wi * bbRe[o]
                        bbRe[o] = bbRe[e] - tr
                        bbIm[o] = bbIm[e] - ti
                        bbRe[e] += tr
                        bbIm[e] += ti
                        twIdx += step
                    }
                    i += len
                }
                len = len shl 1
            }

            val halfN = BB_FFT_SIZE / 2
            for (k in 0 until BB_FFT_SIZE) {
                val src = (k + halfN) and (BB_FFT_SIZE - 1)
                val re = bbRe[src].toDouble()
                val im = bbIm[src].toDouble()
                bbPower[k] += (re * re + im * im)
            }
        }

        val invBlocks = 1.0 / blockCount
        var peakBin = BB_FFT_SIZE / 2
        var peakPower = 0.0
        for (k in 0 until BB_FFT_SIZE) {
            val p = bbPower[k] * invBlocks
            bbPower[k] = p
            bbSortedPower[k] = p
            if (p > peakPower) {
                peakPower = p
                peakBin = k
            }
        }

        bbSortedPower.sort()
        val noisePower = bbSortedPower[(BB_FFT_SIZE * 0.25).toInt()].coerceAtLeast(1e-18)
        if (peakPower < noisePower * 2.5) return 0.0

        val thresh = maxOf(noisePower * 3.2, peakPower * 0.005)
        var totalExcess = 0.0
        for (k in 0 until BB_FFT_SIZE) {
            totalExcess += (bbPower[k] - thresh).coerceAtLeast(0.0)
        }
        if (totalExcess <= 0.0) return 0.0

        var acc = (bbPower[peakBin] - thresh).coerceAtLeast(0.0)
        var left = peakBin
        var right = peakBin
        val target = totalExcess * 0.99
        while (acc < target && (left > 0 || right < BB_FFT_SIZE - 1)) {
            val pLeft = if (left > 0) (bbPower[left - 1] - thresh).coerceAtLeast(0.0) else 0.0
            val pRight = if (right < BB_FFT_SIZE - 1) (bbPower[right + 1] - thresh).coerceAtLeast(0.0) else 0.0
            if (pLeft <= 0.0 && pRight <= 0.0) break
            if (pLeft >= pRight && left > 0) {
                left--
                acc += pLeft
            } else if (right < BB_FFT_SIZE - 1) {
                right++
                acc += pRight
            } else {
                break
            }
        }

        val bbBinHz = chanSampleRateHz / BB_FFT_SIZE.toDouble()
        return ((right - left + 1) * bbBinHz).coerceAtLeast(bbBinHz)
    }
}
