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
import kotlin.math.roundToInt

/**
 * Production Android USB Host bulk-transfer driver for RTL2832U (0x0bda:0x2838 / 0x2832)
 * supporting RTL-SDR Blog V3 (R820T2 + Q-branch Direct Sampling < 28.8 MHz) and
 * RTL-SDR Blog V4 (R828D + HF upconverter LO offset + GPIO band switching).
 */
class UsbRtlSdrDriver(
    private val context: Context,
    private var preferredVariant: HardwareMode = HardwareMode.RTL_SDR_V4,
    private val onUsbStateChanged: (connected: Boolean, deviceLabel: String?) -> Unit = { _, _ -> }
) : SdrDataSource {

    companion object {
        private const val TAG = "UsbRtlSdrDriver"
        const val ACTION_USB_PERMISSION = "com.example.sdr.USB_PERMISSION"

        private const val VENDOR_REALTEK = 0x0BDA
        private val SUPPORTED_PIDS = setOf(0x2838, 0x2832)

        private const val USB_OUT = 0x40
        private const val USB_IN = 0xC0
        private const val CTRL_TIMEOUT_MS = 350
        private const val BULK_TIMEOUT_MS = 600

        // RTL2832U register blocks
        private const val BLOCK_DEMOD = 0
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
        private const val RTL_XTAL_HZ = 28_800_000L
        private const val HF_BOUNDARY_HZ = 28_800_000L
        private const val IF_FREQ_HZ = 3_570_000L

        // Standard 16-tap RTL2832U FIR coefficients for 2.4 MSPS
        private val FIR_COEFFS = intArrayOf(
            -54, -36, -41, -40, -32, -14, 14, 53,
            101, 156, 215, 273, 327, 372, 404, 421
        )

        // R82xx 29-step manual gain table (dB)
        private val R82XX_GAINS_DB = floatArrayOf(
            0.0f, 0.9f, 1.4f, 2.7f, 3.7f, 7.7f, 8.7f, 12.5f, 14.4f, 15.7f,
            16.6f, 19.7f, 20.7f, 22.9f, 25.4f, 28.0f, 29.7f, 32.8f, 33.8f, 36.4f,
            37.2f, 38.6f, 40.2f, 42.1f, 43.4f, 43.9f, 44.5f, 48.0f, 49.6f
        )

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
    private var usbInterface: UsbInterface? = null
    private var bulkInEndpoint: UsbEndpoint? = null
    private var activeDevice: UsbDevice? = null

    private var currentSampleRateHz: Int = 2_400_000
    private var currentCenterFreqHz: Long = 433_920_000L
    private var currentGainDb: Float = 28.0f
    private var directSamplingActive: Boolean = false
    private var receiverRegistered: Boolean = false
    private var tunerI2cAddr: Int =
        if (preferredVariant == HardwareMode.RTL_SDR_V4) R828D_I2C_ADDR else R820T_I2C_ADDR

    override val isHardwareConnected: Boolean
        get() = connection != null && bulkInEndpoint != null

    override val hardwareTag: String
        get() {
            val mode = when {
                isHardwareConnected && tunerI2cAddr == R828D_I2C_ADDR -> "V4"
                isHardwareConnected -> "V3"
                else -> preferredVariant.shortLabel
            }
            return if (isHardwareConnected) "$mode • USB" else "$mode • NO USB"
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
                    if (granted && device != null && isSupportedDevice(device)) {
                        if (openDevice(device)) {
                            onUsbStateChanged(true, device.productName ?: "RTL-SDR")
                        }
                    }
                }
                UsbManager.ACTION_USB_DEVICE_ATTACHED -> {
                    if (device != null && isSupportedDevice(device)) {
                        requestOrOpen(device)
                    }
                }
                UsbManager.ACTION_USB_DEVICE_DETACHED -> {
                    if (device != null && device.deviceId == activeDevice?.deviceId) {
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(usbReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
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

    fun requestOrOpen(device: UsbDevice? = findAttachedDevice()): Boolean {
        val manager = usbManager ?: return false
        val target = device ?: return false
        if (manager.hasPermission(target)) {
            val opened = openDevice(target)
            if (opened) {
                onUsbStateChanged(true, target.productName ?: "RTL-SDR")
            }
            return opened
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
        return false
    }

    override fun open(): Boolean {
        val device = findAttachedDevice() ?: return false
        return if (usbManager?.hasPermission(device) == true) {
            openDevice(device)
        } else {
            requestOrOpen(device)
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

        activeDevice = device
        usbInterface = intf
        bulkInEndpoint = epIn
        connection = conn

        return try {
            initBaseband()
            tunerI2cAddr = detectTunerI2cAddress()
            initR82xxTuner()
            setSampleRateHz(currentSampleRateHz)
            setGainDb(currentGainDb)
            setCenterFrequencyHz(currentCenterFreqHz)
            resetBulkBuffer()
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize RTL2832U over USB", e)
            close()
            false
        }
    }

    @Synchronized
    override fun close() {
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
    }

    override fun setCenterFrequencyHz(freqHz: Long) {
        currentCenterFreqHz = freqHz
        if (!isHardwareConnected) return

        val isHf = freqHz < HF_BOUNDARY_HZ
        if (tunerI2cAddr == R828D_I2C_ADDR) {
            // RTL-SDR Blog V4: R828D + +28.8 MHz HF upconverter + GPIO band switching
            setDirectSampling(false)
            setIfFreq(IF_FREQ_HZ)
            setV4GpioForBand(freqHz)
            val tunedRf = if (isHf) freqHz + RTL_XTAL_HZ else freqHz
            tuneR82xxPll(tunedRf)
        } else {
            // RTL-SDR Blog V3: R820T2 + automatic Q-branch direct sampling < 28.8 MHz
            if (isHf) {
                setDirectSampling(true)
                setIfFreq(0L)
                tuneDirectSamplingNco(freqHz)
            } else {
                setDirectSampling(false)
                setIfFreq(IF_FREQ_HZ)
                tuneR82xxPll(freqHz)
            }
        }
    }

    override fun setSampleRateHz(rateHz: Int) {
        currentSampleRateHz = rateHz.coerceIn(225_001, 3_200_000)
        if (!isHardwareConnected) return
        val rsampRatio = ((RTL_XTAL_HZ shl 22) / currentSampleRateHz.toLong()) and 0x0FFFFFFCL
        val realRate = ((RTL_XTAL_HZ shl 22) / rsampRatio).toInt()
        currentSampleRateHz = realRate

        demodWriteReg(1, 0x9F, ((rsampRatio shr 16) and 0xFFFF).toInt(), 2)
        demodWriteReg(1, 0xA1, (rsampRatio and 0xFFFF).toInt(), 2)
        demodWriteReg(1, 0x01, 0x14, 1)
        demodWriteReg(1, 0x01, 0x10, 1)
        resetBulkBuffer()
    }

    override fun setGainDb(gainDb: Float) {
        currentGainDb = gainDb.coerceIn(0f, 49.6f)
        if (!isHardwareConnected) return
        val snapped = R82XX_GAINS_DB.minByOrNull { kotlin.math.abs(it - currentGainDb) } ?: 28.0f
        val index = R82XX_GAINS_DB.indexOfFirst { it == snapped }.coerceAtLeast(0)
        val lnaIndex = (index / 2).coerceIn(0, 15)
        val mixerIndex = ((index + 1) / 2).coerceIn(0, 15)

        setI2cRepeater(true)
        i2cWriteMasked(tunerI2cAddr, 0x05, 0x00, 0x10)
        i2cWriteMasked(tunerI2cAddr, 0x07, 0x00, 0x10)
        i2cWriteMasked(tunerI2cAddr, 0x05, lnaIndex, 0x0F)
        i2cWriteMasked(tunerI2cAddr, 0x07, mixerIndex, 0x0F)
        i2cWriteMasked(tunerI2cAddr, 0x0C, 0x0B, 0x0F)
        setI2cRepeater(false)
    }

    override fun setDirectSampling(enabled: Boolean) {
        directSamplingActive = enabled
        if (!isHardwareConnected) return
        if (enabled) {
            // Enable Q-branch direct sampling on RTL2832U ADC
            demodWriteReg(0, 0x19, 0x02, 1)
            demodWriteReg(1, 0x15, 0x00, 1)
        } else {
            demodWriteReg(0, 0x19, 0x05, 1)
            demodWriteReg(1, 0x15, 0x01, 1)
        }
    }

    override fun readIqSamples(buffer: ByteArray): Int {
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
        demodWriteReg(1, 0x17, 0x0000, 2)
        demodWriteReg(1, 0x18, 0x0000, 2)
        demodWriteReg(1, 0x19, 0x0000, 2)

        // Load 16-tap RTL2832U FIR lowpass filter coefficients (12-bit packed)
        setFirCoefficients()

        // Enable ADC I & Q paths + zero-IF / spectrum configuration
        demodWriteReg(0, 0x19, 0x05, 1)
        demodWriteReg(1, 0x93, 0xF0, 1)
        demodWriteReg(1, 0x94, 0x0F, 1)
        demodWriteReg(1, 0x11, 0x00, 1)
        demodWriteReg(1, 0x04, 0x00, 1)
        demodWriteReg(0, 0x61, 0x60, 1)
        demodWriteReg(0, 0x06, 0x80, 1)
        demodWriteReg(1, 0xB1, 0x1B, 1)
        demodWriteReg(0, 0x0D, 0x83, 1)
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
        setI2cRepeater(true)
        val r828dProbe = i2cReadReg(R828D_I2C_ADDR, 0x00)
        if (r828dProbe == 0x69) {
            setI2cRepeater(false)
            return R828D_I2C_ADDR
        }
        val r820tProbe = i2cReadReg(R820T_I2C_ADDR, 0x00)
        setI2cRepeater(false)
        return if (r820tProbe == 0x69) R820T_I2C_ADDR else {
            if (preferredVariant == HardwareMode.RTL_SDR_V4) R828D_I2C_ADDR else R820T_I2C_ADDR
        }
    }

    private fun initR82xxTuner() {
        setI2cRepeater(true)
        for (i in R82XX_INIT_REGS.indices) {
            i2cWriteReg(tunerI2cAddr, 0x05 + i, R82XX_INIT_REGS[i])
        }
        // Set standard 3.57 MHz IF filter bandwidth
        i2cWriteMasked(tunerI2cAddr, 0x0A, 0x0B, 0x0F)
        i2cWriteMasked(tunerI2cAddr, 0x0B, 0x6B, 0xFF)
        setI2cRepeater(false)
    }

    private fun setV4GpioForBand(freqHz: Long) {
        val gpoVal = when {
            freqHz < HF_BOUNDARY_HZ -> 0x20 // HF upconverter path active
            freqHz in 87_000_000L..110_000_000L -> 0x10 // Broadcast FM notch
            else -> 0x00
        }
        writeReg(BLOCK_SYS, SYS_GPD, 0x00, 1)
        writeReg(BLOCK_SYS, SYS_GPOE, 0x31, 1)
        writeReg(BLOCK_SYS, SYS_GPO, gpoVal, 1)
    }

    private fun tuneDirectSamplingNco(freqHz: Long) {
        val clamped = freqHz.coerceIn(500_000L, HF_BOUNDARY_HZ)
        val ncoFreq = ((clamped.toDouble() / RTL_XTAL_HZ.toDouble()) * (1L shl 22)).roundToInt()
        demodWriteReg(1, 0x19, (ncoFreq shr 16) and 0x3F, 1)
        demodWriteReg(1, 0x1A, (ncoFreq shr 8) and 0xFF, 1)
        demodWriteReg(1, 0x1B, ncoFreq and 0xFF, 1)
    }

    private fun tuneR82xxPll(rfFreqHz: Long) {
        val loFreqHz = rfFreqHz + IF_FREQ_HZ
        var mixDiv = 2
        var divNum = 0
        while (mixDiv <= 64 && (loFreqHz * mixDiv) < 1_770_000_000L) {
            mixDiv *= 2
            divNum++
        }
        val vcoFreqHz = loFreqHz * mixDiv
        val pllRef = RTL_XTAL_HZ
        val nint = (vcoFreqHz / (2 * pllRef)).toInt()
        val vcoFra = vcoFreqHz - (2L * pllRef * nint)
        val sdm = ((vcoFra shl 16) / (2L * pllRef)).toInt() and 0xFFFF

        val ni = ((nint - 13) / 4).coerceIn(0, 63)
        val si = ((nint - 13) % 4).coerceIn(0, 3)

        setI2cRepeater(true)
        i2cWriteMasked(tunerI2cAddr, 0x10, (divNum shl 5), 0xE0)
        i2cWriteMasked(tunerI2cAddr, 0x12, if (sdm != 0) 0x00 else 0x08, 0x08)
        i2cWriteReg(tunerI2cAddr, 0x14, ni or (si shl 6))
        i2cWriteReg(tunerI2cAddr, 0x15, sdm and 0xFF)
        i2cWriteReg(tunerI2cAddr, 0x16, (sdm shr 8) and 0xFF)
        setI2cRepeater(false)
    }

    private fun resetBulkBuffer() {
        writeReg(BLOCK_USB, USB_EPA_CTL, 0x1002, 2)
        writeReg(BLOCK_USB, USB_EPA_CTL, 0x0002, 2)
    }

    private fun setI2cRepeater(enabled: Boolean) {
        demodWriteReg(1, 0x01, if (enabled) 0x18 else 0x10, 1)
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
    }

    private fun i2cWriteReg(i2cAddr: Int, reg: Int, value: Int) {
        val conn = connection ?: return
        val data = byteArrayOf((reg and 0xFF).toByte(), (value and 0xFF).toByte())
        val index = (BLOCK_IIC shl 8) or 0x10
        conn.controlTransfer(USB_OUT, 0, i2cAddr, index, data, data.size, CTRL_TIMEOUT_MS)
    }

    private fun i2cReadReg(i2cAddr: Int, reg: Int): Int {
        val conn = connection ?: return -1
        val outData = byteArrayOf((reg and 0xFF).toByte())
        val index = (BLOCK_IIC shl 8) or 0x10
        conn.controlTransfer(USB_OUT, 0, i2cAddr, index, outData, 1, CTRL_TIMEOUT_MS)
        val inData = ByteArray(1)
        val read = conn.controlTransfer(USB_IN, 0, i2cAddr, BLOCK_IIC shl 8, inData, 1, CTRL_TIMEOUT_MS)
        return if (read > 0) inData[0].toInt() and 0xFF else -1
    }

    private fun i2cWriteMasked(i2cAddr: Int, reg: Int, value: Int, mask: Int) {
        val existing = i2cReadReg(i2cAddr, reg).let { if (it < 0) 0 else it }
        val updated = (existing and mask.inv()) or (value and mask)
        i2cWriteReg(i2cAddr, reg, updated)
    }
}
