package org.stride.core.shared.race

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.science.coach.makeSession
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.pacing.PacingStrategy
import org.stride.core.science.plan.PlanHistoryRun
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.remeasureMarathonInfo
import org.stride.core.science.util.DateKeys
import org.stride.core.science.vdot.PredictionAt
import org.stride.core.science.vdot.ResolveVdotInput
import org.stride.core.science.vdot.VdotProfileInput
import org.stride.core.science.vdot.VdotSource
import org.stride.core.science.vdot.resolveCurrentVdot
import org.stride.core.shared.fitness.vdotSources
import org.stride.core.shared.fuel.FuelInputs
import org.stride.core.shared.fuel.FuelScreens
import org.stride.core.shared.fuel.RaceWeekScreens
import org.stride.core.shared.plan.PlanBuildOutcome
import org.stride.core.shared.plan.PlanFixtures
import org.stride.core.shared.today.WarningSign

/** The rules of the race models beyond their goldens: heat only slows, nothing asks for more training, bad input is named. */
class RaceModelsTest {
    private val marathon = RaceFixtures.built(RaceFixtures.MARATHON)

    private fun cockpit(today: String, goalTimeSec: Double? = 12_600.0): RaceCockpit? = RaceCockpits.build(
        RaceCockpitRequest(
            plan = marathon.plan.copy(goal = marathon.plan.goal.copy(goalTimeSec = goalTimeSec)),
            today = today,
            imperial = false,
            predictions = RaceFixtures.predictions(today, "2027-02-28"),
            marathon = marathon.marathon
        )
    )

    private fun ready(r: RaceDayRequest) = assertIs<RaceDayOutcome.Ready>(RaceDays.build(r)).model

    @Test
    fun theMarathonBuilderInfoIsCarriedThroughAndReachesTheScreen() {
        val info = assertNotNull(marathon.marathon)
        assertTrue(info.advisories.isNotEmpty())
        assertEquals(info, remeasureMarathonInfo(info, marathon.plan), "re-measuring the same plan changes nothing")
        // Performance-tier and volume lines may add notes; no builder advisory is dropped.
        val shown = assertNotNull(cockpit("2027-03-14")).advisories
        assertTrue(shown.any { it.id == "after_race" })
        assertEquals(info.readinessWarning != null, shown.any { it.id == "long_run_short" })
        assertEquals(info.goalVdot > info.currentVdot, shown.any { it.id == "goal_ahead" })
        assertNull(RaceFixtures.built("5K race in 9 weeks").marathon)
    }

    /** The race is on 2027-05-30, so its last ten weeks start on Monday 2027-03-22. */
    @Test
    fun theLongRunWarningGoesByTheRunsDoneOnceThoseWeeksAreOver() {
        fun warning(today: String, vararg runs: Pair<String, Double>): String? = assertNotNull(
            RaceCockpits.build(
                RaceCockpitRequest(
                    plan = marathon.plan,
                    today = today,
                    imperial = false,
                    runs = runs.map { (date, m) -> PlanHistoryRun(date, m, "run") },
                    marathon = marathon.marathon
                )
            )
        ).advisories.find { it.id == "long_run_short" }?.text

        assertTrue(warning("2027-03-14").orEmpty().startsWith("The longest run planned for the last 10 weeks before the race is 18.6 km."))
        assertTrue(warning("2027-03-23").orEmpty().startsWith("The longest run still planned before the race is"))
        val raceWeek = "2027-05-25"
        val done = warning(raceWeek, "2027-04-04" to 15_000.0, "2027-03-07" to 32_000.0).orEmpty()
        assertTrue(
            done.startsWith("The longest run Stride has from the 10 weeks before the race is 15 km, and nothing longer is planned."),
            done
        )
        // Without a run on record: what is left of the plan, then on race day nothing at all.
        val left = warning(raceWeek).orEmpty()
        assertTrue(left.startsWith("The longest run still planned before the race is"), left)
        val none = warning("2027-05-30").orEmpty()
        assertTrue(none.startsWith("Stride has no run of yours"), none)
        // Long enough after all, whatever the plan held.
        assertNull(warning(raceWeek, "2027-04-04" to 28_000.0))
        // Late in the build it never asks for more running.
        for (text in listOf(done, left, none)) assertTrue("do not add a long" in text.lowercase(), text)
    }

