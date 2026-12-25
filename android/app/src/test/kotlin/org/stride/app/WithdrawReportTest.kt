package org.stride.app

import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.sync.MorningReportNotifier
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.shared.morning.MorningReport

/** A posted morning report may name today's workout: a check-in that rules it out takes the report back. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WithdrawReportTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class Notifier : MorningReportNotifier {
        var cancelled = 0

        override fun canNotify() = true

        override fun notify(report: MorningReport) = Unit

        override fun cancel() {
            cancelled++
        }
    }

    @Test
    fun aCheckInThatHoldsTodayTakesTheReportBack() = runTest {
        val adaptation = DemoDataFixture(this, tmp.root).adaptation
        val notifier = Notifier()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { withdrawReportWhenHeld(adaptation, notifier) }

        fun pain(severity: PainSeverity, note: String? = null) = PainReport(PainArea.KNEE, severity, changesStride = false, note = note)
        adaptation.checkInPain(pain(PainSeverity.NONE))
        adaptation.checkIn(CheckInSymptom.NONE)
        assertEquals(0, notifier.cancelled, "nothing is held")

        adaptation.checkInPain(pain(PainSeverity.MILD))
        assertEquals(1, notifier.cancelled, "pain that eases today")
        adaptation.checkInPain(pain(PainSeverity.SEVERE))
        assertEquals(2, notifier.cancelled, "pain that rests it")
        adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        assertEquals(3, notifier.cancelled, "an illness")
    }
}
