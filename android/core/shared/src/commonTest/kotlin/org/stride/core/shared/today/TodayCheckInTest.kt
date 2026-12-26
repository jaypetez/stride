package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.morning.morningReport
import org.stride.core.shared.widget.TodayWidget
import org.stride.core.shared.widget.TodayWidgetKind
import org.stride.core.shared.widget.widget

/** Today, its widget, the Siri answer and the morning report after today's check-in (#1129, #1130). */
class TodayCheckInTest {
    private val paused = "Coaching is paused today. Open Stride to see why."

    /** The kept text after answering [symptom] on [day]. */
    private fun answered(symptom: CheckInSymptom?, day: String = TodayGolden.request().today) =
        symptom?.let { KeptCheckIn.of(null, day).answered(it) }

    private fun session(symptom: CheckInSymptom?) =
        TodaySession(TodayGolden.request().copy(checkIn = answered(symptom)), SyncRecomputeGolden.plan)

    /** As [session], before the demo runner's run today: the illness rules leave a session already run alone. */
    private fun sessionBeforeTheRun(symptom: CheckInSymptom?): TodaySession {
        val request = TodayGolden.request()
        val progress = request.progress.filterNot { it.date == request.today }
        return TodaySession(request.copy(checkIn = answered(symptom), progress = progress), SyncRecomputeGolden.plan)
    }

    private fun workout(type: WorkoutType, minutes: Int?) = WorkoutSuggestion(
        type = type,
        title = "Suggested session",
        description = "",
        rationale = "",
        targetDurationSec = minutes?.let { it * 60.0 }
    )

    @Test
    fun aCardiacStopSuggestsNoWorkoutAnywhere() {
        val stopped = session(CheckInSymptom.CARDIAC)
        val screen = stopped.screen(imperial = false)
        assertNull(screen.nextWorkout)
        val plan = assertNotNull(screen.plan)
        assertTrue(plan.halted)
        assertTrue(plan.sessions.isEmpty() && plan.planned.isEmpty())
        assertTrue(plan.reasons.any { "clinician" in it }, "${plan.reasons}")

        val widget = stopped.widget(imperial = false)
        assertEquals(TodayWidgetKind.HALTED.wire, widget.kind)
        assertTrue(widget.sessions.isEmpty() && widget.planned.isEmpty())
        assertEquals(paused, widget.answer)
        // The snapshot is on the home and lock screen and in a file: it never says what was answered.
        val snapshot = Json.encodeToString(TodayWidget.serializer(), widget).lowercase()
        val symptoms = listOf("symptom", "chest", "pain", "dizz", "faint", "heart", "clinician", "medical", "serious")
        assertEquals(emptyList(), symptoms.filter { it in snapshot })
        assertTrue(stopped.morningReport(imperial = false).body.endsWith(paused))
    }

    @Test
    fun aFeverRestsEverywhere() {
        val ill = sessionBeforeTheRun(CheckInSymptom.SYSTEMIC)
        val screen = ill.screen(imperial = false)
        assertNull(screen.nextWorkout)
        val plan = assertNotNull(screen.plan)
        assertEquals(false, plan.halted)
        assertTrue(plan.sessions.isEmpty())
        assertTrue(plan.planned.isNotEmpty())
        assertEquals(TodayWidgetKind.REST.wire, ill.widget(imperial = false).kind)
        assertTrue(ill.morningReport(imperial = false).body.endsWith("Today: rest day."))
    }

    @Test
    fun aFeverKeepsTheSessionAlreadyRunToday() {
        val ill = session(CheckInSymptom.SYSTEMIC).screen(imperial = false)
        assertNull(ill.nextWorkout)
        assertEquals(session(null).screen(imperial = false).plan?.sessions, ill.plan?.sessions)
    }

    @Test
    fun feelingFineChangesNothing() {
        val none = session(null)
        val fine = session(CheckInSymptom.NONE)
        assertNotNull(none.screen(imperial = false).nextWorkout)
        assertEquals(none.data, fine.data)
        assertEquals(none.widget(imperial = false), fine.widget(imperial = false))
        assertEquals(none.morningReport(imperial = false), fine.morningReport(imperial = false))
    }

    @Test
    fun aStopHoldsWithoutAPlanAndOnLaterDays() {
        val request = TodayGolden.request()
        val weekAgo = DateKeys.addDays(request.today, -7)
        for (plan in listOf(SyncRecomputeGolden.plan, null)) {
            val stopped = TodaySession(request.copy(checkIn = answered(CheckInSymptom.CARDIAC, weekAgo)), plan)
            val screen = stopped.screen(imperial = false)
            assertNull(screen.nextWorkout)
            assertEquals(true, screen.plan?.halted)
            assertEquals(TodayWidgetKind.HALTED.wire, stopped.widget(imperial = false).kind)
            assertTrue(stopped.morningReport(imperial = false).body.endsWith(paused))
        }
    }

    @Test
    fun anAnswerThatCannotBeReadStopsAndAsksAgain() {
        for (text in listOf("", "{}", """{"symptom":"cardiac","answeredOn":"soon","since":"soon"}""")) {
            val lost = TodaySession(TodayGolden.request().copy(checkIn = text), SyncRecomputeGolden.plan)
            val screen = lost.screen(imperial = false)
            assertNull(screen.nextWorkout)
            assertEquals(listOf(CHECK_IN_UNREADABLE), assertNotNull(screen.plan).reasons)
            val widget = Json.encodeToString(TodayWidget.serializer(), lost.widget(imperial = false)).lowercase()
            assertEquals(false, "check-in" in widget)
        }
    }

    @Test
    fun aFeverStillHoldsAfterADayAndAHeadColdDoesNot() {
        val request = TodayGolden.request().let { r -> r.copy(progress = r.progress.filterNot { it.date == r.today }) }
        val yesterday = DateKeys.addDays(request.today, -1)
        val fine = TodaySession(request, SyncRecomputeGolden.plan).data
        val cold = TodaySession(request.copy(checkIn = answered(CheckInSymptom.ABOVE_NECK, yesterday)), SyncRecomputeGolden.plan).data
        assertEquals(fine, cold)
        val fever = TodaySession(request.copy(checkIn = answered(CheckInSymptom.SYSTEMIC, yesterday)), SyncRecomputeGolden.plan).data
        assertNull(fever.nextWorkout)
        assertEquals(emptyList(), fever.plan?.sessions)
    }

    @Test
    fun theIllnessRulesDecideWhichSuggestionStays() {
        val easy = workout(WorkoutType.EASY, 45)
        val rest = workout(WorkoutType.REST, null)
        assertTrue(IllnessKind.NONE.allows(workout(WorkoutType.TEMPO, 60)))
        assertEquals(listOf(false, false), listOf(easy, rest).map(IllnessKind.CARDIAC::allows))
        assertEquals(listOf(false, true), listOf(easy, rest).map(IllnessKind.SYSTEMIC::allows))
        val headCold = IllnessKind.ABOVE_NECK
        assertTrue(listOf(easy, rest, workout(WorkoutType.RECOVERY, 30)).all(headCold::allows))
        val tooMuch = listOf(workout(WorkoutType.EASY, 46), workout(WorkoutType.EASY, null), workout(WorkoutType.TEMPO, 20))
        assertTrue(tooMuch.none(headCold::allows))
    }
}
