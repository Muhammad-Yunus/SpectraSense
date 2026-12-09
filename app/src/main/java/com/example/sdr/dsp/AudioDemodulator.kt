package com.example.sdr.dsp

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import com.example.sdr.model.DemodMode
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Real-time PCM 48 kHz AudioTrack demodulator supporting NFM quadrature discrimination
 * (with de-emphasis) and AM / OOK envelope detection (with DC blocker & AGC).
 */
class AudioDemodulator(
    private val audioSampleRateHz: Int = 48_000
) {
    companion object {
        private const val TAG = "AudioDemodulator"
        private const val INTERMEDIATE_RATE_HZ = 240_000
    }

    private var audioTrack: AudioTrack? = null
    private val pcmBuffer = ShortArray(4096)

    private var chanLpI = 0f
    private var chanLpQ = 0f
    private var prevI = 0f
    private var prevQ = 0f
    private var audioDecimAcc = 0f
    private var audioDecimCount = 0
    private var fmDcAvg = 0f
    private var deEmphState = 0f
    private var dcAvg = 0f
    private var agcPeak = 0.25f
    private var mixPhase = 0.0

    @Volatile
    var volume: Float = 0.65f

    @Volatile
    var mode: DemodMode = DemodMode.OFF

    fun start() {
        if (audioTrack != null) return
        resetFilterStates()
        try {
            val minBuf = AudioTrack.getMinBufferSize(
                audioSampleRateHz,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(8192)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(audioSampleRateHz)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 3)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            track.play()
            audioTrack = track
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack unavailable on this device: ${e.message}")
            audioTrack = null
        }
    }

    fun stop() {
        val track = audioTrack ?: return
        audioTrack = null
        resetFilterStates()
        try {
            track.pause()
            track.flush()
            track.release()
        } catch (_: Exception) {
        }
    }

    private fun resetFilterStates() {
        chanLpI = 0f
        chanLpQ = 0f
        prevI = 0f
        prevQ = 0f
        audioDecimAcc = 0f
        audioDecimCount = 0
        fmDcAvg = 0f
        deEmphState = 0f
        dcAvg = 0f
        agcPeak = 0.25f
        mixPhase = 0.0
    }

    /**
     * Mixes raw uint8 I/Q around [targetOffsetHz], decimates Stage-1 to ~240 kSPS so
     * Wideband FM (+/-75 kHz deviation) and NFM/AM channels remain distortion-free,
     * demodulates, and decimates Stage-2 to 48 kHz PCM audio.
     */
    fun processAndPlay(
        iqBytes: ByteArray,
        iqByteCount: Int,
        sampleRateHz: Int,
        targetOffsetHz: Float
    ) {
        val activeMode = mode
        if (activeMode == DemodMode.OFF || volume <= 0.01f) return
        val track = audioTrack ?: return
        val totalPairs = iqByteCount / 2
        if (totalPairs < 100) return

        val stage1Decim = (sampleRateHz / INTERMEDIATE_RATE_HZ).coerceAtLeast(1)
        val stage2Decim = (INTERMEDIATE_RATE_HZ / audioSampleRateHz).coerceAtLeast(1)
        val stage1Count = totalPairs / stage1Decim
        if (stage1Count <= 0) return

        val omegaStep = -2.0 * PI * targetOffsetHz / sampleRateHz.toDouble()
        var phase = mixPhase
        var ptr = 0
        var pcmCount = 0
        val vol = volume.coerceIn(0f, 1f)

        val lpAlpha = when (activeMode) {
            DemodMode.WFM -> 0.85f   // ~90 kHz channel passband at 240 kSPS
            DemodMode.NFM -> 0.26f   // ~12 kHz channel passband at 240 kSPS
            DemodMode.AM, DemodMode.OOK -> 0.16f // ~6.5 kHz channel passband
            DemodMode.OFF -> 1f
        }

        for (s in 0 until stage1Count) {
            var sumI = 0f
            var sumQ = 0f
            for (d in 0 until stage1Decim) {
                val iRaw = ((iqBytes[ptr++].toInt() and 0xFF) - 127.5f) / 127.5f
                val qRaw = ((iqBytes[ptr++].toInt() and 0xFF) - 127.5f) / 127.5f
                val c = cos(phase).toFloat()
                val sSin = sin(phase).toFloat()
                sumI += iRaw * c - qRaw * sSin
                sumQ += iRaw * sSin + qRaw * c
                phase += omegaStep
            }
            if (phase > PI || phase < -PI) {
                phase %= (2.0 * PI)
            }

            val iMix = sumI / stage1Decim
            val qMix = sumQ / stage1Decim

            chanLpI += lpAlpha * (iMix - chanLpI)
            chanLpQ += lpAlpha * (qMix - chanLpQ)

            val chanSample = when (activeMode) {
                DemodMode.WFM, DemodMode.NFM -> {
                    // Quadrature FM discriminator at 240 kSPS: arg(z[n] * conj(z[n-1]))
                    val cross = chanLpQ * prevI - chanLpI * prevQ
                    val dot = chanLpI * prevI + chanLpQ * prevQ
                    prevI = chanLpI
                    prevQ = chanLpQ
                    val dPhase = atan2(cross, dot) / PI.toFloat()
                    if (activeMode == DemodMode.WFM) dPhase * 1.45f else dPhase * 6.5f
                }

                DemodMode.AM, DemodMode.OOK -> {
                    sqrt(chanLpI * chanLpI + chanLpQ * chanLpQ)
                }

                DemodMode.OFF -> 0f
            }

            audioDecimAcc += chanSample
            audioDecimCount++
            if (audioDecimCount >= stage2Decim) {
                val decimated = audioDecimAcc / stage2Decim
                audioDecimAcc = 0f
                audioDecimCount = 0

                val audioOut = when (activeMode) {
                    DemodMode.WFM, DemodMode.NFM -> {
                        // Remove small carrier frequency offset DC and apply 75us de-emphasis
                        fmDcAvg = fmDcAvg * 0.996f + decimated * 0.004f
                        val ac = decimated - fmDcAvg
                        val deAlpha = if (activeMode == DemodMode.WFM) 0.24f else 0.18f
                        deEmphState += deAlpha * (ac - deEmphState)
                        deEmphState
                    }

                    DemodMode.AM, DemodMode.OOK -> {
                        dcAvg = dcAvg * 0.994f + decimated * 0.006f
                        val ac = decimated - dcAvg
                        val absAc = kotlin.math.abs(ac)
                        agcPeak = if (absAc > agcPeak) absAc else (agcPeak * 0.9993f + 0.0001f)
                        (ac / agcPeak.coerceAtLeast(0.03f)) * 0.65f
                    }

                    DemodMode.OFF -> 0f
                }

                if (pcmCount < pcmBuffer.size) {
                    val scaled = (audioOut * vol).coerceIn(-0.95f, 0.95f)
                    pcmBuffer[pcmCount++] = (scaled * Short.MAX_VALUE).toInt().toShort()
                }
            }
        }
        mixPhase = phase

        if (pcmCount > 0) {
            try {
                track.write(pcmBuffer, 0, pcmCount, AudioTrack.WRITE_NON_BLOCKING)
            } catch (_: Exception) {
            }
        }
    }
}
