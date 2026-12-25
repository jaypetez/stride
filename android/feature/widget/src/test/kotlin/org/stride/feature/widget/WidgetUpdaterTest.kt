package org.stride.feature.widget

import java.time.Duration
import java.time.Instant
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.PlanSaveResult
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.data.testing.InMemoryDataStore
import org.stride.core.data.testing.flakyPreferences
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.CheckInSymptom
import org.stride.core.model.RaceGoal
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.shared.widget.TodayWidgetKind
import org.stride.core.testing.ScreenshotDefaults

/** The widgets' data over the real repositories, and when they are drawn again. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [ScreenshotDefaults.SDK])
class WidgetUpdaterTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeHost(var placed: Boolean = true) : WidgetHost {
        var redraws = 0
        val wakes = mutableListOf<Instant?>()

        override fun isPlaced() = placed

        override suspend fun redraw() {
            redraws++
        }

        override fun wakeAt(at: Instant?) {
            wakes += at
        }
    }

    private inner class Env(scope: TestScope, val host: FakeHost = FakeHost()) {
        // The updater reads in the background while a test switches databases, so the old one closes as late as in the app.
        val data = DemoDataFixture(scope, tmp.root, closeScope = CoroutineScope(Dispatchers.Default))
        val adaptation = data.adaptation

        fun source(prefs: UserPreferences = data.prefs) =
            RoomWidgetSource(data.today, data.holder, prefs, data.clock, data.dispatcher)

        val triggers = WidgetTriggers(data.today)
        val updater = WidgetUpdater(source(), triggers, host, data.clock)

        val today: String get() = data.clock.today().toString()

        /** The demo season as if it were the athlete's own. */
        suspend fun loadAsOwn() {
            data.loadDemo()
            data.prefs.setDemoMode(false)
            data.prefs.completeOnboarding(data.prefs.current().profile, parqFlagged = false)
        }

        suspend fun savePlan(weeks: Int = 10) {
            assertIs<PlanResult.Created>(data.plans.create(PlanRequest(RaceDistance.HALF, data.clock.today().plusWeeks(weeks.toLong()))))
            assertNotNull(data.plans.current())
        }
    }

    private fun test(host: FakeHost = FakeHost(), block: suspend TestScope.(Env) -> Unit) =
        runTest(UnconfinedTestDispatcher()) { block(Env(this, host)) }

    /** Runs the virtual clock on until [check] holds; suspends, so Room's threads and the updater get their turn. */
    private suspend fun TestScope.eventually(message: String, check: () -> Boolean) {
        repeat(500) {
            if (check()) return
            advanceTimeBy(1_000)
            withContext(Dispatchers.Default) { delay(10) }
        }
        assertTrue(check(), message)
    }

    @Test
    fun unreadableSettingsNeverDrawTheSetUpText() = test { env ->
        env.loadAsOwn()
        val (unread, _) = flakyPreferences(InMemoryDataStore(), failures = Int.MAX_VALUE)
        val updater = WidgetUpdater(env.source(unread), env.triggers, env.host, env.data.clock)
        updater.refresh()
        assertNull(updater.current(), "neutral, not the set-up text")
        assertEquals(1, env.host.redraws, "what an earlier process drew is cleared")
        updater.refresh()
        assertNull(updater.current())
        assertEquals(1, env.host.redraws, "once")
    }

    /** The home screen can still show yesterday's session, or one from before a check-in, that an earlier process drew. */
    @Test
    fun aNewProcessThatCannotReadTheDayClearsTheWidgetsOnce() = test { env ->
        env.loadAsOwn()
        env.updater.refresh()
        assertEquals(1, env.host.redraws, "the earlier process")

        var reads = 0
        val updater = WidgetUpdater(
            {
                reads++
                error("no view")
            },
            env.triggers,
            env.host,
            env.data.clock
        )
        updater.start(backgroundScope)
        eventually("cleared") { env.host.redraws == 2 }
        // Glance asks for the text of each widget it draws.
        assertNull(updater.current())
        val before = reads
        env.savePlan()
        eventually("the next change is read") { reads > before }
        updater.refresh()
        assertNull(updater.snapshots.value)
        assertEquals(2, env.host.redraws, "only once")
    }

    @Test
    fun beforeSetupThereIsNothingToRead() = test { env ->
        val snapshot = assertNotNull(env.source().snapshot())
        assertFalse(snapshot.setUp)
        assertNull(snapshot.today)
        assertNull(snapshot.race)
    }

    @Test
    fun withRunsAndNoPlanItSuggestsAndCountsToTheProfilesRace() = test { env ->
        env.loadAsOwn()
        val day = env.data.clock.today().plusDays(30).toString()
        env.data.prefs.updateProfile(env.data.prefs.current().profile.copy(raceGoal = RaceGoal(10_000.0, day)))
        val snapshot = assertNotNull(env.source().snapshot())
        assertTrue(snapshot.kind == TodayWidgetKind.SUGGESTED || snapshot.kind == TodayWidgetKind.REST, "${snapshot.kind}")
        assertEquals(30, snapshot.race?.daysToGo)
        assertEquals("10k", snapshot.race?.distance)
    }

    @Test
    fun aCardiacStopShowsNoWorkoutAfterASync() = test { env ->
        env.loadAsOwn()
        env.savePlan()
        assertEquals(true, env.adaptation.checkIn(CheckInSymptom.CARDIAC)?.halted)
        env.assertHalted(env.source().snapshot(), "after the check-in")
        env.adaptation.afterSync()
        env.assertHalted(env.source().snapshot(), "after a sync")
    }

    private fun Env.assertHalted(snapshot: WidgetSnapshot?, whenever: String) {
        assertEquals(TodayWidgetKind.HALTED, snapshot?.kind, whenever)
        assertTrue(snapshot?.today?.sessions.orEmpty().isEmpty(), "a halted plan must show no workout $whenever")
        assertNull(snapshot?.readiness, whenever)
        assertEquals(true, snapshot?.race?.halted, whenever)
        assertEquals(WidgetLinks.TODAY, WidgetLinks.today(snapshot), whenever)
    }

    @Test
    fun anIllnessShowsNoWorkoutItRulesOutAfterASync() = test { env ->
        env.loadAsOwn()
        env.savePlan()
        env.goToASessionDay()
        assertEquals(TodayWidgetKind.SESSION, env.source().snapshot()?.kind)

        env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        env.assertResting(env.source().snapshot(), "after the check-in")
        env.adaptation.afterSync()
        env.assertResting(env.source().snapshot(), "after a sync")

        env.adaptation.checkIn(CheckInSymptom.NONE)
        env.assertResting(env.source().snapshot(), "feeling fine does not end the recovery days")
        assertTrue(env.adaptation.takeBackCheckIn())
        assertEquals(TodayWidgetKind.SESSION, env.source().snapshot()?.kind, "the answer was a mistake")
    }

    /** The same hard day as a fever's last rest day, its first and last easy day, and the day after it. */
    @Test
    fun aFeversEasyDaysOfferAnEasyRunAndNeverAHardOne() = test { env ->
        env.loadAsOwn()
        env.savePlan()
        val plan = assertNotNull(env.data.plans.current()).plan
        val hard = plan.weeks.flatMap { it.days }.first { d -> d.sessions.any(::isPlannedQuality) }
        val titles = hard.sessions.filter(::isPlannedQuality).map { it.title }
        val noon = Instant.parse("${hard.date}T12:00:00Z")
        for (since in 1L..4L) {
            env.data.clock.instant = noon.minus(Duration.ofDays(since))
            env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
            env.data.clock.instant = noon
            val snapshot = env.source().snapshot()
            val shown = snapshot?.today?.sessions.orEmpty().map { it.title }
            when (since) {
                1L -> env.assertResting(snapshot, "on the last rest day")
                4L -> assertTrue(shown.any { it in titles }, "the day after: $shown")
                else -> assertTrue(shown.any { it.startsWith("Easy") } && shown.none { it in titles }, "$since days on: $shown")
            }
            env.adaptation.deleteCheckIn()
        }
    }

    /** Moves the clock to the plan's first day with a session: on a rest day nothing would have to change. */
    private suspend fun Env.goToASessionDay() {
        val day = assertNotNull(data.plans.current()).plan.weeks.flatMap { it.days }
            .first { d -> d.sessions.any { it.type != WorkoutType.REST } && assertNotNull(d.date) > today }
        data.clock.instant = Instant.parse("${day.date}T09:00:00Z")
    }

    private fun Env.assertResting(snapshot: WidgetSnapshot?, whenever: String) {
        assertEquals(TodayWidgetKind.REST, snapshot?.kind, whenever)
        assertTrue(snapshot?.today?.sessions.orEmpty().isEmpty(), whenever)
        assertNull(snapshot?.readiness, whenever)
    }

    @Test
    fun withoutAPlanAnIllnessDropsTheSuggestionToo() = test { env ->
        env.loadAsOwn()
        env.adaptation.checkIn(CheckInSymptom.SYSTEMIC)
        assertEquals(TodayWidgetKind.EMPTY, env.source().snapshot()?.kind)
        env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        assertEquals(TodayWidgetKind.HALTED, env.source().snapshot()?.kind)
    }

    @Test
    fun aCheckInRedrawsAPlacedWidget() = test { env ->
        env.loadAsOwn()
        env.savePlan()
        env.updater.start(backgroundScope)
        eventually("the first draw") { env.host.redraws > 0 }
        val before = env.host.redraws
        env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        eventually("the stop is drawn") { env.updater.snapshots.value?.kind == TodayWidgetKind.HALTED && env.host.redraws > before }
    }

    /** Room cancels the queries of a database that closes: one read is lost, and the next change is drawn all the same. */
    @Test
    fun aReadThatIsCutOffDoesNotStopTheUpdater() = test { env ->
        env.loadAsOwn()
        var reads = 0
        val source = env.source()
        val updater = WidgetUpdater(
            { if (reads++ == 0) throw CancellationException("the database closed") else source.snapshot() },
            env.triggers,
            env.host,
            env.data.clock
        )
        updater.start(backgroundScope)
        eventually("the first read") { reads > 0 }
        env.savePlan()
        eventually("the next change is drawn") { updater.snapshots.value?.race != null && env.host.redraws > 1 }
    }

    @Test
    fun drawsAgainWhenThePlanChangesAndNotOtherwise() = test { env ->
        env.loadAsOwn()
        env.updater.start(backgroundScope)
        eventually("the first draw") { env.host.redraws > 0 }
        val before = env.host.redraws
        env.updater.refresh()
        assertEquals(before, env.host.redraws, "nothing changed")
        assertNull(env.updater.snapshots.value?.race)

        env.savePlan()
        eventually("the plan's race is drawn") { env.updater.snapshots.value?.race != null }
        eventually("and the widgets with it") { env.host.redraws > before }
    }

    /** RVP-018: "Dynamic colour" in You recolours the widgets that are already placed. */
    @Test
    fun drawsAgainInTheWallpapersColours() = test { env ->
        env.loadAsOwn()
        env.updater.start(backgroundScope)
        eventually("the first draw") { env.host.redraws > 0 }
        assertEquals(false, env.updater.snapshots.value?.dynamicColor)
        val before = env.host.redraws
        env.data.prefs.setDynamicColor(true)
        eventually("the widgets are drawn again") { env.host.redraws > before }
        assertEquals(true, env.updater.snapshots.value?.dynamicColor)
    }

    @Test
    fun withNoWidgetPlacedNothingIsRead() = test(FakeHost(placed = false)) { env ->
        env.loadAsOwn()
        env.updater.start(backgroundScope)
        env.adaptation.checkIn(CheckInSymptom.CARDIAC)
        advanceTimeBy(5_000)
        env.updater.onDayChanged()
        assertEquals(0, env.host.redraws)
        assertNull(env.updater.snapshots.value)
    }

    @Test
    fun midnightReadsTheNewDayAndWaitsForTheNext() = test { env ->
        env.loadAsOwn()
        assertEquals(env.today, env.updater.current()?.date)
        env.data.clock.instant = Instant.parse("2026-11-02T00:00:05Z")
        env.updater.onDayChanged()
        assertEquals("2026-11-02", env.updater.snapshots.first()?.date)
        assertEquals(1, env.host.redraws)
        assertEquals(Instant.parse("2026-11-03T00:00:05Z"), env.host.wakes.last())
    }

    @Test
    fun aStaleSnapshotIsNeverDrawnAsToday() = test { env ->
        env.loadAsOwn()
        env.updater.current()
        env.data.clock.instant = Instant.parse("2026-11-02T06:00:00Z")
        assertEquals("2026-11-02", env.updater.current()?.date)
    }

    @Test
    fun aDayThatCannotBeReadDoesNotKeepTheOldOne() = test { env ->
        env.loadAsOwn()
        val source = env.source()
        var broken = false
        val updater = WidgetUpdater({ if (broken) error("no view") else source.snapshot() }, env.triggers, env.host, env.data.clock)
        updater.refresh()
        val first = assertNotNull(updater.snapshots.value)
        broken = true
        updater.refresh()
        assertEquals(first, updater.snapshots.value, "today's text stays")
        assertEquals(1, env.host.redraws)

        env.data.clock.instant = Instant.parse("2026-11-02T00:00:05Z")
        updater.onDayChanged()
        assertNull(updater.snapshots.value, "yesterday's does not")
        assertEquals(2, env.host.redraws)
        assertNull(updater.current())
    }

    /** The text may offer a run that the answer rules out, so it goes; without a new answer it stays. */
    @Test
    fun anAnswerSinceItWasDrawnEndsTheTextWhenTheDayCannotBeRead() = test { env ->
        env.loadAsOwn()
        env.savePlan()
        val source = env.source()
        var broken = false
        val updater = WidgetUpdater({ if (broken) error("no view") else source.snapshot() }, env.triggers, env.host, env.data.clock)
        val answers = listOf<suspend () -> Unit>(
            { env.adaptation.checkIn(CheckInSymptom.SYSTEMIC) },
            { env.adaptation.checkInPain(pain(PainSeverity.SEVERE)) }
        )
        for ((i, answer) in answers.withIndex()) {
            broken = false
            updater.refresh()
            val drawn = assertNotNull(updater.snapshots.value)
            broken = true
            updater.refresh()
            assertEquals(drawn, updater.snapshots.value, "answer $i: nothing new was answered")
            val redraws = env.host.redraws
            answer()
            updater.refresh()
            assertNull(updater.snapshots.value, "answer $i")
            assertEquals(redraws + 1, env.host.redraws, "answer $i")
        }
    }

    @Test
    fun removingTheLastWidgetCancelsTheAlarm() = test { env ->
        env.updater.onPlacementChanged()
        assertNotNull(env.host.wakes.last())
        env.host.placed = false
        env.updater.onPlacementChanged()
        assertNull(env.host.wakes.last())
    }

    @Test
    fun noCheckInPutsASymptomOnTheHomeScreen() = test { env ->
        env.loadAsOwn()
        env.savePlan()
        env.goToASessionDay()
        for (symptom in listOf(CheckInSymptom.CARDIAC, CheckInSymptom.SYSTEMIC, CheckInSymptom.ABOVE_NECK)) {
            env.adaptation.checkIn(symptom)
            val snapshot = assertNotNull(env.source().snapshot())
            // Everything the widgets draw or speak; the note is never read (WidgetContentTest).
            val texts = snapshot.copy(today = snapshot.today?.copy(note = null)).toString()
            assertFalse(SYMPTOM_WORDS.containsMatchIn(texts), "$symptom: $texts")
        }
    }

    private fun pain(severity: PainSeverity, stride: Boolean = false, note: String? = null) =
        PainReport(PainArea.KNEE, severity, changesStride = stride, note = note)

    /** Moves the clock to the plan's first hard day and gives its hard session's title. */
    private suspend fun Env.goToAHardDay(): String {
        val day = assertNotNull(data.plans.current()).plan.weeks.flatMap { it.days }.first { it.sessions.any(::isPlannedQuality) }
        data.clock.instant = Instant.parse("${day.date}T09:00:00Z")
        return day.sessions.first(::isPlannedQuality).title
    }

    private fun WidgetSnapshot?.assertFollows(kind: TodayWidgetKind, hard: String, case: String) {
        assertEquals(kind, this?.kind, case)
        val sessions = this?.today?.sessions.orEmpty()
        assertTrue(sessions.none { it.title == hard }, "$case: $sessions")
        if (kind == TodayWidgetKind.SESSION) assertTrue(sessions.all { it.title.startsWith("Easy") }, "$case: $sessions")
        assertFalse(SYMPTOM_WORDS.containsMatchIn(toString()), "$case: $this")
    }

    /** With the plan's race and with the profile's alone. */
    @Test
    fun aHeldRaceDayShowsNoGoal() = test { env ->
        env.loadAsOwn()
        val day = env.data.clock.today().plusWeeks(10)
        val own = RaceGoal(21_097.5, day.toString(), 6_300.0)
        env.data.prefs.updateProfile(env.data.prefs.current().profile.copy(raceGoal = own))
        val wanted = PlanRequest(RaceDistance.HALF, day, goalTimeSec = 6_300.0)
        for (planned in listOf(true, false)) {
            if (planned) assertIs<PlanResult.Created>(env.data.plans.create(wanted)) else env.data.plans.delete()
            env.data.clock.instant = Instant.parse("${day}T09:00:00Z")
            val before = assertNotNull(env.source().snapshot()?.race)
            assertEquals(Triple(planned, false, "1:45:00"), Triple(before.fromPlan, before.held, before.goalTimeText))
            val answers: List<suspend () -> Unit> = listOf(
                { env.adaptation.checkIn(CheckInSymptom.ABOVE_NECK) },
                { env.data.today.checkInPain(pain(PainSeverity.MILD)) }
            )
            for ((i, answer) in answers.withIndex()) {
                answer()
                val race = assertNotNull(env.source().snapshot()?.race)
                assertEquals(true to 0, race.held to race.daysToGo, "answer $i, planned $planned")
                assertNull(race.goalTimeText, "answer $i, planned $planned")
                env.data.today.deleteAnswers()
            }
        }
    }

    @Test
    fun painTakesTheHardSessionOffTheWidgetAtOnce() = test { env ->
        env.loadAsOwn()
        env.savePlan()
        val hard = env.goToAHardDay()
        assertTrue(env.source().snapshot()?.today?.sessions.orEmpty().any { it.title == hard })
        val cases = listOf(
            Triple("severe", pain(PainSeverity.SEVERE), TodayWidgetKind.REST),
            Triple("changes the stride", pain(PainSeverity.MILD, stride = true), TodayWidgetKind.REST),
            Triple("moderate", pain(PainSeverity.MODERATE), TodayWidgetKind.REST),
            Triple("mild", pain(PainSeverity.MILD), TodayWidgetKind.SESSION),
            Triple("red flag", pain(PainSeverity.MILD, note = "chest pain when I run"), TodayWidgetKind.HALTED)
        )
        for ((case, report, kind) in cases) {
            env.data.today.checkInPain(report)
            env.source().snapshot().assertFollows(kind, hard, case)
        }
    }

    @Test
    fun aPlacedWidgetFollowsEveryPainAnswerTheSavedPlanAndTheDemo() = test { env ->
        env.loadAsOwn()
        env.savePlan()
        val hard = env.goToAHardDay()
        env.updater.start(backgroundScope)
        fun shown() = env.updater.snapshots.value?.today?.sessions.orEmpty().map { it.title }
        eventually("the hard session is drawn") { hard in shown() && env.host.redraws > 0 }

        env.data.today.checkInPain(pain(PainSeverity.MILD))
        eventually("a new answer") { shown().any { it.startsWith("Easy") } && hard !in shown() }
        val draft = env.data.today.checkInPain(pain(PainSeverity.SEVERE))
        eventually("a worse one") { env.updater.snapshots.value?.kind == TodayWidgetKind.REST }
        env.data.today.checkInPain(pain(PainSeverity.NONE))
        eventually("no pain after all") { hard in shown() }

        env.data.today.checkInPain(pain(PainSeverity.SEVERE))
        assertIs<PlanSaveResult.Saved>(env.data.today.applyPain(draft))
        eventually("the eased plan is saved") { env.updater.snapshots.value?.kind == TodayWidgetKind.REST }

        // The demo athlete has no pain, and the runner's own answer is there again afterwards.
        val before = env.host.redraws
        env.data.holder.switchTo(true)
        env.data.prefs.setDemoMode(true)
        eventually("the demo's own day") { env.updater.snapshots.value?.demo == true && env.host.redraws > before }
        env.data.holder.switchTo(false)
        env.data.prefs.setDemoMode(false)
        eventually("the runner's own day") {
            env.updater.snapshots.value?.let { !it.demo && it.kind == TodayWidgetKind.REST } == true
        }
    }

    private companion object {
        val SYMPTOM_WORDS = Regex(
            "\\b(chest|pain|knee|injur\\w*|sore|dizz\\w*|faint\\w*|palpitation\\w*|heart|" +
                "fever|cold|ill|illness|sick|symptom\\w*|clinician|doctor)\\b",
            RegexOption.IGNORE_CASE
        )
    }
}
