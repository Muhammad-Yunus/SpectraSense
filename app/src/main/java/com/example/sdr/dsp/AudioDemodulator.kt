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
    }

    private var audioTrack: AudioTrack? = null
    private val pcmBuffer = ShortArray(2048)

    private var prevI = 0f
    private var prevQ = 0f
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
        try {
            val minBuf = AudioTrack.getMinBufferSize(
                audioSampleRateHz,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)

            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(audioSampleRateHz)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(minBuf * 2)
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
        mixPhase = 0.0
        try {
            track.pause()
            track.flush()
            track.release()
        } catch (_: Exception) {
        }
    }

    /**
     * Mixes raw uint8 I/Q around [targetOffsetHz], decimates down to 48 kHz audio PCM,
     * demodulates per [mode], and writes directly to [AudioTrack].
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

        val decimation = (sampleRateHz / audioSampleRateHz).coerceAtLeast(1)
        val outCount = (totalPairs / decimation).coerceAtMost(pcmBuffer.size)
        if (outCount <= 0) return

        val omegaStep = -2.0 * PI * targetOffsetHz / sampleRateHz.toDouble()
        var phase = mixPhase
        var ptr = 0
        val vol = volume.coerceIn(0f, 1f)

        for (n in 0 until outCount) {
            var sumI = 0f
            var sumQ = 0f
            for (d in 0 until decimation) {
                val iRaw = ((iqBytes[ptr++].toInt() and 0xFF) - 127.5f) / 127.5f
                val qRaw = ((iqBytes[ptr++].toInt() and 0xFF) - 127.5f) / 127.5f
                val c = cos(phase).toFloat()
                val s = sin(phase).toFloat()
                sumI += iRaw * c - qRaw * s
                sumQ += iRaw * s + qRaw * c
                phase += omegaStep
            }
            if (phase > PI || phase < -PI) {
                phase %= (2.0 * PI)
            }

            val iVal = sumI / decimation
            val qVal = sumQ / decimation

            val audioSample = when (activeMode) {
                DemodMode.NFM -> {
                    // Quadrature FM discriminator: arg(z[n] * conj(z[n-1]))
                    val cross = iVal * prevQ - qVal * prevI
                    val dot = iVal * prevI + qVal * prevQ
                    prevI = iVal
                    prevQ = qVal
                    val dPhase = atan2(cross, dot) / PI.toFloat()
                    // 1-pole de-emphasis filter
                    deEmphState = deEmphState * 0.82f + dPhase * 0.18f
                    deEmphState * 2.2f
                }

                DemodMode.AM, DemodMode.OOK -> {
                    val mag = sqrt(iVal * iVal + qVal * qVal)
                    dcAvg = dcAvg * 0.992f + mag * 0.008f
                    val ac = mag - dcAvg
                    val absAc = kotlin.math.abs(ac)
                    agcPeak = if (absAc > agcPeak) absAc else (agcPeak * 0.9992f + 0.0001f)
                    (ac / agcPeak.coerceAtLeast(0.04f)) * 0.65f
                }

                DemodMode.OFF -> 0f
            }

            val scaled = (audioSample * vol).coerceIn(-0.95f, 0.95f)
            pcmBuffer[n] = (scaled * Short.MAX_VALUE).toInt().toShort()
        }
        mixPhase = phase

        try {
            track.write(pcmBuffer, 0, outCount, AudioTrack.WRITE_NON_BLOCKING)
        } catch (_: Exception) {
        }
    }
}
