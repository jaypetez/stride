package org.stride.core.data

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.MarkResult
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.plan.toEntity
import org.stride.core.data.today.TodaySnapshot
import org.stride.core.database.toEntity
import org.stride.core.model.Activity
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.DataSource
import org.stride.core.model.SportType
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressOverride
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.planSessions
import org.stride.core.shared.today.TodayAnswerKind

/**
 * #1275: what counts as having run the race. The matcher gives a race only a run of its own day (#1280), but also one of 80% of
 * its distance, and earlier versions saved matches with a run of the day before; a hold is lifted only by the race itself. A
 * 5 km race on a Sunday, with nothing planned on the Saturday.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RaceRunDayTest : PainAppCase() {
    private val answers: Map<String, suspend PainApp.() -> Unit> = mapOf(
        "fever" to { adaptation.checkIn(CheckInSymptom.SYSTEMIC) },
        "pain" to { adaptation.checkInPain(pain(PainSeverity.SEVERE)) }
    )

    private val healthy: suspend PainApp.() -> Unit = {}

    /** The next case is a new install. */
    private fun startOver() = tmp.root.listFiles().orEmpty().forEach { it.deleteRecursively() }

    /** The app on the Saturday before the race, or an earlier day, [from], with every earlier session run as planned. */
    private fun raceWeekend(from: LocalDate = SATURDAY, block: suspend TestScope.(PainApp) -> Unit) = test { app ->
        val week = PlanPreferences(runDaysPerWeek = 4, unavailableDays = listOf(SATURDAY.dayOfWeek.value))
        assertIs<PlanResult.Created>(app.env.plans.create(PlanRequest(RaceDistance.FIVE_K, SUNDAY, preferences = week)))
        val saved = app.saved()
        assertTrue(saved.on(SATURDAY).all { it.type == WorkoutType.REST }, "nothing is planned on the Saturday")
        assertEquals(WorkoutType.RACE, saved.on(SUNDAY).single().type)
        app.env.db.activityDao().upsert(planRuns(saved, before = from).map { it.toEntity(ZoneOffset.UTC) })
        app.at(from)
        app.env.progress.refresh()
        block(app)
    }

    private suspend fun PainApp.logRun(day: LocalDate, metres: Double) {
        val seconds = metres * SEC_PER_M
        val run = Activity(
            id = 9_000L,
            name = "Run",
            sport = SportType.RUN,
            startEpochSec = day.atTime(8, 0).toEpochSecond(ZoneOffset.UTC),
            timeZone = "UTC",
            durationSec = seconds,
            movingTimeSec = seconds,
            distanceM = metres,
            elevationGainM = null,
            avgHr = null,
            maxHr = null,
            avgSpeedMps = metres / seconds,
            maxSpeedMps = null,
            avgCadenceSpm = null,
            calories = null,
            source = DataSource.GARMIN
        )
        env.db.activityDao().upsert(listOf(run.toEntity(ZoneOffset.UTC)))
        env.progress.refresh()
        val entry = assertNotNull(env.progress.progress.first()).entries.firstOrNull { it.activityId == "9000" }
        assertEquals("$SUNDAY".takeIf { day == SUNDAY }, entry?.date, "the matcher gives the race a run of its own day only")
    }

    private suspend fun PainApp.raceKey() = planSessions(saved()).single { it.date == "$SUNDAY" }.key

    private suspend fun PainApp.markRace(): MarkResult = env.progress.mark(raceKey(), PlanProgressAction.DONE)

    /** The race done on the Saturday, as earlier versions stored it: by the run of that day, or [marked] by the runner. */
    private suspend fun PainApp.saveOldMatch(marked: Boolean = false) {
        val at = "${SATURDAY}T09:00:00Z"
        val key = raceKey()
        val entry = PlanProgressEntry(
            key = key,
            date = "$SUNDAY",
            index = 0,
            status = PlanSessionStatus.COMPLETED,
            activityId = "9000".takeUnless { marked },
            actualDistanceM = 4_500.0.takeUnless { marked },
            actualDurationSec = 1_350.0.takeUnless { marked },
            matchedAt = at.takeUnless { marked },
            source = if (marked) PlanProgressSource.USER else PlanProgressSource.MATCHER
        )
        val dao = env.db.planProgressDao()
        val plan = saved().id
        val marks = if (marked) listOf(PlanProgressOverride(key, PlanProgressAction.DONE, at).toEntity(plan)) else emptyList()
        dao.replace(plan, dao.entries(plan).filter { it.sessionKey != key } + entry.toEntity(plan), dao.overrides(plan) + marks)
        assertEquals(PlanSessionStatus.COMPLETED, raceStatus())
    }

    /** What the Plan list shows for the race; null while it is still to come. */
    private suspend fun PainApp.raceStatus(): PlanSessionStatus? =
        assertNotNull(env.progress.progress.first()).entries.firstOrNull { it.date == "$SUNDAY" }?.status

    private suspend fun PainApp.finish() = env.recoveries(adaptation).finish(saved(), "$SUNDAY").first()

    private suspend fun PainApp.assertHeld(now: TodaySnapshot, why: String) {
        assertEquals(false, now.raceRun, why)
        assertEquals(true, now.raceHeld("$SUNDAY"), why)
        assertTrue(assertNotNull(now.weekPlan).on(SUNDAY) != saved().on(SUNDAY), "$why: the race keeps its targets")
        assertTrue(assertNotNull(now.shownPlan).on(SUNDAY) != saved().on(SUNDAY), "$why: the race keeps its targets")
        if (now.data.today == "$SUNDAY") assertTrue(now.answer.noRacing, "$why: ${now.answer}")
    }

    private suspend fun PainApp.assertRun(why: String) {
        val now = today()
        assertEquals(true, now.raceRun, why)
        assertEquals(false, now.raceHeld("$SUNDAY"), why)
        assertEquals(TodayAnswerKind.DONE, now.answer.kind, why)
    }

    private suspend fun PainApp.assertStillAhead(why: String) {
        val now = today()
        assertEquals(false, now.raceRun, why)
        assertEquals(false, now.raceHeld("$SUNDAY"), why)
        if (now.data.today == "$SUNDAY") assertEquals(TodayAnswerKind.RACE, now.answer.kind, why)
    }

    /** [before] on the Saturday, seen on that day and the next morning: with each answer the race is held, and it is never run. */
    private fun assertNotTheRace(before: suspend PainApp.() -> Unit) {
        raceWeekend { app ->
            app.before()
            app.assertStillAhead("healthy, Saturday")
            app.at(SUNDAY)
            app.assertStillAhead("healthy, Sunday")
        }
        for ((name, answer) in answers) {
            startOver()
            raceWeekend { app ->
                app.before()
                app.answer()
                app.assertHeld(app.today(), "$name, Saturday")
                app.at(SUNDAY)
                app.assertHeld(app.today(), "$name, Sunday")
            }
        }
    }

    @Test
    fun aRunTheDayBeforeIsNotTheRace() = assertNotTheRace { logRun(SATURDAY, 4_500.0) }

    @Test
    fun aRunTheDayBeforeThatWasSavedAsTheRaceIsNotTheRace() = assertNotTheRace {
        logRun(SATURDAY, 4_500.0)
        saveOldMatch()
    }

    @Test
    fun aRaceMarkedDoneBeforeItsDayIsNotRun() = assertNotTheRace { assertEquals(MarkResult.TooEarly, markRace()) }

    @Test
    fun aRaceSavedAsMarkedDoneBeforeItsDayIsNotRun() = assertNotTheRace { saveOldMatch(marked = true) }

    /** The refusal writes nothing: what the runner said about the race before stays. */
    @Test
    fun anEarlyDoneKeepsTheSavedMark() {
        for (said in listOf(PlanProgressAction.SKIPPED, PlanProgressAction.UNLINK)) {
            startOver()
            raceWeekend { app ->
                assertIs<MarkResult.Marked>(app.env.progress.mark(app.raceKey(), said))
                val dao = app.env.db.planProgressDao()
                val plan = app.saved().id
                val before = dao.entries(plan) to dao.overrides(plan)
                assertEquals(listOf(said.name.lowercase()), before.second.map { it.action })
                assertEquals(MarkResult.TooEarly, app.markRace())
                assertEquals(before, dao.entries(plan) to dao.overrides(plan))
            }
        }
    }

    /** The race page has no finish on race morning, and the next matching puts the Plan list right (#1280). */
    @Test
    fun anOldMatchIsCorrectedAtTheNextMatching() {
        for (marked in listOf(false, true)) {
            startOver()
            raceWeekend { app ->
                app.logRun(SATURDAY, 5_000.0)
                app.saveOldMatch(marked)
                app.at(SUNDAY)
                assertNull(app.finish(), "marked $marked")
                app.env.progress.refresh()
                assertNull(app.raceStatus(), "marked $marked")
                assertEquals(emptyList(), app.env.db.planProgressDao().overrides(app.saved().id))
                app.logRun(SUNDAY, 5_000.0)
                assertEquals(PlanSessionStatus.COMPLETED, app.raceStatus())
                assertNotNull(app.finish(), "the race itself")
            }
        }
    }

    /** Saturday's run reaches the app on Sunday: the match is then as old as the race. */
    @Test
    fun aRunTheDayBeforeThatSyncsLateIsNotTheRace() = raceWeekend { app ->
        app.at(SUNDAY)
        app.logRun(SATURDAY, 4_500.0)
        app.assertStillAhead("healthy")
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        app.assertHeld(app.today(), "fever")
    }

    @Test
    fun aWarmUpOnRaceDayDoesNotEndAHold() {
        for ((name, answer) in answers) {
            startOver()
            raceWeekend { app ->
                app.at(SUNDAY)
                app.answer()
                app.logRun(SUNDAY, 4_000.0)
                app.assertHeld(app.today(), name)
                // The runner's own word on the day still counts.
                assertIs<MarkResult.Marked>(app.markRace())
                app.assertRun("$name, marked done")
            }
        }
    }

    /** The pain is saved in the plan and its answer deleted: then only the plan itself still holds the race. */
    @Test
    fun aWarmUpDoesNotEndAPainDaySavedInThePlan() = raceWeekend(from = THURSDAY) { app ->
        val report = PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false, since = "$THURSDAY")
        app.adaptation.checkInPain(report)
        assertIs<PlanSaveResult.Saved>(app.editing.apply(app.editing.previewPain(report)))
        app.at(SUNDAY)
        app.logRun(SUNDAY, 4_000.0)
        app.assertHeld(app.today(), "saved in the plan")
        assertTrue(app.adaptation.deletePain())
        val now = app.today()
        assertEquals(null, now.hold.pain?.given)
        app.assertHeld(now, "saved in the plan, and the answer deleted")
        app.markRace()
        app.assertRun("marked done")
    }

    @Test
    fun theRaceItselfEndsTheHold() {
        for ((name, answer) in answers + ("healthy" to healthy)) {
            startOver()
            raceWeekend { app ->
                app.at(SUNDAY)
                // A watch that measured a little less still ran the whole race.
                app.logRun(SUNDAY, 4_930.0)
                app.answer()
                app.assertRun(name)
            }
        }
    }

    /** The run is deleted: nothing says any more that the race was run. */
    @Test
    fun aRunThatIsGoneIsNoProof() = raceWeekend { app ->
        app.at(SUNDAY)
        app.logRun(SUNDAY, 5_000.0)
        app.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        app.assertRun("fever")
        app.env.db.openHelper.writableDatabase.execSQL("DELETE FROM activity WHERE id = 9000")
        app.assertHeld(app.today(), "fever, without the run")
    }

    private companion object {
        val SUNDAY: LocalDate = DAY.plusWeeks(12)
        val SATURDAY: LocalDate = SUNDAY.minusDays(1)
        val THURSDAY: LocalDate = SUNDAY.minusDays(3)
        const val SEC_PER_M = 0.3
    }
}
