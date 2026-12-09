package com.example.sdr.driver

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.os.Build
import android.util.Log
import com.example.sdr.model.HardwareMode
import kotlin.math.abs
import kotlin.math.roundToInt

enum class UsbConnectResult {
    CONNECTED,
    PERMISSION_REQUESTED,
    NO_DEVICE,
    OPEN_FAILED
}

/**
 * Production Android USB Host bulk-transfer driver for RTL2832U (0x0bda:0x2838 / 0x2832)
 * supporting RTL-SDR Blog V3 (R820T2 + Q-branch Direct Sampling < 28.8 MHz) and
 * RTL-SDR Blog V4 (R828D + HF upconverter LO offset + GPIO band switching).
 *
 * Maintains a 27-byte R82xx shadow register cache (0x05..0x1F) per librtlsdr hardware specs
 * because R820T2/R828D I2C read bytes 0x00..0x04 are status-only registers.
 */
class UsbRtlSdrDriver(
    private val context: Context,
    private var preferredVariant: HardwareMode = HardwareMode.RTL_SDR_V3,
    private val onUsbStateChanged: (connected: Boolean, deviceLabel: String?) -> Unit = { _, _ -> }
) : SdrDataSource {

    companion object {
        private const val TAG = "UsbRtlSdrDriver"
        const val ACTION_USB_PERMISSION = "com.example.sdr.USB_PERMISSION"

        private const val VENDOR_REALTEK = 0x0BDA
        private val SUPPORTED_PIDS = setOf(0x2838, 0x2832)

        private const val USB_OUT = 0x40
        private const val USB_IN = 0xC0
        private const val CTRL_TIMEOUT_MS = 400
        private const val BULK_TIMEOUT_MS = 1000

        // RTL2832U register blocks
        private const val BLOCK_USB = 1
        private const val BLOCK_SYS = 2
        private const val BLOCK_IIC = 6

        // USB registers
        private const val USB_SYSCTL = 0x2000
        private const val USB_EPA_CTL = 0x2148
        private const val USB_EPA_MAXPKT = 0x2158

        // SYS registers
        private const val SYS_DEMOD_CTL = 0x3000
        private const val SYS_GPO = 0x3001
        private const val SYS_GPOE = 0x3003
        private const val SYS_GPD = 0x3004
        private const val SYS_DEMOD_CTL_1 = 0x300B

        // Tuner I2C 8-bit addresses
        private const val R820T_I2C_ADDR = 0x34
        private const val R828D_I2C_ADDR = 0x74
        private const val R82XX_REG_START = 0x05
        private const val RTL_XTAL_HZ = 28_800_000L
        private const val HF_BOUNDARY_HZ = 28_800_000L
        private const val IF_FREQ_HZ = 3_570_000L

        // Standard 16-tap RTL2832U FIR coefficients for 2.4 MSPS
        private val FIR_COEFFS = intArrayOf(
            -54, -36, -41, -40, -32, -14, 14, 53,
            101, 156, 215, 273, 327, 372, 404, 421
        )

        // R82xx 29-step manual gain table (dB) with matching LNA & Mixer register indices
        private val R82XX_GAINS_DB = floatArrayOf(
            0.0f, 0.9f, 1.4f, 2.7f, 3.7f, 7.7f, 8.7f, 12.5f, 14.4f, 15.7f,
            16.6f, 19.7f, 20.7f, 22.9f, 25.4f, 28.0f, 29.7f, 32.8f, 33.8f, 36.4f,
            37.2f, 38.6f, 40.2f, 42.1f, 43.4f, 43.9f, 44.5f, 48.0f, 49.6f
        )

        private val R82XX_LNA_INDEX = intArrayOf(
            0, 1, 1, 2, 2, 3, 4, 5, 5, 6,
            6, 7, 7, 8, 9, 10, 10, 11, 12, 12,
            13, 13, 14, 14, 14, 15, 15, 15, 15
        )

        private val R82XX_MIXER_INDEX = intArrayOf(
            0, 0, 1, 1, 2, 3, 3, 4, 5, 5,
            6, 7, 8, 8, 9, 10, 11, 11, 12, 13,
            13, 14, 14, 14, 15, 15, 15, 15, 15
        )

        // R82xx default shadow registers for 0x05..0x1F (27 bytes)
        private val R82XX_INIT_REGS = intArrayOf(
            0x83, 0x32, 0x75, 0xC0, 0x40, 0xD6, 0x6C, 0xF5,
            0x63, 0x75, 0x68, 0x6C, 0x83, 0x80, 0x00, 0x0F,
            0x00, 0xC0, 0x30, 0x48, 0xCC, 0x60, 0x00, 0x54,
            0xAE, 0x4A, 0xC0
        )

        fun isSupportedDevice(device: UsbDevice): Boolean {
            return (device.vendorId == VENDOR_REALTEK && device.productId in SUPPORTED_PIDS) ||
                (device.vendorId == 0x0CCD && device.productId == 0x00D7) ||
                (device.vendorId == 0x1D19 && device.productId == 0x1104)
        }
    }

    private val usbManager: UsbManager? =
        context.getSystemService(Context.USB_SERVICE) as? UsbManager

    @Volatile
    private var connection: UsbDeviceConnection? = null
    @Volatile
    private var hardwareReady: Boolean = false
    private var usbInterface: UsbInterface? = null
    private var bulkInEndpoint: UsbEndpoint? = null
    private var activeDevice: UsbDevice? = null

    private val r82xxRegs = IntArray(R82XX_INIT_REGS.size)

    private var currentSampleRateHz: Int = 2_400_000
    private var currentCenterFreqHz: Long = 433_920_000L
    private var lastAppliedFreqHz: Long = -1L
    private var lastAppliedIfFreqHz: Long = -1L
    private var currentGainDb: Float = 28.0f
    private var lastAppliedGainIndex: Int = -1
    private var directSamplingActive: Boolean? = null
    private var receiverRegistered: Boolean = false
    private var tunerI2cAddr: Int =
        if (preferredVariant == HardwareMode.RTL_SDR_V4) R828D_I2C_ADDR else R820T_I2C_ADDR
    @Volatile
    var tunerVerified: Boolean = false
        private set
    @Volatile
    var pllLocked: Boolean = false
        private set
    @Volatile
    var i2cErrorCount: Int = 0
        private set

    override val isHardwareConnected: Boolean
        get() = hardwareReady && connection != null && bulkInEndpoint != null

    override val hardwareTag: String
        get() {
            val mode = when {
                isHardwareConnected && tunerI2cAddr == R828D_I2C_ADDR -> "V4"
                isHardwareConnected -> "V3"
                else -> preferredVariant.shortLabel
            }
            return when {
                !isHardwareConnected -> "$mode • NO USB"
                !tunerVerified -> "$mode • I2C ERR"
                directSamplingActive == false && !pllLocked -> "$mode • NO LOCK"
                else -> "$mode • USB"
            }
        }

    fun tunerDiagnosticSummary(freqHz: Long): String? {
        if (!isHardwareConnected) return null
        if (!tunerVerified) {
            return "RTL2832U connected, but R820T2/R828D tuner did not respond on I2C (err=$i2cErrorCount)"
        }
        if (directSamplingActive == false && !pllLocked) {
            return "Tuner PLL unlocked at ${String.format(java.util.Locale.US, "%.3f MHz", freqHz / 1_000_000.0)}"
        }
        return null
    }

    fun setPreferredVariant(variant: HardwareMode) {
        preferredVariant = variant
        if (!isHardwareConnected) {
            tunerI2cAddr = if (variant == HardwareMode.RTL_SDR_V4) R828D_I2C_ADDR else R820T_I2C_ADDR
        }
    }

    private val usbReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            val device: UsbDevice? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(UsbManager.EXTRA_DEVICE)
            }
            when (intent.action) {
                ACTION_USB_PERMISSION -> {
                    val granted = intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)
                    val target = device ?: findAttachedDevice()
                    if (granted && target != null && isSupportedDevice(target)) {
                        if (openDevice(target)) {
                            onUsbStateChanged(true, target.productName ?: "RTL-SDR")
                        } else {
                            onUsbStateChanged(false, null)
                        }
                    }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    if (device != null && isSupportedDevice(device)) {
                        requestOrOpenDetailed(device)
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    if (device != null && (activeDevice == null || device.deviceId == activeDevice?.deviceId)) {
                        close()
                        onUsbStateChanged(false, null)
                    }
                }
            }
        }
    }

    fun registerUsbReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_USB_PERMISSION)
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        // RECEIVER_EXPORTED is required on Android 13+/14+ so PendingIntent USB permission
        // broadcasts dispatched by Android SystemUI reach this receiver.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(usbReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(usbReceiver, filter)
        }
        receiverRegistered = true
    }

    fun unregisterUsbReceiver() {
        if (!receiverRegistered) return
        try {
            context.unregisterReceiver(usbReceiver)
        } catch (_: IllegalArgumentException) {
        }
        receiverRegistered = false
    }

    fun findAttachedDevice(): UsbDevice? {
        return usbManager?.deviceList?.values?.firstOrNull { isSupportedDevice(it) }
    }

    fun requestOrOpenDetailed(device: UsbDevice? = findAttachedDevice()): UsbConnectResult {
        val manager = usbManager ?: return UsbConnectResult.NO_DEVICE
        val target = device ?: return UsbConnectResult.NO_DEVICE
        if (manager.hasPermission(target)) {
            return if (openDevice(target)) {
                onUsbStateChanged(true, target.productName ?: "RTL-SDR")
                UsbConnectResult.CONNECTED
            } else {
                UsbConnectResult.OPEN_FAILED
            }
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val permissionIntent = PendingIntent.getBroadcast(
            context,
            0,
            Intent(ACTION_USB_PERMISSION).setPackage(context.packageName),
            flags
        )
        manager.requestPermission(target, permissionIntent)
        return UsbConnectResult.PERMISSION_REQUESTED
    }

    override fun open(): Boolean {
        val device = findAttachedDevice() ?: return false
        return if (usbManager?.hasPermission(device) == true) {
            openDevice(device)
        } else {
            requestOrOpenDetailed(device)
            false
        }
    }

    @Synchronized
    private fun openDevice(device: UsbDevice): Boolean {
        close()
        val manager = usbManager ?: return false
        if (!manager.hasPermission(device)) return false

        val intf = (0 until device.interfaceCount)
            .map { device.getInterface(it) }
            .firstOrNull { candidate ->
                (0 until candidate.endpointCount).any { idx ->
                    val ep = candidate.getEndpoint(idx)
                    ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                        ep.direction == UsbConstants.USB_DIR_IN &&
                        ep.address == 0x81
                }
            } ?: return false

        val epIn = (0 until intf.endpointCount)
            .map { intf.getEndpoint(it) }
            .firstOrNull {
                it.type == UsbConstants.USB_ENDPOINT_XFER_BULK &&
                    it.direction == UsbConstants.USB_DIR_IN
            } ?: return false

        val conn = manager.openDevice(device) ?: return false
        if (!conn.claimInterface(intf, true)) {
            conn.close()
            return false
        }

        hardwareReady = false
        activeDevice = device
        usbInterface = intf
        bulkInEndpoint = epIn
        connection = conn
        lastAppliedFreqHz = -1L
        lastAppliedIfFreqHz = -1L
        lastAppliedGainIndex = -1
        directSamplingActive = null
        tunerVerified = false
        pllLocked = false
        i2cErrorCount = 0

        return try {
            initBaseband()
            tunerI2cAddr = detectTunerI2cAddress()
            initR82xxTuner()
            applySampleRateInternal(currentSampleRateHz)
            applyGainInternal(currentGainDb)
            applyCenterFreqInternal(currentCenterFreqHz)
            resetBulkBuffer()
            hardwareReady = true
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize RTL2832U over USB", e)
            close()
            false
        }
    }

    @Synchronized
    override fun close() {
        hardwareReady = false
        val conn = connection
        val intf = usbInterface
        if (conn != null && intf != null) {
            try {
                setI2cRepeater(false)
                conn.releaseInterface(intf)
            } catch (_: Exception) {
            }
        }
        try {
            conn?.close()
        } catch (_: Exception) {
        }
        connection = null
        usbInterface = null
        bulkInEndpoint = null
        activeDevice = null
        lastAppliedFreqHz = -1L
        lastAppliedIfFreqHz = -1L
        lastAppliedGainIndex = -1
        directSamplingActive = null
        tunerVerified = false
        pllLocked = false
    }

    @Synchronized
    override fun setCenterFrequencyHz(freqHz: Long) {
        currentCenterFreqHz = freqHz
        if (connection == null) return
        if (freqHz == lastAppliedFreqHz) return
        applyCenterFreqInternal(freqHz)
    }

    private fun applyCenterFreqInternal(freqHz: Long) {
        val isHf = freqHz < HF_BOUNDARY_HZ
        if (tunerI2cAddr == R828D_I2C_ADDR) {
            // RTL-SDR Blog V4: R828D + +28.8 MHz HF upconverter + GPIO band switching
            applyDirectSamplingInternal(false)
            if (lastAppliedIfFreqHz != IF_FREQ_HZ) {
                setIfFreq(IF_FREQ_HZ)
                lastAppliedIfFreqHz = IF_FREQ_HZ
            }
            setV4GpioForBand(freqHz)
            val tunedRf = if (isHf) freqHz + RTL_XTAL_HZ else freqHz
            setR82xxMux(tunedRf + IF_FREQ_HZ)
            tuneR82xxPll(tunedRf)
        } else {
            // RTL-SDR Blog V3: R820T2 Low-IF quadrature >= 28.8 MHz, Q-branch direct sampling < 28.8 MHz
            if (isHf) {
                applyDirectSamplingInternal(true)
                lastAppliedIfFreqHz = 0L
                tuneDirectSamplingNco(freqHz)
            } else {
                applyDirectSamplingInternal(false)
                if (lastAppliedIfFreqHz != IF_FREQ_HZ) {
                    setIfFreq(IF_FREQ_HZ)
                    lastAppliedIfFreqHz = IF_FREQ_HZ
                }
                setR82xxMux(freqHz + IF_FREQ_HZ)
                tuneR82xxPll(freqHz)
            }
        }
        lastAppliedFreqHz = freqHz
    }

    @Synchronized
    override fun setSampleRateHz(rateHz: Int) {
        currentSampleRateHz = rateHz.coerceIn(225_001, 3_200_000)
        if (connection == null) return
        applySampleRateInternal(currentSampleRateHz)
        resetBulkBuffer()
    }

    private fun applySampleRateInternal(rateHz: Int) {
        val rsampRatio = ((RTL_XTAL_HZ shl 22) / rateHz.toLong()) and 0x0FFFFFFCL
        val realRate = ((RTL_XTAL_HZ shl 22) / rsampRatio).toInt()
        currentSampleRateHz = realRate

        demodWriteReg(1, 0x9F, ((rsampRatio shr 16) and 0xFFFF).toInt(), 2)
        demodWriteReg(1, 0xA1, (rsampRatio and 0xFFFF).toInt(), 2)
        demodWriteReg(1, 0x01, 0x14, 1)
        demodWriteReg(1, 0x01, 0x10, 1)
    }

    @Synchronized
    override fun setGainDb(gainDb: Float) {
        currentGainDb = gainDb.coerceIn(0f, 49.6f)
        if (connection == null) return
        applyGainInternal(currentGainDb)
    }

    private fun applyGainInternal(gainDb: Float) {
        var bestIdx = 0
        var bestDiff = Float.MAX_VALUE
        for (i in R82XX_GAINS_DB.indices) {
            val d = abs(R82XX_GAINS_DB[i] - gainDb)
            if (d < bestDiff) {
                bestDiff = d
                bestIdx = i
            }
        }
        if (bestIdx == lastAppliedGainIndex) return
        lastAppliedGainIndex = bestIdx

        val lnaIndex = R82XX_LNA_INDEX[bestIdx]
        val mixerIndex = R82XX_MIXER_INDEX[bestIdx]

        setI2cRepeater(true)
        // Enable manual LNA (0x05 bit 4 = 1) & manual Mixer (0x07 bit 4 = 0)
        r82xxWriteMasked(0x05, 0x10 or lnaIndex, 0x1F)
        r82xxWriteMasked(0x07, mixerIndex, 0x1F)
        // Constant VGA gain step (16.3 dB) per librtlsdr manual gain curve
        r82xxWriteMasked(0x0C, 0x08, 0x9F)
        setI2cRepeater(false)
    }

    @Synchronized
    override fun setDirectSampling(enabled: Boolean) {
        if (connection == null) {
            directSamplingActive = enabled
            return
        }
        applyDirectSamplingInternal(enabled)
    }

    private fun applyDirectSamplingInternal(enabled: Boolean) {
        if (directSamplingActive == enabled) return
        directSamplingActive = enabled
        if (enabled) {
            // RTL-SDR V3 Q-branch direct sampling (< 28.8 MHz): Q-ADC pin via 0x08 = 0xCD
            demodWriteReg(1, 0xB1, 0x1A, 1)
            demodWriteReg(0, 0x08, 0xCD, 1)
            demodWriteReg(0, 0x06, 0x80, 1)
            demodWriteReg(0, 0x19, 0x05, 1)
            demodWriteReg(1, 0x15, 0x00, 1)
        } else {
            // R820T2 / R828D Low-IF 3.57 MHz quadrature mode (In-phase ADC -> hardware DDC I/Q)
            demodWriteReg(1, 0xB1, 0x1A, 1)
            demodWriteReg(0, 0x08, 0x4D, 1)
            demodWriteReg(0, 0x06, 0x80, 1)
            demodWriteReg(0, 0x19, 0x05, 1)
            demodWriteReg(1, 0x15, 0x01, 1)
        }
    }

    @Synchronized
    fun recoverBulkEndpoint() {
        if (connection != null) {
            resetBulkBuffer()
        }
    }

    fun isAttachedDeviceStillPresent(): Boolean = findAttachedDevice() != null

    override fun readIqSamples(buffer: ByteArray): Int {
        if (!hardwareReady) return 0
        val conn = connection ?: return -1
        val ep = bulkInEndpoint ?: return -1
        val transferred = conn.bulkTransfer(ep, buffer, buffer.size, BULK_TIMEOUT_MS)
        return if (transferred > 0) transferred and 0x7FFFFFFE else transferred
    }

    private fun initBaseband() {
        writeReg(BLOCK_USB, USB_SYSCTL, 0x09, 1)
        writeReg(BLOCK_USB, USB_EPA_MAXPKT, 0x0002, 2)
        writeReg(BLOCK_USB, USB_EPA_CTL, 0x1002, 2)

        writeReg(BLOCK_SYS, SYS_DEMOD_CTL_1, 0x22, 1)
        writeReg(BLOCK_SYS, SYS_DEMOD_CTL, 0xE8, 1)

        // Reset demodulator and clear IF / phase offsets
        demodWriteReg(1, 0x01, 0x14, 1)
        demodWriteReg(1, 0x01, 0x10, 1)
        demodWriteReg(1, 0x15, 0x00, 1)
        demodWriteReg(1, 0x16, 0x0000, 2)
        for (reg in 0x16..0x1B) {
            demodWriteReg(1, reg, 0x00, 1)
        }

        // Load 16-tap RTL2832U FIR lowpass filter coefficients (12-bit packed)
        setFirCoefficients()

        // Enable SDR mode, disable DAGC, and configure Low-IF defaults for R82xx
        demodWriteReg(0, 0x19, 0x05, 1)
        demodWriteReg(1, 0x93, 0xF0, 1)
        demodWriteReg(1, 0x94, 0x0F, 1)
        demodWriteReg(1, 0x11, 0x00, 1)
        demodWriteReg(1, 0x04, 0x00, 1)
        demodWriteReg(0, 0x61, 0x60, 1)
        demodWriteReg(0, 0x06, 0x80, 1)
        demodWriteReg(1, 0xB1, 0x1A, 1)
        demodWriteReg(0, 0x08, 0x4D, 1)
        demodWriteReg(0, 0x0D, 0x83, 1)
        demodWriteReg(1, 0x3E, 0x00, 1)
        demodWriteReg(1, 0x3F, 0x00, 1)
    }

    private fun setFirCoefficients() {
        // Pack first 8 8-bit coeffs and next 8 12-bit coeffs per librtlsdr format
        val packed = ByteArray(20)
        for (i in 0 until 8) {
            packed[i] = FIR_COEFFS[i].toByte()
        }
        var outIdx = 8
        for (i in 8 until 16 step 2) {
            val c0 = FIR_COEFFS[i]
            val c1 = FIR_COEFFS[i + 1]
            packed[outIdx++] = (c0 shr 4).toByte()
            packed[outIdx++] = (((c0 and 0x0F) shl 4) or ((c1 shr 8) and 0x0F)).toByte()
            packed[outIdx++] = (c1 and 0xFF).toByte()
        }
        for (i in packed.indices) {
            demodWriteReg(1, 0x1C + i, packed[i].toInt() and 0xFF, 1)
        }
    }

    private fun setIfFreq(ifHz: Long) {
        val ifVal = (-(ifHz.toDouble() * (1L shl 22)) / RTL_XTAL_HZ.toDouble()).roundToInt()
        demodWriteReg(1, 0x19, (ifVal shr 16) and 0x3F, 1)
        demodWriteReg(1, 0x1A, (ifVal shr 8) and 0xFF, 1)
        demodWriteReg(1, 0x1B, ifVal and 0xFF, 1)
    }

    private fun detectTunerI2cAddress(): Int {
        val candidates = if (preferredVariant == HardwareMode.RTL_SDR_V4) {
            intArrayOf(R828D_I2C_ADDR, R820T_I2C_ADDR)
        } else {
            intArrayOf(R820T_I2C_ADDR, R828D_I2C_ADDR)
        }
        for (addr in candidates) {
            setI2cRepeater(true)
            val probe = i2cReadReg(addr, 0x00)
            setI2cRepeater(false)
            if (probe == 0x69) {
                tunerVerified = true
                return addr
            }
        }
        tunerVerified = false
        return candidates[0]
    }

    private fun initR82xxTuner() {
        System.arraycopy(R82XX_INIT_REGS, 0, r82xxRegs, 0, R82XX_INIT_REGS.size)
        setI2cRepeater(true)
        r82xxWriteBlock(R82XX_REG_START, r82xxRegs, r82xxRegs.size)

        // r82xx_set_tv_standard(3, TUNER_DIGITAL_TV, 0): 3.57 MHz Low-IF SDR mode
        r82xxWriteMasked(0x0C, 0x00, 0x0F)
        r82xxWriteMasked(0x1D, 0x00, 0x38)
        val calCode = r82xxCalibrate()
        r82xxWriteMasked(0x0A, 0x10 or calCode, 0x1F) // filt_q | fil_cal_code
        r82xxWriteMasked(0x0B, 0x6B, 0xEF)           // hp_cor = 0x6B
        r82xxWriteMasked(0x07, 0x00, 0x80)           // img_r = 0x00 (on reg 0x07, NOT 0x08)
        r82xxWriteMasked(0x06, 0x10, 0x30)           // filt_gain = 0x10 (+3dB, 6MHz)
        r82xxWriteMasked(0x1E, 0x60, 0x60)           // ext_enable = 0x60
        r82xxWriteMasked(0x05, 0x80, 0x80)           // loop_through OFF (bit 7 = 1)
        r82xxWriteMasked(0x1F, 0x00, 0x80)           // lt_att = 0x00
        r82xxWriteMasked(0x0F, 0x00, 0x80)           // flt_ext_widest = 0x00
        r82xxWriteMasked(0x19, 0x60, 0x60)           // polyfil_cur = 0x60

        // r82xx_sysfreq_sel(0, TUNER_DIGITAL_TV, SYS_DVBT)
        r82xxWriteMasked(0x1D, 0x00, 0x38)
        r82xxWriteMasked(0x11, 0x38, 0x38)           // cp_cur = 0x38 (auto)
        r82xxWriteMasked(0x17, 0x30, 0x30)           // div_buf_cur = 0x30
        r82xxWriteMasked(0x0A, 0x40, 0x60)           // filter_cur = 0x40
        r82xxWriteMasked(0x1D, 0xE5, 0xC7)           // lna_top = 0xE5
        r82xxWriteMasked(0x1C, 0x24, 0xF8)           // mixer_top = 0x24
        r82xxWriteReg(0x0D, 0x53)                    // lna_vth_l = 0x53
        r82xxWriteReg(0x0E, 0x75)                    // mixer_vth_l = 0x75
        r82xxWriteMasked(0x05, 0x00, 0x60)           // air_cable1_in = 0x00
        r82xxWriteMasked(0x06, 0x00, 0x08)           // cable2_in = 0x00
        r82xxWriteMasked(0x06, 0x40, 0x40)           // pre_dect = 0x40 (ON)
        r82xxWriteMasked(0x1A, 0x20, 0x30)           // agc_clk = 60 Hz
        r82xxWriteMasked(0x1E, 0x0E, 0x1F)           // lna_discharge = 0x0E
        setI2cRepeater(false)
    }

    private fun r82xxCalibrate(): Int {
        r82xxWriteMasked(0x0B, 0x60, 0x60)
        r82xxWriteMasked(0x0F, 0x04, 0x04) // Calibration clock ON
        r82xxWriteMasked(0x10, 0x00, 0x03) // XTAL cap 0pF
        tuneR82xxPllInternal(56_000_000L)
        r82xxWriteMasked(0x0B, 0x10, 0x10) // Trigger filter calibration
        try {
            Thread.sleep(2)
        } catch (_: InterruptedException) {
        }
        r82xxWriteMasked(0x0B, 0x00, 0x10)
        r82xxWriteMasked(0x0F, 0x00, 0x04) // Calibration clock OFF
        val status = ByteArray(5)
        if (r82xxReadStatus(status, 5)) {
            val code = status[4].toInt() and 0x0F
            if (code in 1..14) return code
        }
        return 8
    }

    private fun setR82xxMux(loFreqHz: Long) {
        val mhz = loFreqHz / 1_000_000.0
        val openD: Int
        val rfMuxPoly: Int
        val tfBand: Int
        when {
            mhz < 50.0 -> {
                openD = 0x08; rfMuxPoly = 0x02; tfBand = 0xDF
            }
            mhz < 55.0 -> {
                openD = 0x08; rfMuxPoly = 0x02; tfBand = 0xBE
            }
            mhz < 60.0 -> {
                openD = 0x08; rfMuxPoly = 0x02; tfBand = 0x8B
            }
            mhz < 65.0 -> {
                openD = 0x08; rfMuxPoly = 0x02; tfBand = 0x78
            }
            mhz < 70.0 -> {
                openD = 0x08; rfMuxPoly = 0x02; tfBand = 0x69
            }
            mhz < 75.0 -> {
                openD = 0x08; rfMuxPoly = 0x02; tfBand = 0x58
            }
            mhz < 80.0 -> {
                openD = 0x00; rfMuxPoly = 0x02; tfBand = 0x44
            }
            mhz < 100.0 -> {
                openD = 0x00; rfMuxPoly = 0x02; tfBand = 0x34
            }
            mhz < 120.0 -> {
                openD = 0x00; rfMuxPoly = 0x02; tfBand = 0x24
            }
            mhz < 180.0 -> {
                openD = 0x00; rfMuxPoly = 0x02; tfBand = 0x14
            }
            mhz < 250.0 -> {
                openD = 0x00; rfMuxPoly = 0x02; tfBand = 0x13
            }
            mhz < 310.0 -> {
                openD = 0x00; rfMuxPoly = 0x02; tfBand = 0x11
            }
            mhz < 588.0 -> {
                openD = 0x00; rfMuxPoly = 0x41; tfBand = 0x00
            }
            else -> {
                openD = 0x00; rfMuxPoly = 0x40; tfBand = 0x00
            }
        }
        setI2cRepeater(true)
        r82xxWriteMasked(0x17, openD, 0x08)
        r82xxWriteMasked(0x1A, rfMuxPoly, 0xC3)
        r82xxWriteReg(0x1B, tfBand)
        r82xxWriteMasked(0x10, 0x08, 0x0B) // XTAL_LOW_CAP_0P: xtal_cap0p | 0x08 (preserve bit 2)
        // Clear IMR calibration bits [5:0] only — preserve bit 7 (PWD_AMP) ON!
        r82xxWriteMasked(0x08, 0x00, 0x3F)
        r82xxWriteMasked(0x09, 0x00, 0x3F)
        setI2cRepeater(false)
    }

    private fun setV4GpioForBand(freqHz: Long) {
        // GPIO 4 & GPIO 5 control RTL-SDR Blog V4 HF upconverter & FM band filter;
        // leave GPIO 0 (Bias-T) untouched (input / disabled).
        val gpoVal = when {
            freqHz < HF_BOUNDARY_HZ -> 0x20 // HF upconverter path active
            freqHz in 87_000_000L..110_000_000L -> 0x10 // Broadcast FM notch
            else -> 0x00
        }
        writeReg(BLOCK_SYS, SYS_GPD, 0x00, 1)
        writeReg(BLOCK_SYS, SYS_GPOE, 0x30, 1)
        writeReg(BLOCK_SYS, SYS_GPO, gpoVal, 1)
    }

    private fun tuneDirectSamplingNco(freqHz: Long) {
        val clamped = freqHz.coerceIn(500_000L, HF_BOUNDARY_HZ)
        val halfXtal = RTL_XTAL_HZ / 2L
        val foldedHz: Long
        val specInv: Int
        if (clamped > halfXtal) {
            foldedHz = RTL_XTAL_HZ - clamped
            specInv = 0x01
        } else {
            foldedHz = clamped
            specInv = 0x00
        }
        demodWriteReg(1, 0x15, specInv, 1)
        val ncoFreq = ((foldedHz.toDouble() / RTL_XTAL_HZ.toDouble()) * (1L shl 22)).roundToInt()
        demodWriteReg(1, 0x19, (ncoFreq shr 16) and 0x3F, 1)
        demodWriteReg(1, 0x1A, (ncoFreq shr 8) and 0xFF, 1)
        demodWriteReg(1, 0x1B, ncoFreq and 0xFF, 1)
    }

    private fun tuneR82xxPll(rfFreqHz: Long) {
        setI2cRepeater(true)
        pllLocked = tuneR82xxPllInternal(rfFreqHz + IF_FREQ_HZ)
        // Enable 8 kHz PLL autotune tracking
        r82xxWriteMasked(0x1A, 0x08, 0x08)
        setI2cRepeater(false)
    }

    private fun tuneR82xxPllInternal(loFreqHz: Long): Boolean {
        var mixDiv = 2
        var divNum = 0
        while (mixDiv < 64 && (loFreqHz * mixDiv) < 1_770_000_000L) {
            mixDiv *= 2
            divNum++
        }
        val vcoFreqHz = loFreqHz * mixDiv
        val pllRef = RTL_XTAL_HZ
        val vcoDiv = (vcoFreqHz * 65_536L + pllRef) / (2L * pllRef)
        val nint = (vcoDiv / 65_536L).toInt()
        val sdm = (vcoDiv % 65_536L).toInt() and 0xFFFF

        val ni = ((nint - 13) / 4).coerceIn(0, 63)
        val si = (nint - 4 * ni - 13).coerceIn(0, 3)

        r82xxWriteMasked(0x10, 0x00, 0x10) // refdiv2 = 0 for 28.8 MHz xtal
        r82xxWriteMasked(0x10, (divNum shl 5), 0xE0)
        // Restore default VCO current (0x80) and set fractional/integer SDM mode
        r82xxWriteMasked(0x12, 0x80 or (if (sdm != 0) 0x00 else 0x08), 0xE8)
        r82xxWriteReg(0x14, (ni and 0x3F) or (si shl 6))
        r82xxWriteReg(0x16, (sdm shr 8) and 0xFF)
        r82xxWriteReg(0x15, sdm and 0xFF)

        // Verify PLL lock detector (bit 0x40 of status byte 2) with up to 10 ms settle;
        // boost VCO current (0x60) if initial lock does not settle within 4 ms.
        val status = ByteArray(3)
        for (attempt in 0 until 5) {
            try {
                Thread.sleep(2)
            } catch (_: InterruptedException) {
            }
            if (r82xxReadStatus(status, 3) && ((status[2].toInt() and 0x40) != 0)) {
                return true
            }
            if (attempt == 1) {
                r82xxWriteMasked(0x12, 0x60, 0xE0)
            }
        }
        return false
    }

    private fun resetBulkBuffer() {
        // librtlsdr rtlsdr_reset_buffer(): assert EPA FIFO reset (0x1002) then clear reset & enable (0x0000)
        writeReg(BLOCK_USB, USB_EPA_CTL, 0x1002, 2)
        writeReg(BLOCK_USB, USB_EPA_CTL, 0x0000, 2)
    }

    private fun setI2cRepeater(enabled: Boolean) {
        demodWriteReg(1, 0x01, if (enabled) 0x18 else 0x10, 1)
    }

    private fun r82xxBitRev(byteVal: Int): Int {
        val b = byteVal and 0xFF
        var rev = 0
        for (bit in 0 until 8) {
            rev = (rev shl 1) or ((b ushr bit) and 1)
        }
        return rev
    }

    private fun r82xxReadStatus(outBuf: ByteArray, len: Int): Boolean {
        val conn = connection ?: return false
        val raw = ByteArray(len)
        val read = conn.controlTransfer(USB_IN, 0, tunerI2cAddr, BLOCK_IIC shl 8, raw, len, CTRL_TIMEOUT_MS)
        if (read < len) {
            i2cErrorCount++
            return false
        }
        for (i in 0 until len) {
            outBuf[i] = r82xxBitRev(raw[i].toInt()).toByte()
        }
        return true
    }

    private fun r82xxWriteBlock(startReg: Int, values: IntArray, len: Int) {
        val conn = connection ?: return
        var reg = startReg
        var pos = 0
        var remaining = len
        val index = (BLOCK_IIC shl 8) or 0x10
        while (remaining > 0) {
            val chunk = remaining.coerceAtMost(7)
            val payload = ByteArray(chunk + 1)
            payload[0] = (reg and 0xFF).toByte()
            for (i in 0 until chunk) {
                payload[i + 1] = (values[pos + i] and 0xFF).toByte()
            }
            val rc = conn.controlTransfer(USB_OUT, 0, tunerI2cAddr, index, payload, payload.size, CTRL_TIMEOUT_MS)
            if (rc < 0) {
                i2cErrorCount++
            }
            reg += chunk
            pos += chunk
            remaining -= chunk
        }
    }

    private fun r82xxWriteReg(reg: Int, value: Int) {
        val idx = reg - R82XX_REG_START
        if (idx in r82xxRegs.indices) {
            r82xxRegs[idx] = value and 0xFF
        }
        i2cWriteReg(tunerI2cAddr, reg, value and 0xFF)
    }

    private fun r82xxWriteMasked(reg: Int, value: Int, mask: Int) {
        val idx = reg - R82XX_REG_START
        val existing = if (idx in r82xxRegs.indices) r82xxRegs[idx] else 0
        val updated = (existing and mask.inv()) or (value and mask)
        r82xxWriteReg(reg, updated)
    }

    private fun writeReg(block: Int, addr: Int, value: Int, len: Int) {
        val conn = connection ?: return
        val data = if (len == 1) {
            byteArrayOf((value and 0xFF).toByte())
        } else {
            byteArrayOf(((value shr 8) and 0xFF).toByte(), (value and 0xFF).toByte())
        }
        val index = (block shl 8) or 0x10
        conn.controlTransfer(USB_OUT, 0, addr, index, data, len, CTRL_TIMEOUT_MS)
    }

    private fun demodWriteReg(page: Int, addr: Int, value: Int, len: Int) {
        val conn = connection ?: return
        val data = if (len == 1) {
            byteArrayOf((value and 0xFF).toByte())
        } else {
            byteArrayOf(((value shr 8) and 0xFF).toByte(), (value and 0xFF).toByte())
        }
        val index = 0x10 or page
        val regAddr = (addr shl 8) or 0x20
        conn.controlTransfer(USB_OUT, 0, regAddr, index, data, len, CTRL_TIMEOUT_MS)
        // Mandatory hardware sync flush per librtlsdr rtlsdr_demod_write_reg
        demodReadReg(0x0A, 0x01, 1)
    }

    private fun demodReadReg(page: Int, addr: Int, len: Int): Int {
        val conn = connection ?: return -1
        val data = ByteArray(len.coerceIn(1, 2))
        val regAddr = (addr shl 8) or 0x20
        val read = conn.controlTransfer(USB_IN, 0, regAddr, page, data, data.size, CTRL_TIMEOUT_MS)
        if (read < 0) return -1
        return if (len == 1) {
            data[0].toInt() and 0xFF
        } else {
            ((data[1].toInt() and 0xFF) shl 8) or (data[0].toInt() and 0xFF)
        }
    }

    private fun i2cWriteReg(i2cAddr: Int, reg: Int, value: Int) {
        val conn = connection ?: return
        val data = byteArrayOf((reg and 0xFF).toByte(), (value and 0xFF).toByte())
        val index = (BLOCK_IIC shl 8) or 0x10
        val rc = conn.controlTransfer(USB_OUT, 0, i2cAddr, index, data, data.size, CTRL_TIMEOUT_MS)
        if (rc < 0) {
            i2cErrorCount++
        }
    }

    private fun i2cReadReg(i2cAddr: Int, reg: Int): Int {
        val conn = connection ?: return -1
        val outData = byteArrayOf((reg and 0xFF).toByte())
        val index = (BLOCK_IIC shl 8) or 0x10
        val writeRc = conn.controlTransfer(USB_OUT, 0, i2cAddr, index, outData, 1, CTRL_TIMEOUT_MS)
        if (writeRc < 0) return -1
        val inData = ByteArray(1)
        val read = conn.controlTransfer(USB_IN, 0, i2cAddr, BLOCK_IIC shl 8, inData, 1, CTRL_TIMEOUT_MS)
        return if (read > 0) inData[0].toInt() and 0xFF else -1
    }
}
