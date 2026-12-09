package com.example.sdr.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin

/**
 * Zero-allocation 2048-point Radix-2 Cooley-Tukey FFT processor with 4-term Blackman-Harris
 * windowing, DC offset removal, DC-spike interpolation, and FFT-shift to centered dBFS bins.
 */
class FftProcessor(val fftSize: Int = DEFAULT_FFT_SIZE) {

    companion object {
        const val DEFAULT_FFT_SIZE = 2048
        private const val MIN_DBFS = -120f
        private const val MAX_DBFS = 0f
    }

    init {
        require(fftSize > 0 && (fftSize and (fftSize - 1)) == 0) {
            "fftSize must be a power of 2"
        }
    }

    private val window = FloatArray(fftSize)
    private val bitReversed = IntArray(fftSize)
    private val real = FloatArray(fftSize)
    private val imag = FloatArray(fftSize)
    private val twiddleCos: FloatArray
    private val twiddleSin: FloatArray
    private val windowCoherentGain: Float

    var lastFrameClipped: Boolean = false
        private set

    init {
        // 4-term Blackman-Harris window (-92 dB sidelobes)
        var sumW = 0.0
        val nMinus1 = (fftSize - 1).toDouble()
        for (n in 0 until fftSize) {
            val ratio = 2.0 * PI * n / nMinus1
            val w = 0.35875 -
                0.48829 * cos(ratio) +
                0.14128 * cos(2.0 * ratio) -
                0.01168 * cos(3.0 * ratio)
            window[n] = w.toFloat()
            sumW += w
        }
        windowCoherentGain = (sumW / fftSize).toFloat()

        // Bit-reversal permutation table
        val bits = Integer.numberOfTrailingZeros(fftSize)
        for (i in 0 until fftSize) {
            var rev = 0
            var x = i
            for (b in 0 until bits) {
                rev = (rev shl 1) or (x and 1)
                x = x ushr 1
            }
            bitReversed[i] = rev
        }

        // Precompute twiddle factors for all butterfly stages
        val halfSize = fftSize / 2
        twiddleCos = FloatArray(halfSize)
        twiddleSin = FloatArray(halfSize)
        for (k in 0 until halfSize) {
            val angle = -2.0 * PI * k / fftSize
            twiddleCos[k] = cos(angle).toFloat()
            twiddleSin[k] = sin(angle).toFloat()
        }
    }

    /**
     * Computes centered PSD in dBFS [-120..0] into [outputDbFs] (length == [fftSize]).
     * Zero heap allocations inside this hot path.
     */
    fun processFrame(
        iqBytes: ByteArray,
        byteOffset: Int,
        outputDbFs: FloatArray
    ) {
        val neededBytes = fftSize * 2
        if (byteOffset + neededBytes > iqBytes.size || outputDbFs.size < fftSize) return

        // Pass 1: Compute DC mean and detect 8-bit ADC saturation (0 or 255)
        var sumI = 0f
        var sumQ = 0f
        var clipHits = 0
        var ptr = byteOffset
        for (n in 0 until fftSize) {
            val iRaw = iqBytes[ptr++].toInt() and 0xFF
            val qRaw = iqBytes[ptr++].toInt() and 0xFF
            if (iRaw == 0 || iRaw == 255 || qRaw == 0 || qRaw == 255) {
                clipHits++
            }
            sumI += iRaw
            sumQ += qRaw
        }
        lastFrameClipped = clipHits >= 4
        val meanI = sumI / fftSize
        val meanQ = sumQ / fftSize

        // Pass 2: Normalize [-1, 1], apply Blackman-Harris window, and store in bit-reversed order
        val invScale = 1f / (127.5f * fftSize * windowCoherentGain)
        ptr = byteOffset
        for (n in 0 until fftSize) {
            val iNorm = ((iqBytes[ptr++].toInt() and 0xFF) - meanI)
            val qNorm = ((iqBytes[ptr++].toInt() and 0xFF) - meanQ)
            val w = window[n] * invScale * fftSize
            // Scale by 1 / (127.5 * windowCoherentGain * fftSize)
            val rev = bitReversed[n]
            real[rev] = (iNorm / 127.5f) * window[n]
            imag[rev] = (qNorm / 127.5f) * window[n]
        }

        // Pass 3: In-place Radix-2 Cooley-Tukey butterflies
        var halfLen = 1
        var step = fftSize / 2
        while (halfLen < fftSize) {
            val fullLen = halfLen shl 1
            var i = 0
            while (i < fftSize) {
                var twIdx = 0
                for (j in 0 until halfLen) {
                    val evenIdx = i + j
                    val oddIdx = evenIdx + halfLen
                    val c = twiddleCos[twIdx]
                    val s = twiddleSin[twIdx]
                    val oRe = real[oddIdx]
                    val oIm = imag[oddIdx]
                    val tRe = oRe * c - oIm * s
                    val tIm = oRe * s + oIm * c
                    val eRe = real[evenIdx]
                    val eIm = imag[evenIdx]
                    real[oddIdx] = eRe - tRe
                    imag[oddIdx] = eIm - tIm
                    real[evenIdx] = eRe + tRe
                    imag[evenIdx] = eIm + tIm
                    twIdx += step
                }
                i += fullLen
            }
            halfLen = fullLen
            step = step ushr 1
        }

        // Pass 4: FFT-shift (swap halves) and convert magnitude^2 to dBFS
        val normFactor = 1f / (fftSize * windowCoherentGain)
        val normSq = normFactor * normFactor
        val half = fftSize / 2
        for (k in 0 until fftSize) {
            val shiftedIdx = (k + half) and (fftSize - 1)
            val re = real[shiftedIdx]
            val im = imag[shiftedIdx]
            val power = (re * re + im * im) * normSq + 1e-12f
            val db = 10f * log10(power)
            outputDbFs[k] = db.coerceIn(MIN_DBFS, MAX_DBFS)
        }

        // Pass 5: Interpolate center DC bin (half) from neighbors to eliminate LO leakage spike
        outputDbFs[half] = 0.5f * (outputDbFs[half - 1] + outputDbFs[half + 1])
    }
}