    private fun page(b: PlanBuildOutcome.Built, today: String, vararg runs: Pair<String, Double>): RaceCockpit = assertNotNull(
        RaceCockpits.build(
            RaceCockpitRequest(
                plan = b.plan,
                today = today,
                imperial = false,
                runs = runs.map { (date, m) -> PlanHistoryRun(date, m, "run") },
                progress = RaceFixtures.progress(b, today),
                marathon = b.marathon
            )
        )
    )

    private fun RaceCockpit.item() = checklist.single { it.id == "long_runs" }

    /** 28 km is under the 30 km the long runs are counted by, but long enough by the warning's own rule. */
    @Test
    fun aRunLongEnoughForTheWarningIsLongEnoughForTheChecklist() {
        val raceWeek = "2027-05-25"
        val old = "2027-03-07" to 32_000.0
        for (runs in listOf(arrayOf("2027-05-02" to 28_000.0), arrayOf("2027-05-02" to 28_000.0, old))) {
            val done = page(marathon, raceWeek, *runs)
            assertFalse(done.advisories.any { it.id == "long_run_short" })
            assertEquals(CockpitStatus.DONE, done.item().status)
            assertTrue(done.item().text.endsWith("Your long runs are done. No need to add more."), done.item().text)
        }

        val today = "2027-03-23"
        val longest = planSessions(marathon.plan).filter { it.date > today && it.session.type != WorkoutType.RACE }
            .maxBy { it.session.targetDistanceM ?: 0.0 }.session
        val plan = marathon.plan.copy(
            weeks = marathon.plan.weeks.map { w ->
                w.copy(
                    days = w.days.map { d ->
                        d.copy(sessions = d.sessions.map { if (it == longest) it.copy(targetDistanceM = 28_000.0) else it })
                    }
                )
            }
        )
        for (runs in listOf(emptyArray<Pair<String, Double>>(), arrayOf(old))) {
            val ahead = page(marathon.copy(plan = plan), today, *runs)
            assertFalse(ahead.advisories.any { it.id == "long_run_short" })
            assertEquals(CockpitStatus.ON_TRACK, ahead.item().status)
            assertTrue(
                ahead.item().text.endsWith("The longest one planned, 28 km, is still to come. No need to add more."),
                ahead.item().text
            )
        }
    }

    /** 32 km eleven weeks out is in the last twelve weeks from today, but not in the last ten before the race. */
    @Test
    fun theChecklistAndTheWarningAgreeOnAnOldLongRun() {
        val old = page(marathon, "2027-05-25", "2027-03-07" to 32_000.0, "2027-04-04" to 15_000.0)
        assertTrue(old.advisories.any { it.id == "long_run_short" })
        assertEquals(CockpitStatus.ATTENTION, old.item().status)
        assertEquals(
            "Longest done in the last 12 weeks: 32 km. That was 10 weeks or more before the race. " +
                "Do not add one now; start the race a little slower.",
            old.item().text
        )

        // The Sunday ten weeks before the race is the last day that does not count.
        val sunday = page(marathon, "2027-05-25", "2027-03-21" to 32_000.0, "2027-04-04" to 15_000.0)
        assertTrue(sunday.advisories.any { it.id == "long_run_short" })
        assertEquals(old.item(), sunday.item())

        // The same with only race week's short runs left, where the warning goes by the plan.
        val planned = page(marathon, "2027-05-25", "2027-03-07" to 32_000.0)
        assertTrue(planned.advisories.any { it.id == "long_run_short" })
        assertEquals(old.item(), planned.item())

        val recent = page(marathon, "2027-05-25", "2027-04-04" to 32_000.0)
        assertFalse(recent.advisories.any { it.id == "long_run_short" })
        assertEquals(CockpitStatus.DONE, recent.item().status)

        // A half marathon has no such warning: a 15 km run eleven weeks out still counts.
        val plan = marathon.plan.copy(goal = marathon.plan.goal.copy(distance = RaceDistance.HALF))
        val half = page(marathon.copy(plan = plan, marathon = null), "2027-05-25", "2027-03-07" to 15_000.0)
        assertTrue(half.advisories.isEmpty())
        assertEquals(CockpitStatus.DONE, half.item().status)
        assertTrue(half.item().text.endsWith("Your long runs are done. No need to add more."), half.item().text)
    }

