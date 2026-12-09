package com.example.sdr.ai

import android.graphics.Bitmap
import com.example.sdr.model.DemodMode
import com.example.sdr.model.RfTelemetryPayload
import java.util.Locale

sealed interface CopilotAction {
    val label: String

    data class LockAndDemod(
        val freqHz: Long,
        val demodMode: DemodMode,
        override val label: String
    ) : CopilotAction

    data class SetGain(
        val gainDb: Float,
        override val label: String
    ) : CopilotAction

    data class SaveIq(
        override val label: String = "Save IQ"
    ) : CopilotAction
}

data class CopilotStructuredSection(
    val protocol: String,
    val modulation: String,
    val packetTiming: String,
    val symbolRateEstimate: String,
    val signalQuality: String,
    val recommendation: String
)

data class CopilotMessage(
    val id: Long,
    val isUser: Boolean,
    val timestampLabel: String,
    val summaryText: String,
    val sections: CopilotStructuredSection? = null,
    val actions: List<CopilotAction> = emptyList(),
    val isSamplePreview: Boolean = false
)

interface RfCopilotRepository {
    val isLiveGeminiEnabled: Boolean

    fun buildLivePreviewSnippet(telemetry: RfTelemetryPayload, hasHardwareStream: Boolean): String

    suspend fun analyzeSignal(
        prompt: String,
        waterfallCrop: Bitmap?,
        telemetry: RfTelemetryPayload,
        hasHardwareStream: Boolean,
        history: List<CopilotMessage>
    ): CopilotMessage
}

/**
 * Hardware-telemetry-only fallback repository used when Firebase AI Logic is disabled.
 * Never fabricates synthetic signal metrics: if no RTL-SDR USB stream is active,
 * it prompts the user to attach an RTL-SDR V3/V4 dongle; when streaming, it formats
 * real measured DSP values from FftProcessor and ModulationClassifier.
 */
class SampleRfCopilotRepository : RfCopilotRepository {
    override val isLiveGeminiEnabled: Boolean = false

    override fun buildLivePreviewSnippet(
        telemetry: RfTelemetryPayload,
        hasHardwareStream: Boolean
    ): String {
        if (!hasHardwareStream) {
            return "Waiting for RTL-SDR V3/V4 USB dongle. Attach via USB OTG to inspect live I/Q signals."
        }
        val mhz = String.format(Locale.US, "%.2f", telemetry.centerFreqHz / 1_000_000.0)
        val obwKhz = String.format(Locale.US, "%.1f", telemetry.obwHz / 1_000.0)
        val burstPart = if (telemetry.burstDurationMs > 1f) {
            "~${telemetry.burstDurationMs.toInt()}ms timing, "
        } else ""
        return "[Sample] Detected ${telemetry.detectedModulation} at $mhz MHz " +
            "(${burstPart}${obwKhz}kHz OBW, SNR +${telemetry.snrDb.toInt()} dB)."
    }

    override suspend fun analyzeSignal(
        prompt: String,
        waterfallCrop: Bitmap?,
        telemetry: RfTelemetryPayload,
        hasHardwareStream: Boolean,
        history: List<CopilotMessage>
    ): CopilotMessage {
        if (!hasHardwareStream) {
            return CopilotMessage(
                id = System.currentTimeMillis(),
                isUser = false,
                timestampLabel = "Standby",
                summaryText = "No RTL-SDR USB hardware stream is active. Connect an RTL-SDR Blog V3 or V4 dongle via USB OTG to stream real uint8 I/Q telemetry.",
                sections = null,
                actions = emptyList(),
                isSamplePreview = true
            )
        }

        val mhzStr = String.format(Locale.US, "%.3f", telemetry.centerFreqHz / 1_000_000.0)
        val obwKhz = String.format(Locale.US, "%.1f", telemetry.obwHz / 1_000.0)
        val paprStr = String.format(Locale.US, "%.1f", telemetry.paprDb)
        val dutyStr = "${telemetry.dutyCyclePct.toInt()}%"
        val snrStr = "+${telemetry.snrDb.toInt()} dB"

        val recommendedDemod = when {
            telemetry.detectedModulation.contains("OOK", ignoreCase = true) -> DemodMode.OOK
            telemetry.detectedModulation.contains("NFM", ignoreCase = true) -> DemodMode.NFM
            telemetry.detectedModulation.contains("FSK", ignoreCase = true) -> DemodMode.NFM
            else -> DemodMode.AM
        }

        val bandContext = when {
            telemetry.centerFreqHz in 433_000_000L..434_800_000L -> "433 MHz ISM band allocation"
            telemetry.centerFreqHz in 144_000_000L..148_000_000L -> "2m VHF allocation"
            telemetry.centerFreqHz in 118_000_000L..137_000_000L -> "VHF Airband allocation"
            telemetry.centerFreqHz in 1_088_000_000L..1_092_000_000L -> "1090 MHz ADS-B allocation"
            telemetry.centerFreqHz < 28_800_000L -> "HF allocation (< 28.8 MHz)"
            else -> "UHF spectrum allocation"
        }

        val timingStr = if (telemetry.burstDurationMs > 1f) {
            "~${telemetry.burstDurationMs.toInt()}ms burst, $dutyStr measured duty cycle"
        } else {
            "$dutyStr measured duty cycle"
        }

        val symStr = if (telemetry.symbolRateEstBps > 0) {
            "~${String.format(Locale.US, "%.1f", telemetry.symbolRateEstBps / 1000.0)} kbps transition rate"
        } else {
            "Continuous envelope ($obwKhz kHz OBW)"
        }

        val suggestedGain = if (telemetry.adcClipping) {
            (telemetry.gainDb - 6f).coerceAtLeast(8f)
        } else {
            24f
        }

        val cropNote = waterfallCrop?.let { " (waterfall ${it.width}x${it.height}px)" } ?: ""
        val sections = CopilotStructuredSection(
            protocol = bandContext,
            modulation = "${telemetry.detectedModulation}, ~${telemetry.confidencePct}% measured confidence",
            packetTiming = timingStr,
            symbolRateEstimate = symStr,
            signalQuality = "SNR $snrStr, PAPR $paprStr dB, Duty Cycle $dutyStr" +
                if (telemetry.adcClipping) " • ADC CLIPPING" else "",
            recommendation = "Measured live RTL-SDR USB signal at $mhzStr MHz$cropNote. " +
                "Lock & demodulate ${recommendedDemod.label} or capture raw .cu8 IQ."
        )

        return CopilotMessage(
            id = System.currentTimeMillis(),
            isUser = false,
            timestampLabel = "Live Telemetry",
            summaryText = "[Sample Preview] Live RTL-SDR USB telemetry at $mhzStr MHz:",
            sections = sections,
            actions = listOf(
                CopilotAction.LockAndDemod(
                    freqHz = telemetry.centerFreqHz,
                    demodMode = recommendedDemod,
                    label = "Lock & Demod ${recommendedDemod.label}"
                ),
                CopilotAction.SetGain(
                    gainDb = suggestedGain,
                    label = "Set Gain ${suggestedGain.toInt()}dB"
                ),
                CopilotAction.SaveIq("Save IQ")
            ),
            isSamplePreview = true
        )
    }
}
