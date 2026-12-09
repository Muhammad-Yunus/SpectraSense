package com.example.sdr.model

enum class HardwareMode(val shortLabel: String, val displayName: String, val subtitle: String) {
    RTL_SDR_V4(
        shortLabel = "V4",
        displayName = "RTL-SDR Blog V4 (R828D)",
        subtitle = "HF Upconverter + Bias-T + 28.8 MHz TCXO"
    ),
    RTL_SDR_V3(
        shortLabel = "V3",
        displayName = "RTL-SDR Blog V3 (R820T2)",
        subtitle = "R820T2 Quadrature 24–1766 MHz • Direct Q < 28.8 MHz"
    )
}

enum class OperatingMode {
    SWEEP,
    LOCK
}

enum class DemodMode(val label: String) {
    OFF("OFF"),
    NFM("NFM"),
    WFM("WFM"),
    AM("AM"),
    OOK("OOK")
}

enum class FrequencyStep(val label: String, val stepHz: Long) {
    STEP_10_KHZ("10 kHz", 10_000L),
    STEP_100_KHZ("100 kHz", 100_000L),
    STEP_1_MHZ("1 MHz", 1_000_000L)
}

enum class BandPreset(
    val label: String,
    val startHz: Long,
    val endHz: Long,
    val defaultCenterHz: Long,
    val defaultDemod: DemodMode
) {
    HF(
        label = "HF",
        startHz = 7_000_000L,
        endHz = 14_500_000L,
        defaultCenterHz = 9_450_000L,
        defaultDemod = DemodMode.AM
    ),
    FM_BROADCAST(
        label = "FM Broadcast",
        startHz = 88_000_000L,
        endHz = 108_000_000L,
        defaultCenterHz = 101_000_000L,
        defaultDemod = DemodMode.WFM
    ),
    AIRBAND(
        label = "Airband",
        startHz = 118_000_000L,
        endHz = 137_000_000L,
        defaultCenterHz = 127_850_000L,
        defaultDemod = DemodMode.AM
    ),
    VHF_2M(
        label = "2m VHF",
        startHz = 142_000_000L,
        endHz = 148_000_000L,
        defaultCenterHz = 145_500_000L,
        defaultDemod = DemodMode.NFM
    ),
    MARINE_VHF(
        label = "Marine VHF",
        startHz = 156_000_000L,
        endHz = 163_000_000L,
        defaultCenterHz = 156_800_000L,
        defaultDemod = DemodMode.NFM
    ),
    ISM_433(
        label = "ISM 433",
        startHz = 430_000_000L,
        endHz = 440_000_000L,
        defaultCenterHz = 433_920_000L,
        defaultDemod = DemodMode.OOK
    ),
    UHF_70CM(
        label = "UHF 430–476",
        startHz = 430_000_000L,
        endHz = 476_000_000L,
        defaultCenterHz = 446_000_000L,
        defaultDemod = DemodMode.NFM
    ),
    ADS_B_1090(
        label = "ADS-B 1090",
        startHz = 1_088_000_000L,
        endHz = 1_092_000_000L,
        defaultCenterHz = 1_090_000_000L,
        defaultDemod = DemodMode.OOK
    )
}

enum class ModulationType(val label: String, val badgeCode: String) {
    OOK_ASK("OOK / ASK", "OOK"),
    FSK_GFSK("FSK / GFSK", "FSK"),
    NFM_VOICE("NFM Voice", "NFM"),
    WFM_BROADCAST("WFM Broadcast", "WFM"),
    AM("AM Carrier", "AM"),
    CW_CARRIER("CW Carrier", "CW"),
    NOISE_FLOOR("Noise Floor", "NOISE")
}

data class SignalMetrics(
    val obwHz: Double = 0.0,
    val snrDb: Float = 0f,
    val paprDb: Float = 0f,
    val dutyCyclePct: Float = 0f,
    val peakDbFs: Float = -110f,
    val peakFreqHz: Long = 433_920_000L,
    val modulation: ModulationType = ModulationType.NOISE_FLOOR,
    val confidencePct: Int = 0,
    val adcClipping: Boolean = false,
    val noiseFloorDbFs: Float = -108f,
    val burstDurationMs: Float = 0f,
    val symbolRateEstBps: Int = 0
)

data class RecordingState(
    val isRecording: Boolean = false,
    val fileName: String? = null,
    val bytesWritten: Long = 0L,
    val lastSavedMessage: String? = null,
    val errorMessage: String? = null
)

data class RfTelemetryPayload(
    val centerFreqHz: Long,
    val spanStartHz: Long,
    val spanEndHz: Long,
    val obwHz: Double,
    val snrDb: Float,
    val paprDb: Float,
    val dutyCyclePct: Float,
    val peakDbFs: Float,
    val detectedModulation: String,
    val modulationBadge: String,
    val confidencePct: Int,
    val gainDb: Float,
    val hardwareMode: String,
    val operatingMode: String,
    val adcClipping: Boolean,
    val burstDurationMs: Float,
    val symbolRateEstBps: Int
)