    /** A plan whose long runs were long enough says nothing about them, until they were not run. */
    @Test
    fun aLongRunThatWasPlannedButNotRunIsNotCounted() {
        val plan = marathon.plan.copy(
            weeks = marathon.plan.weeks.map { w ->
                w.copy(
                    days = w.days.map { d ->
                        d.copy(sessions = d.sessions.map { if (it.type == WorkoutType.LONG) it.copy(targetDistanceM = 28_000.0) else it })
                    }
                )
            }
        )
        fun warns(today: String) = assertNotNull(
            RaceCockpits.build(RaceCockpitRequest(plan, today, imperial = false, marathon = marathon.marathon))
        ).advisories.any { it.id == "long_run_short" }
        assertFalse(warns("2027-03-23"))
        assertTrue(warns("2027-05-29"))
    }

    @Test
    fun thereIsNoCockpitWithoutARaceAhead() {
        val build = RaceFixtures.built("8-week fitness build").plan
        assertNull(RaceCockpits.build(RaceCockpitRequest(build, PlanFixtures.TODAY, false)))
        assertNull(cockpit("2027-05-31"))
        assertEquals("Race day", assertNotNull(cockpit("2027-05-30")).countdownText)
    }

    /** The words follow the engine's confidence: none while it is medium or high, and never a range without them when it is low. */
    @Test
    fun aPredictionOnLittleEvidenceSaysSo() {
        for (days in listOf(5, 40, 80, 118)) {
            val today = DateKeys.addDays("2027-01-10", days)
            for (distance in listOf(RaceDistance.FIVE_K, RaceDistance.TEN_K, RaceDistance.HALF, RaceDistance.MARATHON)) {
                val goal = marathon.plan.goal.copy(distance = distance, goalTimeSec = null)
                val predictions = RaceFixtures.predictions(today, "2027-01-10")
                val shown = RaceCockpits.build(
                    RaceCockpitRequest(marathon.plan.copy(goal = goal), today, imperial = false, predictions = predictions)
                )?.prediction
                val low = predictions.predictions.single { it.distance == distance.wire }.confidenceLevel == "low"
                assertEquals(low, assertNotNull(shown).evidenceText != null, "$distance after $days days")
            }
        }
    }

    @Test
    fun ratingTheGoalSaysSoInWords() {
        assertEquals("unrealistic", cockpit("2027-03-14", 9_000.0)?.goal?.rating)
        assertEquals("realistic", cockpit("2027-03-14", 16_000.0)?.goal?.rating)
        val none = assertNotNull(cockpit("2027-03-14", null))
        assertNull(none.goal.rating)
        assertEquals(CockpitStatus.TO_DO, none.checklist.first { it.id == "goal_time" }.status)
    }

    @Test
    fun aHardTestIsNeverSuggestedOnceTheTaperHasStarted() {
        val taper = assertNotNull(cockpit("2027-03-14")?.taper)
        fun fitness(today: String) =
            RaceCockpits.build(RaceCockpitRequest(marathon.plan, today, false))?.checklist?.find { it.id == "fitness_check" }
        assertEquals(CockpitStatus.TO_DO, fitness("2027-03-14")?.status)
        assertNull(fitness(taper.startDate))
        assertNull(fitness("2027-05-28"))
    }

