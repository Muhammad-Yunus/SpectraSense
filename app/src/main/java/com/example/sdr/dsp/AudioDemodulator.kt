package com.example.sdr.dsp

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import android.util.Log
import com.example.sdr.model.DemodMode
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Real-time PCM 48 kHz AudioTrack demodulator supporting sample-exact WFM/NFM quadrature
 * discrimination (with de-emphasis) and AM / OOK envelope detection (with DC blocker & AGC).
 *
 * Uses continuous multi-stage decimation state carryover across arbitrary I/Q packet boundaries
 * and a dedicated audio-priority playback thread with AudioTrack.WRITE_BLOCKING + jitter buffer
 * so FFT/UI bursts never cause clicks, pops, or buffer underruns.
 */
class AudioDemodulator(
    private val audioSampleRateHz: Int = 48_000
) {
    companion object {
        private const val TAG = "AudioDemodulator"
        private const val INTERMEDIATE_RATE_HZ = 240_000
        private const val MAX_QUEUE_CHUNKS = 24
        private const val PREFILL_CHUNKS = 3
    }

    private class IqChunk(
        val bytes: ByteArray,
        val byteCount: Int,
        val sampleRateHz: Int,
        val targetOffsetHz: Float
    )

    private val dspLock = Any()
    private val iqQueue = ArrayBlockingQueue<IqChunk>(MAX_QUEUE_CHUNKS)

    @Volatile
    private var running = false
    private var audioTrack: AudioTrack? = null
    private var workerThread: Thread? = null

    // Continuous Stage-1 & Stage-2 decimation accumulators (never drop boundary samples)
    private var stage1AccumI = 0f
    private var stage1AccumQ = 0f
    private var stage1SampleCount = 0
    private var audioDecimAcc = 0f
    private var audioDecimCount = 0

    // Channel filter, FM discriminator, de-emphasis & AM AGC state
    private var chanLpI = 0f
    private var chanLpQ = 0f
    private var prevI = 0f
    private var prevQ = 0f
    private var fmDcAvg = 0f
    private var deEmphState = 0f
    private var dcAvg = 0f
    private var agcPeak = 0.25f
    private var mixPhase = 0.0
    private var lastDemodMode = DemodMode.OFF
    private var lastSampleRateHz = 0

    @Volatile
    var volume: Float = 0.65f

    @Volatile
    var mode: DemodMode = DemodMode.OFF

    @Synchronized
    fun start() {
        if (running && audioTrack != null) return
        stop()
        synchronized(dspLock) {
            resetFilterStates()
        }
        iqQueue.clear()

        val track = try {
            val minBuf = AudioTrack.getMinBufferSize(
                audioSampleRateHz,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(8192)

            AudioTrack.Builder()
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
                .setBufferSizeInBytes(minBuf * 4)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
                .also { it.play() }
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack unavailable on this device: ${e.message}")
            null
        } ?: return

        audioTrack = track
        running = true
        workerThread = Thread({
            runAudioPlaybackLoop(track)
        }, "SpectraSense-Audio").apply {
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    @Synchronized
    fun stop() {
        running = false
        val track = audioTrack
        audioTrack = null
        iqQueue.clear()

        // Pause/stop AudioTrack first so any WRITE_BLOCKING call unblocks immediately
        if (track != null) {
            try {
                track.pause()
                track.flush()
            } catch (_: Exception) {
            }
        }

        val thread = workerThread
        workerThread = null
        if (thread != null) {
            thread.interrupt()
            try {
                thread.join(300)
            } catch (_: InterruptedException) {
            }
        }

        if (track != null) {
            try {
                track.release()
            } catch (_: Exception) {
            }
        }

        synchronized(dspLock) {
            resetFilterStates()
        }
    }

    private fun runAudioPlaybackLoop(track: AudioTrack) {
        try {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        } catch (_: Throwable) {
        }

        var pcmBuf = ShortArray(4096)
        var prefilled = false
        val prefillStartNs = System.nanoTime()

        while (running) {
            if (!prefilled) {
                if (iqQueue.size < PREFILL_CHUNKS &&
                    (System.nanoTime() - prefillStartNs) < 60_000_000L
                ) {
                    try {
                        Thread.sleep(6)
                    } catch (_: InterruptedException) {
                        if (!running) break
                    }
                    continue
                }
                prefilled = true
            }

            val chunk = try {
                iqQueue.poll(80, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                null
            } ?: continue

            if (!running) break
            if (mode == DemodMode.OFF || volume <= 0.01f) continue

            val neededSamples = (chunk.byteCount / 2 / 40) + 32
            if (pcmBuf.size < neededSamples) {
                pcmBuf = ShortArray(neededSamples)
            }

            val pcmCount = synchronized(dspLock) {
                demodulateToPcm(
                    iqBytes = chunk.bytes,
                    iqByteCount = chunk.byteCount,
                    sampleRateHz = chunk.sampleRateHz,
                    targetOffsetHz = chunk.targetOffsetHz,
                    outPcm = pcmBuf
                )
            }

            if (pcmCount > 0 && running) {
                var offset = 0
                while (offset < pcmCount && running) {
                    val written = try {
                        track.write(
                            pcmBuf,
                            offset,
                            pcmCount - offset,
                            AudioTrack.WRITE_BLOCKING
                        )
                    } catch (_: Exception) {
                        -1
                    }
                    if (written <= 0) break
                    offset += written
                }
            }
        }
    }

    private fun resetFilterStates() {
        stage1AccumI = 0f
        stage1AccumQ = 0f
        stage1SampleCount = 0
        audioDecimAcc = 0f
        audioDecimCount = 0
        chanLpI = 0f
        chanLpQ = 0f
        prevI = 0f
        prevQ = 0f
        fmDcAvg = 0f
        deEmphState = 0f
        dcAvg = 0f
        agcPeak = 0.25f
        mixPhase = 0.0
        lastDemodMode = DemodMode.OFF
        lastSampleRateHz = 0
    }

    /**
     * Enqueues raw uint8 I/Q bytes without blocking the USB bulk reader thread.
     * Drops only the oldest queued packet if the consumer lags beyond ~300 ms.
     */
    fun enqueueIq(
        iqBytes: ByteArray,
        iqByteCount: Int,
        sampleRateHz: Int,
        targetOffsetHz: Float
    ) {
        if (!running || mode == DemodMode.OFF || volume <= 0.01f) return
        if (iqByteCount < 2 || iqByteCount > iqBytes.size) return

        val copy = ByteArray(iqByteCount)
        System.arraycopy(iqBytes, 0, copy, 0, iqByteCount)
        val packet = IqChunk(copy, iqByteCount, sampleRateHz, targetOffsetHz)

        if (!iqQueue.offer(packet)) {
            iqQueue.poll()
            iqQueue.offer(packet)
        }
    }

    /**
     * Convenience wrapper that enqueues I/Q samples into the buffered playback pipeline.
     */
    fun processAndPlay(
        iqBytes: ByteArray,
        iqByteCount: Int,
        sampleRateHz: Int,
        targetOffsetHz: Float
    ) {
        enqueueIq(iqBytes, iqByteCount, sampleRateHz, targetOffsetHz)
    }

    /**
     * Pure sample-exact demodulation from raw uint8 I/Q into 16-bit mono PCM samples at
     * [audioSampleRateHz]. Carries over all Stage-1 and Stage-2 decimation accumulators and
     * NCO phase across calls so arbitrary USB packet lengths never introduce boundary clicks.
     */
    fun demodulateToPcm(
        iqBytes: ByteArray,
        iqByteCount: Int,
        sampleRateHz: Int,
        targetOffsetHz: Float,
        outPcm: ShortArray
    ): Int {
        val activeMode = mode
        if (activeMode == DemodMode.OFF || volume <= 0.01f) return 0
        val totalPairs = (iqByteCount.coerceAtMost(iqBytes.size)) / 2
        if (totalPairs <= 0 || sampleRateHz <= 0) return 0

        if (activeMode != lastDemodMode || sampleRateHz != lastSampleRateHz) {
            stage1AccumI = 0f
            stage1AccumQ = 0f
            stage1SampleCount = 0
            audioDecimAcc = 0f
            audioDecimCount = 0
            chanLpI = 0f
            chanLpQ = 0f
            prevI = 0f
            prevQ = 0f
            lastDemodMode = activeMode
            lastSampleRateHz = sampleRateHz
        }

        val stage1Decim = (sampleRateHz / INTERMEDIATE_RATE_HZ).coerceAtLeast(1)
        val stage2Decim = (INTERMEDIATE_RATE_HZ / audioSampleRateHz).coerceAtLeast(1)
        val vol = volume.coerceIn(0f, 1f)

        val lpAlpha = when (activeMode) {
            DemodMode.WFM -> 0.94f             // ~107 kHz passband at 240 kSPS for +/-75 kHz FM
            DemodMode.NFM -> 0.26f             // ~12 kHz channel passband
            DemodMode.AM, DemodMode.OOK -> 0.16f // ~6.5 kHz channel passband
            DemodMode.OFF -> 1f
        }

        val shiftZero = abs(targetOffsetHz) < 1f
        val omegaStep = if (shiftZero) 0.0 else (-2.0 * PI * targetOffsetHz / sampleRateHz.toDouble())
        val cosStep = if (shiftZero) 1.0 else cos(omegaStep)
        val sinStep = if (shiftZero) 0.0 else sin(omegaStep)
        var oscRe = if (shiftZero) 1.0 else cos(mixPhase)
        var oscIm = if (shiftZero) 0.0 else sin(mixPhase)

        var ptr = 0
        var pcmCount = 0

        for (n in 0 until totalPairs) {
            val iRaw = ((iqBytes[ptr++].toInt() and 0xFF) - 127.5f) / 127.5f
            val qRaw = ((iqBytes[ptr++].toInt() and 0xFF) - 127.5f) / 127.5f

            val iRot: Float
            val qRot: Float
            if (shiftZero) {
                iRot = iRaw
                qRot = qRaw
            } else {
                iRot = (iRaw * oscRe - qRaw * oscIm).toFloat()
                qRot = (iRaw * oscIm + qRaw * oscRe).toFloat()
                val nextRe = oscRe * cosStep - oscIm * sinStep
                val nextIm = oscRe * sinStep + oscIm * cosStep
                oscRe = nextRe
                oscIm = nextIm
                if ((n and 63) == 63) {
                    val mag = sqrt(oscRe * oscRe + oscIm * oscIm)
                    if (mag > 1e-9) {
                        oscRe /= mag
                        oscIm /= mag
                    }
                }
            }

            stage1AccumI += iRot
            stage1AccumQ += qRot
            stage1SampleCount++

            if (stage1SampleCount >= stage1Decim) {
                val iMix = stage1AccumI / stage1SampleCount
                val qMix = stage1AccumQ / stage1SampleCount
                stage1AccumI = 0f
                stage1AccumQ = 0f
                stage1SampleCount = 0

                chanLpI += lpAlpha * (iMix - chanLpI)
                chanLpQ += lpAlpha * (qMix - chanLpQ)

                val chanSample = when (activeMode) {
                    DemodMode.WFM, DemodMode.NFM -> {
                        val cross = chanLpQ * prevI - chanLpI * prevQ
                        val dot = chanLpI * prevI + chanLpQ * prevQ
                        prevI = chanLpI
                        prevQ = chanLpQ
                        val dPhase = if (dot == 0f && cross == 0f) {
                            0f
                        } else {
                            atan2(cross, dot) / PI.toFloat()
                        }
                        if (activeMode == DemodMode.WFM) dPhase * 1.40f else dPhase * 9.0f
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
                            fmDcAvg = fmDcAvg * 0.997f + decimated * 0.003f
                            val ac = decimated - fmDcAvg
                            val deAlpha = if (activeMode == DemodMode.WFM) 0.22f else 0.18f
                            deEmphState += deAlpha * (ac - deEmphState)
                            // Gentle soft-knee compression prevents harsh clipping on loud FM peaks
                            deEmphState / (1f + 0.25f * abs(deEmphState))
                        }

                        DemodMode.AM, DemodMode.OOK -> {
                            dcAvg = dcAvg * 0.994f + decimated * 0.006f
                            val ac = decimated - dcAvg
                            val absAc = abs(ac)
                            agcPeak = if (absAc > agcPeak) absAc else (agcPeak * 0.9993f + 0.0001f)
                            (ac / agcPeak.coerceAtLeast(0.03f)) * 0.65f
                        }

                        DemodMode.OFF -> 0f
                    }

                    if (pcmCount < outPcm.size) {
                        val scaled = (audioOut * vol).coerceIn(-0.96f, 0.96f)
                        outPcm[pcmCount++] = (scaled * Short.MAX_VALUE).toInt().toShort()
                    }
                }
            }
        }

        mixPhase = if (shiftZero) 0.0 else atan2(oscIm, oscRe)
        return pcmCount
    }
}
