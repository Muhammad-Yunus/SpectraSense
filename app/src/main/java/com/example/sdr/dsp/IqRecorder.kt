package com.example.sdr.dsp

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Writes standard raw interleaved uint8 I/Q (.cu8) files to Downloads/SDR_Captures/.
 * Uses MediaStore.Downloads on Android 10+ (zero storage permissions required).
 */
class IqRecorder(private val context: Context) {

    private var outputStream: OutputStream? = null
    private var currentUri: Uri? = null
    private var currentFileName: String? = null
    private var bytesWritten: Long = 0L

    val isRecording: Boolean
        get() = outputStream != null

    data class StartResult(val fileName: String)
    data class StopResult(val fileName: String, val bytesWritten: Long, val locationLabel: String)

    @Synchronized
    fun startRecording(centerFreqHz: Long): Result<StartResult> {
        if (outputStream != null) {
            return Result.failure(IllegalStateException("Recording already active"))
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val mhzTag = String.format(Locale.US, "%.3fMHz", centerFreqHz / 1_000_000.0)
        val fileName = "rtlsdr_${mhzTag}_$stamp.cu8"

        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                    put(
                        MediaStore.Downloads.RELATIVE_PATH,
                        "${Environment.DIRECTORY_DOWNLOADS}/SDR_Captures"
                    )
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("MediaStore rejected capture entry")
                val stream = resolver.openOutputStream(uri)
                    ?: throw IllegalStateException("Failed to open capture stream")
                currentUri = uri
                outputStream = stream
            } else {
                val dir = File(
                    context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS),
                    "SDR_Captures"
                )
                if (!dir.exists()) dir.mkdirs()
                val file = File(dir, fileName)
                outputStream = FileOutputStream(file)
                currentUri = Uri.fromFile(file)
            }
            currentFileName = fileName
            bytesWritten = 0L
            Result.success(StartResult(fileName))
        } catch (e: Exception) {
            outputStream = null
            currentUri = null
            currentFileName = null
            Result.failure(e)
        }
    }

    @Synchronized
    fun writeChunk(iqBytes: ByteArray, length: Int): Long {
        val stream = outputStream ?: return bytesWritten
        if (length <= 0) return bytesWritten
        return try {
            stream.write(iqBytes, 0, length)
            bytesWritten += length
            bytesWritten
        } catch (_: Exception) {
            bytesWritten
        }
    }

    @Synchronized
    fun stopRecording(): StopResult? {
        val stream = outputStream ?: return null
        val fileName = currentFileName ?: "capture.cu8"
        val total = bytesWritten
        val uri = currentUri
        try {
            stream.flush()
            stream.close()
        } catch (_: Exception) {
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && uri != null) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                context.contentResolver.update(uri, values, null, null)
            } catch (_: Exception) {
            }
        }
        outputStream = null
        currentUri = null
        currentFileName = null
        bytesWritten = 0L
        return StopResult(
            fileName = fileName,
            bytesWritten = total,
            locationLabel = "Downloads/SDR_Captures/$fileName"
        )
    }
}