    @Test
    fun everyStatusHasAWord() {
        for (today in listOf("2026-12-10", "2027-03-14", "2027-05-20", "2027-05-30")) {
            assertNotNull(cockpit(today)).checklist.forEach { assertTrue(it.statusText.isNotBlank() && it.text.isNotBlank(), it.id) }
        }
    }

    @Test
    fun splitsSumToTheTargetAndHeatOnlySlowsThem() {
        for (imperial in listOf(false, true)) {
            for (strategy in PacingStrategy.entries) {
                val cool = ready(RaceDayRequest(marathon.plan.goal, 12_600.0, imperial, strategy))
                assertEquals(12_600.0, cool.splits.sumOf { it.timeSec })
                assertEquals("3:30:00", cool.splits.last().cumulativeText)
                val warmth = ExpectedConditions(24.0, 18.0)
                val warm = ready(RaceDayRequest(marathon.plan.goal, 12_600.0, imperial, strategy, conditions = warmth))
                assertTrue(warm.targetSec > cool.targetSec)
                assertEquals(warm.targetSec, warm.splits.sumOf { it.timeSec })
                assertTrue(warm.notes.any { it.id == "slowed_for_heat" })
            }
        }
    }

    @Test
    fun aTargetFasterThanThePredictionIsFlaggedAndBadInputIsNamed() {
        val at = PredictionAt(13_000.0, 12_700.0, 13_400.0)
        fun flagged(target: Double) =
            ready(RaceDayRequest(marathon.plan.goal, target, false, prediction = at)).notes.any { it.id == "faster_than_predicted" }
        assertTrue(flagged(12_600.0))
        assertFalse(flagged(12_800.0))
        assertIs<RaceDayOutcome.Invalid>(RaceDays.build(RaceDayRequest(marathon.plan.goal, 60.0, false)))
        val tenK = RaceGoal(distance = RaceDistance.TEN_K)
        val hot = ready(RaceDayRequest(tenK, 2700.0, false, conditions = ExpectedConditions(36.0, 30.0)))
        assertTrue(hot.byEffort && hot.splits.isEmpty() && hot.halves == null)
    }

    @Test
    fun heatSlowsOrSwapsASessionAndARacePace() {
        val interval = makeSession(WorkoutType.INTERVAL, 50.0, 3.9)
        val warm = HeatViews.session(interval, ExpectedConditions(24.0, 18.0), false)
        assertFalse(warm.swapped)
        assertTrue(warm.session.targetPaceSecPerKm!! > interval.targetPaceSecPerKm!!)
        val hot = HeatViews.session(interval, ExpectedConditions(36.0, 30.0), false)
        assertTrue(hot.swapped)
        assertEquals(WorkoutType.EASY, hot.session.type)
        assertNull(hot.paceText)
        assertTrue(HeatViews.pace(300.0, ExpectedConditions(24.0, 18.0), false).adjustedPaceSecPerKm!! > 300.0)
        assertNull(HeatViews.pace(300.0, ExpectedConditions(36.0, 30.0), true).adjustedPaceText)
    }

    @Test
    fun timeTrialsAreCheckedAndFeedTheResolver() {
        fun build(e: TimeTrialEntry) = TimeTrials.build(e, "2026-12-10")
        val entry = TimeTrialEntry("2026-12-05", 5000.0, 1200.0)
        val trial = assertIs<TimeTrialOutcome.Valid>(build(entry)).trial
        assertEquals("tt-2026-12-05-5000m-1200s", trial.id)
        listOf(
            entry.copy(date = "2026-12-11"),
            entry.copy(date = "soon"),
            entry.copy(distanceM = 400.0),
            entry.copy(timeSec = Double.NaN),
            entry.copy(conditions = RaceConditions(dewPointC = 10.0)),
            entry.copy(conditions = RaceConditions(tempC = 10.0, dewPointC = 20.0)),
            entry.copy(conditions = RaceConditions(altitudeM = 99_999.0))
        ).forEach { assertIs<TimeTrialOutcome.Invalid>(build(it), it.toString()) }

        val profile = VdotProfileInput(40.0, "2026-01-01")
        val before = resolveCurrentVdot(ResolveVdotInput(asOf = "2026-12-10", profile = profile))
        val after = resolveCurrentVdot(ResolveVdotInput(asOf = "2026-12-10", profile = profile, timeTrials = listOf(trial)))
        assertNull(planVdotFrom(before))
        assertEquals(VdotSource.TIME_TRIAL, planVdotFrom(after)?.source)
        assertTrue(after.vdot!! > before.vdot!!)

        // The race predictions go by it too (#1172).
        fun source(user: VdotUserInputs) =
            vdotSources(emptyList(), AthleteProfile(vdot = 40.0), emptyList(), null, null, "2026-12-10", user = user).predictions.source
        assertEquals("anchor", source(VdotUserInputs())?.kind)
        assertEquals("time_trial" to 5000.0, source(VdotUserInputs(listOf(trial)))?.let { it.kind to it.distanceM })
    }

