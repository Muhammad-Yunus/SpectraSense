package com.example.sdr.dsp

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.roundToInt

/**
 * High-speed ARGB_8888 Bitmap ring-buffered waterfall spectrogram with scientific Viridis/Jet
 * thermal colormap (deep navy noise floor -> royal blue -> electric cyan -> yellow -> crimson).
 */
class WaterfallBuffer(
    val width: Int = 512,
    val height: Int = 180
) {
    val bitmap: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val pixels = IntArray(width * height)
    private val colorLut = IntArray(256)

    init {
        val bg = Color.rgb(19, 18, 20)
        pixels.fill(bg)
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)

        // Precompute 256-entry thermal LUT: warm charcoal floor -> plum/slate -> terracotta -> soft peach -> warm white
        for (i in 0..255) {
            val t = i / 255f
            val r: Int
            val g: Int
            val b: Int
            when {
                t < 0.22f -> {
                    val u = t / 0.22f
                    r = (19 + u * 29).roundToInt()
                    g = (18 + u * 16).roundToInt()
                    b = (20 + u * 36).roundToInt()
                }
                t < 0.48f -> {
                    val u = (t - 0.22f) / 0.26f
                    r = (48 + u * 114).roundToInt()
                    g = (34 + u * 44).roundToInt()
                    b = (56 + u * 28).roundToInt()
                }
                t < 0.74f -> {
                    val u = (t - 0.48f) / 0.26f
                    r = (162 + u * 93).roundToInt()
                    g = (78 + u * 98).roundToInt()
                    b = (84 + u * 40).roundToInt()
                }
                else -> {
                    val u = (t - 0.74f) / 0.26f
                    r = 255
                    g = (176 + u * 64).roundToInt()
                    b = (124 + u * 106).roundToInt()
                }
            }
            colorLut[i] = Color.rgb(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))
        }
    }

    /**
     * Scrolls existing rows down by 1 pixel and writes the resampled PSD line at row 0.
     * Call from a single DSP worker thread or under synchronization.
     */
    @Synchronized
    fun pushRow(psdDbFs: FloatArray, minDb: Float = -118f, maxDb: Float = -20f) {
        if (psdDbFs.isEmpty()) return
        // Shift rows downward by 1 row
        System.arraycopy(pixels, 0, pixels, width, width * (height - 1))

        val spanDb = (maxDb - minDb).coerceAtLeast(1f)
        val srcLen = psdDbFs.size
        for (x in 0 until width) {
            val srcPos = (x.toFloat() / (width - 1)) * (srcLen - 1)
            val idx0 = srcPos.toInt().coerceIn(0, srcLen - 1)
            val idx1 = (idx0 + 1).coerceAtMost(srcLen - 1)
            val frac = srcPos - idx0
            val db = psdDbFs[idx0] * (1f - frac) + psdDbFs[idx1] * frac
            val norm = ((db - minDb) / spanDb).coerceIn(0f, 1f)
            val lutIdx = (norm * 255f).roundToInt().coerceIn(0, 255)
            pixels[x] = colorLut[lutIdx]
        }
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    }

    @Synchronized
    fun clear() {
        pixels.fill(colorLut[0])
        bitmap.setPixels(pixels, 0, width, 0, 0, width, height)
    }

    /**
     * Extracts a cropped ARGB_8888 thumbnail centered horizontally on [cursorNorm]
     * from the most recent spectrogram rows for the RF Copilot telemetry attachment.
     */
    @Synchronized
    fun cropAroundCursor(cursorNorm: Float, cropWidth: Int = 128, cropHeight: Int = 72): Bitmap {
        val cw = cropWidth.coerceAtMost(width)
        val ch = cropHeight.coerceAtMost(height)
        val centerX = (cursorNorm.coerceIn(0f, 1f) * (width - 1)).roundToInt()
        val startX = (centerX - cw / 2).coerceIn(0, width - cw)
        return Bitmap.createBitmap(bitmap, startX, 0, cw, ch)
    }
}
