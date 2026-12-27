package org.stride.feature.settings

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.zones.computeHrZones
import org.stride.core.testing.MainDispatcherRule

/** The zones on Profile and zones are the engine's, from the saved numbers first (RVP-044). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ZonesViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun theZonesFollowTheSavedThresholdHeartRate() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = main.closing(ZonesViewModel(fx.prefs, fx.activities, fx.recomputer, fx.adaptation))
        assertTrue(vm.zones.first { it != null }!!.hr.isEmpty(), "nothing to work from yet")
        fx.prefs.updateProfile(fx.prefs.current().profile.copy(thresholdHr = 170, maxHr = 188))
        assertEquals(computeHrZones(170.0, 188.0), vm.zones.first { it?.hr?.isNotEmpty() == true }!!.hr)
    }

    /** #1227: no pace to run at while a check-in stops training. */
    @Test
    fun aStopIsKnownUntilItEnds() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = main.closing(ZonesViewModel(fx.prefs, fx.activities, fx.recomputer, fx.adaptation))
        assertEquals(false, vm.stopped.first { it != null })
        fx.adaptation.checkIn(CheckInSymptom.CARDIAC)
        assertEquals(true, vm.stopped.first { it == true })
        fx.adaptation.confirmClearedByClinician()
        assertEquals(false, vm.stopped.first { it == false })
    }
}
