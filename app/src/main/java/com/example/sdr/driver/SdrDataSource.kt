package com.example.sdr.driver

/**
 * Unified acquisition interface for physical RTL-SDR USB hardware and the physics-based
 * baseband I/Q stream engine. All consumers receive raw interleaved uint8 (I0, Q0, I1, Q1, ...)
 * samples centered at 127.5.
 */
interface SdrDataSource {
    val isHardwareConnected: Boolean
    val hardwareTag: String

    fun open(): Boolean
    fun close()

    fun setCenterFrequencyHz(freqHz: Long)
    fun setSampleRateHz(rateHz: Int)
    fun setGainDb(gainDb: Float)
    fun setDirectSampling(enabled: Boolean)

    /**
     * Fills [buffer] with up to [buffer.size] interleaved uint8 I/Q bytes.
     * Returns the number of bytes written (always even), or <= 0 on error/EOF.
     */
    fun readIqSamples(buffer: ByteArray): Int
}
