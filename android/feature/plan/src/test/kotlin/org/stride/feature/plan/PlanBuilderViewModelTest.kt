package org.stride.feature.plan

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.UnreadablePlanReason
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.database.toEntity
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.RaceGoal
import org.stride.core.model.SportType
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanMethodology
import org.stride.core.science.model.PlanPreferences
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.validatePlan
import org.stride.core.testing.MainDispatcherRule

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanBuilderViewModelTest {
    @get:Rule
    val main = MainDispatcherRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private suspend fun ReceiveTurbine<PlanBuilderUiState>.awaitWhere(predicate: (PlanBuilderUiState) -> Boolean): PlanBuilderUiState {
        var item = awaitItem()
        while (!predicate(item)) item = awaitItem()
        return item
    }

    /** The form's plan passes the guardrails and is the one saved. */
    @Test
    fun createSavesAPlanThatPassedTheGuardrails() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val vm = main.closing(fx.builderViewModel())
        vm.uiState.test {
            val form = awaitItem()
            assertEquals(LocalDate.parse("2026-11-08"), form.earliestRaceDate)
            vm.setDistance(RaceDistance.HALF)
            vm.setRaceDate(LocalDate.parse("2027-02-28"))
            vm.setGoalTime("1:50:00")
            val ready = awaitWhere { it.form.goalTime == "1:50:00" }
            assertEquals(17, ready.weeks, "the hero counts the weeks before the plan is built")
            assertEquals(LocalDate.parse("2026-11-02"), ready.startDate)
            vm.create()
            assertEquals(PlanBuilderEffect.Created(changed = false), vm.effects.first(), "nothing had to change")
            val stored = assertNotNull(fx.plans.stored.first())
            val plan = stored.plan
            assertTrue(validatePlan(plan, stored.context).valid, "every displayed plan passed validatePlan")
            assertEquals(RaceDistance.HALF, plan.goal.distance)
            assertEquals(6_600.0, plan.goal.goalTimeSec)
            assertEquals("2026-11-02", plan.startDate)
            assertEquals(17, plan.weeks.size, "2 Nov through the race week ending 28 Feb")
            assertEquals(PlanMethodology.DANIELS, plan.methodology, "PLAN-049: the Daniels builder made it")
            assertTrue(vm.uiState.value.refusals.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1088: what was changed to keep the plan safe is said, kept with the plan and shown on the Plan tab. */
    @Test
    fun whatWasChangedToKeepThePlanSafeIsKeptWithIt() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.prefs.updateProfile(fx.prefs.current().profile.copy(vdot = 45.0))
        val runs = listOf(2L, 4L, 6L, 9L, 11L, 13L, 16L, 18L, 20L, 23L, 25L, 27L)
            .mapIndexed { i, daysAgo -> run(fx.clock.today().minusDays(daysAgo), if (i % 3 == 2) 14_000.0 else 8_000.0) }
        fx.holder.db.activityDao().upsert(runs.map { it.toEntity(fx.clock.zone()) })
        val vm = main.closing(fx.builderViewModel())
        vm.uiState.test {
            vm.setDistance(RaceDistance.MARATHON)
            vm.setRaceDate(LocalDate.parse("2026-12-27"))
            vm.setRunDays(3)
            vm.create()
            assertEquals(PlanBuilderEffect.Created(changed = true), vm.effects.first())
            cancelAndIgnoreRemainingEvents()
        }
        main.closing(fx.planViewModel()).uiState.test {
            var state = awaitItem()
            while (state.plan == null) state = awaitItem()
            // Cut below the easy runs of its week, a long run is shown as an easy one (#1223).
            val after = Regex("(Long|Easy) run, .*")
            assertTrue(state.safety.any { it.before.orEmpty().startsWith("Long run, ") && after.matches(it.after.orEmpty()) })
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** One easy run on [date], as synced. */
    private fun run(date: LocalDate, distanceM: Double, secPerM: Double = 0.36) = Activity(
        id = date.toEpochDay(),
        name = "Run $date",
        sport = SportType.RUN,
        startEpochSec = date.atTime(7, 0).toEpochSecond(ZoneOffset.UTC),
        timeZone = "UTC",
        durationSec = distanceM * secPerM,
        movingTimeSec = distanceM * secPerM,
        distanceM = distanceM,
        elevationGainM = 10.0,
        avgHr = null,
        maxHr = null,
        avgSpeedMps = 2.8,
        maxSpeedMps = 3.2,
        avgCadenceSpm = 170.0,
        calories = 300.0,
        source = DataSource.GARMIN
    )

    @Test
    fun anUnreadablePlanIsShownAsOneAndItsCopyCanBeSaved() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.plansStore.edit { it[stringPreferencesKey("plan_json")] = "not a plan" }
        val vm = main.closing(fx.builderViewModel())
        vm.uiState.test {
            assertEquals(UnreadablePlanReason.UNDECODABLE, awaitWhere { it.unreadable != null }.unreadable)

            val copy = java.io.File(tmp.root, "copy.json")
            vm.saveUnreadableCopy(android.net.Uri.fromFile(copy))
            assertEquals(PlanBuilderEffect.UnreadableCopySaved(ok = true), vm.effects.first())
            assertEquals("not a plan", copy.readText())

            // #1069: the new plan takes its place only after a yes.
            suspend fun stored() = fx.plansStore.data.first()[stringPreferencesKey("plan_json")]
            vm.setKind(PlanKind.BUILD)
            vm.create()
            awaitWhere { it.confirmReplace }
            assertEquals("not a plan", stored())
            vm.dismissReplace()
            awaitWhere { !it.confirmReplace }
            assertEquals("not a plan", stored(), "cancelled: nothing changed")

            vm.create()
            awaitWhere { it.confirmReplace }
            vm.confirmReplace()
            val built = awaitWhere { it.unreadable == null }
            assertNull(built.unreadable)
            assertFalse(built.confirmReplace)
            assertNotNull(fx.plans.current())
            assertEquals("not a plan", fx.plans.unreadableCopy(), "the old text is still kept")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun badGoalTimeIsAnErrorAndSavesNothing() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = main.closing(fx.builderViewModel())
        vm.uiState.test {
            vm.setGoalTime("fast")
            vm.create()
            awaitWhere { it.error != null }
            assertNull(fx.plans.current())
            vm.setGoalTime("45:00")
            assertNull(awaitWhere { it.form.goalTime == "45:00" && it.error == null }.error, "a change clears the error")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun formIsPrefilledFromTheProfileRaceGoal() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.prefs.updateProfile(fx.prefs.current().profile.copy(raceGoal = RaceGoal(42_195.0, "2027-04-18", 12_600.0)))
        main.closing(fx.builderViewModel()).uiState.test {
            val state = awaitWhere { it.form.distance == RaceDistance.MARATHON }
            assertEquals(LocalDate.parse("2027-04-18"), state.form.raceDate)
            assertEquals("3:30:00", state.form.goalTime)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** The demo's plan form never opens with the runner's own race. */
    @Test
    fun theDemoOpensWithoutTheRunnersRace() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.prefs.updateProfile(
            fx.prefs.current().profile.copy(unitSystem = UnitSystem.IMPERIAL, raceGoal = RaceGoal(42_195.0, "2027-04-18", 12_600.0))
        )
        fx.prefs.setDemoMode(true)
        val vm = main.closing(fx.builderViewModel())
        vm.uiState.test {
            // The units come from the same settings as the race.
            awaitWhere { it.units == UnitSystem.IMPERIAL }
            // Not until idle: the clock waits for midnight again and again.
            main.testDispatcher.scheduler.runCurrent()
            val form = vm.uiState.value.form
            assertEquals(RaceDistance.TEN_K, form.distance)
            assertEquals("", form.goalTime)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** MVP-026: build mode needs no race date, shows the seed and creates a no-race fitness build. */
    @Test
    fun buildModeCreatesASeededFitnessBuild() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val goalBefore = fx.prefs.current().profile.raceGoal
        val vm = main.closing(fx.builderViewModel())
        vm.uiState.test {
            val seeded = awaitWhere { it.seed != null }
            assertEquals(fx.plans.fitnessSeed(), seeded.seed)

            vm.setKind(PlanKind.BUILD)
            vm.setBuildWeeks(2)
            assertEquals(4, awaitWhere { it.form.kind == PlanKind.BUILD && it.form.buildWeeks == 4 }.form.buildWeeks)
            vm.setBuildWeeks(40)
            awaitWhere { it.form.buildWeeks == 16 }
            vm.setBuildWeeks(6)
            awaitWhere { it.form.buildWeeks == 6 }
            vm.setGoalTime("not a time") // ignored in build mode
            vm.create()
            vm.effects.first()
            val plan = assertNotNull(fx.plans.current()).plan
            assertEquals(PlanKind.BUILD, plan.kind)
            assertEquals(6, plan.weeks.size)
            assertEquals("2026-11-02", plan.startDate)
            assertTrue(plan.weeks.flatMap { w -> w.days.flatMap { it.sessions } }.none { it.type == WorkoutType.RACE })
            assertTrue(validatePlan(plan, assertNotNull(fx.plans.stored.first()).context).valid)
            assertNull(vm.uiState.value.error)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(goalBefore, fx.prefs.current().profile.raceGoal, "a build plan leaves the race goal alone")
    }

    /** PLAN-050: run days and the long-run day reach the Daniels builder and are kept on the plan's goal. */
    @Test
    fun runDaysAndLongRunDayShapeThePlan() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val vm = main.closing(fx.builderViewModel())
        vm.uiState.test {
            val form = awaitItem().form
            assertEquals(5, form.runDays, "the builder's default")
            assertEquals(7, form.longRunDay, "Sunday by default")
            vm.setRunDays(9)
            awaitWhere { it.form.runDays == 7 }
            vm.setRunDays(1)
            awaitWhere { it.form.runDays == 3 }
            vm.setRunDays(4)
            vm.setLongRunDay(6)
            awaitWhere { it.form.runDays == 4 && it.form.longRunDay == 6 }
            vm.setRaceDate(LocalDate.parse("2027-02-28"))
            vm.create()
            vm.effects.first()
            val plan = assertNotNull(fx.plans.current()).plan
            assertEquals(PlanPreferences(runDaysPerWeek = 4, longRunDay = 6), plan.goal.preferences)
            val longRuns = plan.weeks.flatMap { w -> w.days.flatMap { d -> d.sessions.filter { it.type == WorkoutType.LONG } } }
            assertTrue(longRuns.isNotEmpty())
            assertTrue(
                longRuns.all { LocalDate.parse(it.date!!).dayOfWeek == DayOfWeek.SATURDAY },
                "every long run is on Saturday: ${longRuns.map { it.date }}"
            )
            val runDays = plan.weeks.dropLast(1).map { w -> w.days.count { d -> d.sessions.any { it.type != WorkoutType.REST } } }
            assertTrue(runDays.all { it <= 4 }, "at most 4 run days a week before race week: $runDays")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun noRecentRunsMeansNoSeed() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = main.closing(fx.builderViewModel())
        vm.uiState.test {
            val state = awaitItem()
            assertNull(state.seed)
            vm.setKind(PlanKind.BUILD)
            assertEquals(PlanKind.BUILD, awaitWhere { it.form.kind == PlanKind.BUILD }.form.kind)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun goalTimeParsing() {
        assertEquals(6_300.0, parseGoalTime("1:45:00"))
        assertEquals(2_730.0, parseGoalTime("45:30"))
        assertEquals(2_700.0, parseGoalTime("45"))
        assertNull(parseGoalTime("1:75:00"))
        assertNull(parseGoalTime("abc"))
        assertNull(parseGoalTime("0:00"))
        assertEquals("1:45:00", formatGoalTime(6_300.0))
        assertEquals(RaceDistance.HALF, raceDistanceFor(21_097.0))
        assertNull(raceDistanceFor(15_000.0))
    }

    /** Four weeks of 70 km up to today, the long run 21 km. */
    private suspend fun DemoDataFixture.readyForLongerLongRuns() {
        val sunday = clock.today()
        val runs = (0L..3L).flatMap { week ->
            listOf(5L to 17_500.0, 3L to 17_500.0, 2L to 14_000.0, 0L to 21_000.0)
                .map { (back, metres) -> run(sunday.minusDays(week * 7 + back), metres, secPerM = 0.28) }
        }
        holder.db.activityDao().upsert(runs.map { it.toEntity(clock.zone()) })
    }

    private suspend fun DemoDataFixture.hasLongerLongRuns() =
        assertNotNull(plans.current()).plan.weeks.any { it.extraLongRun == true }

    /** #1219: a refusal of the form before the last change does not count: the new plan itself decides. */
    @Test
    fun theRefusalOfAnEarlierFormTakesNothingAway() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.readyForLongerLongRuns()
        val vm = main.closing(fx.builderViewModel())
        vm.uiState.test {
            vm.setDistance(RaceDistance.MARATHON)
            vm.setRaceDate(LocalDate.parse("2027-03-07"))
            vm.setExtraLongRuns(true)
            vm.setRunDays(3)
            awaitWhere { it.longRuns?.available == false }
            vm.setRunDays(5)
            vm.create()
            assertFalse(assertIs<PlanBuilderEffect.Created>(vm.effects.first()).withoutLongRuns)
            assertTrue(fx.hasLongerLongRuns())
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1219: while the switch shows a refusal for this form the button adds none, also when they would fit by now. */
    @Test
    fun theButtonAddsNoLongerLongRunsWhileTheSwitchIsOff() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.readyForLongerLongRuns()
        // At this pace 28 km take more than 3 hours.
        fx.prefs.updateProfile(fx.prefs.current().profile.copy(vdot = 30.0))
        val vm = main.closing(fx.builderViewModel())
        vm.uiState.test {
            vm.setDistance(RaceDistance.MARATHON)
            vm.setRaceDate(LocalDate.parse("2027-03-07"))
            vm.setExtraLongRuns(true)
            val refused = assertNotNull(awaitWhere { it.longRuns != null }.longRuns)
            assertFalse(refused.available)
            assertTrue("3 hours" in refused.detail, refused.detail)
            fx.prefs.updateProfile(fx.prefs.current().profile.copy(vdot = 50.0))
            vm.create()
            assertTrue(assertIs<PlanBuilderEffect.Created>(vm.effects.first()).withoutLongRuns)
            assertFalse(fx.hasLongerLongRuns())
            cancelAndIgnoreRemainingEvents()
        }
        // They would fit: a form opened now says so.
        fx.plans.delete()
        val again = main.closing(fx.builderViewModel())
        again.uiState.test {
            again.setDistance(RaceDistance.MARATHON)
            again.setRaceDate(LocalDate.parse("2027-03-07"))
            val now = assertNotNull(awaitWhere { it.longRuns != null }.longRuns)
            assertTrue(now.available, now.detail)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1219: runs that arrive while the form is open are asked about too. */
    @Test
    fun theSwitchFollowsNewRuns() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        val vm = main.closing(fx.builderViewModel())
        vm.uiState.test {
            vm.setDistance(RaceDistance.MARATHON)
            vm.setRaceDate(LocalDate.parse("2027-03-07"))
            assertFalse(assertNotNull(awaitWhere { it.longRuns != null }.longRuns).available, "no runs yet")
            fx.readyForLongerLongRuns()
            awaitWhere { it.longRuns?.available == true }
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** #1219: only a marathon has the switch; it is off, and another race turns it off again. */
    @Test
    fun theSwitchForLongerLongRuns() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.readyForLongerLongRuns()
        val vm = main.closing(fx.builderViewModel())
        vm.uiState.test {
            assertNull(awaitItem().longRuns)
            vm.setDistance(RaceDistance.MARATHON)
            vm.setRaceDate(LocalDate.parse("2027-03-07"))
            val off = assertNotNull(awaitWhere { it.longRuns != null }.longRuns)
            assertTrue(off.available, off.detail)
            assertFalse(off.on)
            vm.setExtraLongRuns(true)
            assertTrue(assertNotNull(awaitWhere { it.form.extraLongRuns }.longRuns).on)
            // Two run days fewer than they need: the switch goes off and says so, and the plan has none.
            vm.setRunDays(3)
            val refused = assertNotNull(awaitWhere { it.longRuns?.available == false }.longRuns)
            assertFalse(refused.on)
            assertTrue("run days" in refused.detail, refused.detail)
            vm.create()
            assertTrue(assertIs<PlanBuilderEffect.Created>(vm.effects.first()).withoutLongRuns)
            assertTrue(assertNotNull(fx.plans.current()).plan.weeks.none { it.extraLongRun == true })
            fx.plans.delete()
            vm.setRunDays(5)
            awaitWhere { it.longRuns?.on == true }
            vm.create()
            assertFalse(assertIs<PlanBuilderEffect.Created>(vm.effects.first()).withoutLongRuns)
            assertTrue(assertNotNull(fx.plans.current()).plan.weeks.any { it.extraLongRun == true })
            vm.setDistance(RaceDistance.HALF)
            assertNull(awaitWhere { it.form.distance == RaceDistance.HALF && !it.form.extraLongRuns }.longRuns)
            cancelAndIgnoreRemainingEvents()
        }
    }

    /** A race of any distance: typed in the display unit, saved in metres on the plan and on the profile's goal. */
    @Test
    fun aRaceOfAnyDistance() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val vm = main.closing(fx.builderViewModel())
        vm.uiState.test {
            vm.setDistance(RaceDistance.CUSTOM)
            vm.setCustomDistance("far")
            vm.create()
            assertEquals(R.string.plan_error_distance_km, awaitWhere { it.error != null }.error?.res)
            vm.setCustomDistance("15")
            vm.create()
            vm.effects.first()
            assertEquals(15_000.0, fx.plans.current()?.plan?.goal?.customDistanceM)
            cancelAndIgnoreRemainingEvents()
        }
    }
}
