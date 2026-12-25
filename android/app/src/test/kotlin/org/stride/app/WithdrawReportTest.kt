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
import org.stride.core.data.sync.SyncNews
import org.stride.core.data.sync.SyncNewsNotifier
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.datastore.SyncNotification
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

    /** #1087: the run's may name a session, and the plan's offers to undo a change today no longer follows. */
    @Test
    fun aCheckInThatHoldsTodayTakesTheRunAndPlanNewsBack() = runTest {
        val adaptation = DemoDataFixture(this, tmp.root).adaptation
        val cancelled = mutableListOf<SyncNotification>()
        val notifier = object : SyncNewsNotifier {
            override fun canNotify() = true

            override fun isAppOpen() = true

            override fun notify(news: SyncNews) = Unit

            override fun cancel(kind: SyncNotification) {
                cancelled += kind
            }
        }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { withdrawNewsWhenHeld(adaptation, notifier) }
        adaptation.checkIn(CheckInSymptom.NONE)
        assertEquals(emptyList(), cancelled)
        adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        assertEquals(listOf(SyncNotification.RUN_SYNCED, SyncNotification.PLAN_CHANGED), cancelled)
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