    @Test
    fun aGoalThatIsTooFastIsOnlyPacedWhenTheRunnerPicksIt() {
        fun pick(chosen: Double?, goal: Double?, tooFast: Boolean, predicted: Double?) =
            RaceTargets.choose(chosen, goal, tooFast, predicted)?.let { it.source to it.sec }
        assertEquals(RaceTargetSource.GOAL to 12_600.0, pick(null, 12_600.0, false, 13_000.0))
        assertEquals(RaceTargetSource.PREDICTION to 15_800.0, pick(null, 12_600.0, true, 15_800.0))
        assertEquals(RaceTargetSource.GOAL to 12_600.0, pick(12_600.0, 12_600.0, true, 15_800.0), "chosen knowingly")
        assertEquals(RaceTargetSource.CHOSEN to 14_000.0, pick(14_000.0, 12_600.0, true, 15_800.0))
        assertEquals(RaceTargetSource.PREDICTION to 13_000.0, pick(null, null, false, 13_000.0))
        assertNull(pick(null, null, false, null))
        val predictions = RaceFixtures.predictions("2027-03-14", "2027-02-28")
        assertTrue(RaceTargets.isTooFast(marathon.plan.goal.copy(goalTimeSec = 9_000.0), predictions))
        assertFalse(RaceTargets.isTooFast(marathon.plan.goal.copy(goalTimeSec = 16_000.0), predictions))
        assertFalse(RaceTargets.isTooFast(marathon.plan.goal.copy(goalTimeSec = null), predictions))
    }

    @Test
    fun raceWeekNamesItsSessionsInPlainWords() {
        val plan = marathon.plan
        val fuel = FuelScreens.build(FuelInputs(today = "2027-05-25", plan = plan))
        val week = assertNotNull(RaceWeekScreens.build("2027-05-25", plan, emptyList(), fuel)).week
        val sessions = RaceWeekScreens.sessions(plan, null, week, "2027-05-25", imperial = false).values.flatten()
        assertEquals(week.days.sumOf { it.sessions.size }, sessions.size)
        assertTrue(sessions.all { it.title.isNotBlank() && it.purpose.isNotBlank() })
        assertTrue(sessions.none { s -> "Q1" in s.title || "Q2" in s.title || "Race-week" in s.title })
        assertEquals("42.2 km", sessions.last().totalsText, "the time to run it in is the pacing page's")
        assertTrue(sessions.none { s -> Regex("\\dm\\b").containsMatchIn(s.totalsText.orEmpty()) }, "minutes never read as metres")
    }

    /** The check-in's signs, then what a race adds: the heat, a collapse and pain. The added lines ask no question about a note. */
    @Test
    fun raceDayNamesMoreThanTheCheckInDoes() {
        val list = RaceStopSigns.list
        assertEquals(WarningSign.list, list.take(WarningSign.entries.size))
        val added = list.drop(WarningSign.entries.size)
        for (word in listOf("very hot", "Confusion", "Collapse", "Severe pain", "changes how you run")) {
            assertTrue(added.any { word in it }, word)
        }
        assertTrue(added.all { WarningSign.namedIn(it).isEmpty() })
    }
}
