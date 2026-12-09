package com.example

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.sdr.model.BandPreset
import com.example.sdr.model.OperatingMode
import com.example.sdr.ui.SdrViewModel
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SdrViewModelSpanTest {

    private fun createViewModel(): SdrViewModel {
        val app = ApplicationProvider.getApplicationContext<Application>()
        return SdrViewModel(app)
    }

    @Test
    fun initialSweepSpan_defaultsToNativeRtlSdrBandwidthCenteredOnPreset() {
        val vm = createViewModel()
        val ui = vm.uiState.value
        val expectedHalf = SdrViewModel.SAMPLE_RATE_HZ / 2L
        assertEquals(OperatingMode.SWEEP, ui.operatingMode)
        assertEquals(BandPreset.ISM_433.defaultCenterHz, ui.cursorFreqHz)
        assertEquals(BandPreset.ISM_433.defaultCenterHz - expectedHalf, ui.spanStartHz)
        assertEquals(BandPreset.ISM_433.defaultCenterHz + expectedHalf, ui.spanEndHz)
        assertEquals(SdrViewModel.SAMPLE_RATE_HZ.toLong(), ui.spanEndHz - ui.spanStartHz)
    }

    @Test
    fun selectBandPreset_setsSweepWidthToNativeRtlSdrBandwidthCenteredOnBandDefault() {
        val vm = createViewModel()
        vm.selectBandPreset(BandPreset.UHF_70CM)

        val ui = vm.uiState.value
        assertEquals(BandPreset.UHF_70CM, ui.activeBand)
        assertEquals(446_000_000L, ui.cursorFreqHz)
        assertEquals(444_800_000L, ui.spanStartHz)
        assertEquals(447_200_000L, ui.spanEndHz)
        assertEquals(SdrViewModel.SAMPLE_RATE_HZ.toLong(), vm.spectrumState.value.spanEndHz - vm.spectrumState.value.spanStartHz)
    }

    @Test
    fun setSweepSpanByCenterAndOffsetMhz_updatesRangeAndCentersCursor() {
        val vm = createViewModel()
        vm.setSweepSpanByCenterAndOffsetMhz(centerMhz = 145.5, halfSpanMhz = 3.0)

        val ui = vm.uiState.value
        assertEquals(142_500_000L, ui.spanStartHz)
        assertEquals(148_500_000L, ui.spanEndHz)
        assertEquals(145_500_000L, ui.cursorFreqHz)
        assertEquals(BandPreset.VHF_2M, ui.activeBand)
    }

    @Test
    fun setSweepSpanByStartStopMhz_updatesRangeAndCentersCursor() {
        val vm = createViewModel()
        vm.setSweepSpanByStartStopMhz(startMhz = 442.0, stopMhz = 450.0)

        val ui = vm.uiState.value
        assertEquals(442_000_000L, ui.spanStartHz)
        assertEquals(450_000_000L, ui.spanEndHz)
        assertEquals(446_000_000L, ui.cursorFreqHz)
        assertEquals(BandPreset.UHF_70CM, ui.activeBand)
    }

    @Test
    fun tuneCustomFrequencyMhz_preservesSelectedSweepWidthAroundNewCenter() {
        val vm = createViewModel()
        vm.setSweepSpanByStartStopMhz(startMhz = 98.0, stopMhz = 104.0) // 6.0 MHz width
        vm.tuneCustomFrequencyMhz(145.0)

        val ui = vm.uiState.value
        assertEquals(142_000_000L, ui.spanStartHz)
        assertEquals(148_000_000L, ui.spanEndHz)
        assertEquals(145_000_000L, ui.cursorFreqHz)
    }

    @Test
    fun stepFrequency_preservesNarrowCustomSweepWidthWhenShiftingSpan() {
        val vm = createViewModel()
        vm.setSweepSpanByCenterAndOffsetMhz(centerMhz = 101.0, halfSpanMhz = 0.5) // 1.0 MHz width
        vm.setFrequencyStep(com.example.sdr.model.FrequencyStep.STEP_1_MHZ)
        vm.stepFrequency(+1) // shifts outside 100.5..101.5 MHz -> 102.0 MHz center

        val ui = vm.uiState.value
        assertEquals(102_000_000L, ui.cursorFreqHz)
        assertEquals(1_000_000L, ui.spanEndHz - ui.spanStartHz)
        assertEquals(101_500_000L, ui.spanStartHz)
        assertEquals(102_500_000L, ui.spanEndHz)
    }
}
