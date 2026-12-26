package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import org.stride.core.model.Activity
import org.stride.core.model.AthleteProfile
import org.stride.core.model.SportType
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.GapBand
import org.stride.core.science.plan.planSessions
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.metrics.PlanMatcher
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.plan.AdaptPlan
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.plan.AdaptationKind
import org.stride.core.shared.plan.PlanAdapt
import org.stride.core.shared.plan.PlanBuildOutcome
import org.stride.core.shared.plan.PlanBuilder
import org.stride.core.shared.plan.PlanFixtures
import org.stride.core.shared.plan.afterUndo
import org.stride.core.shared.plan.sources

/**
 * Today on the plan the adaptation loop saved after a break, the way the iOS app reads it (`PlanAdaptLoader`, then
 * `TodayLoader`): the saved plan is eased already, so Today, the widget, Siri and the morning report show it as it is.
 */
class TodayAfterBreakTest {
    private val built = assertIs<PlanBuildOutcome.Built>(
        PlanBuilder.build(PlanFixtures.requests.toMap().getValue("10K race with a goal time"), PlanFixtures.context())
    )
    private val plan: TrainingPlan = built.plan
    private val season = DemoDataGenerator.generate(LocalDate.parse(BACK)).activities.map { it.activity }
    private val aRun = season.last { it.sport.isRun }

    private fun on(date: String, sport: SportType, id: Long): Activity = aRun.copy(
        id = id,
        sport = sport,
        startEpochSec = Instant.parse("${date}T08:00:00Z").epochSeconds,
        timeZone = "UTC",
        hasStreams = false
    )

    /** The season up to the break, the break (ridden when [rode]), then a run a day from [BACK] to yesterday, and on [BACK]. */
    private fun activities(rode: Boolean, today: String): List<Activity> {
        val breakDays = (1..BREAK_DAYS).map { DateKeys.addDays(BACK, -it) }.sorted()
        val before = season.filter { it.localDate(TimeZone.UTC) < breakDays.first() }
        val rides = if (rode) breakDays.mapIndexed { i, d -> on(d, SportType.CYCLE, RIDE_ID + i) } else emptyList()
        val since = (0..DateKeys.daysBetween(BACK, today)).map { DateKeys.addDays(BACK, it) }.filter { it == BACK || it < today }
        return before + rides + since.mapIndexed { i, d -> on(d, SportType.RUN, RUN_ID + i) }
    }

    private fun rows(plan: TrainingPlan, rode: Boolean, today: String): AdaptRows {
        val activities = activities(rode, today)
        val matched = PlanMatcher(plan, activities, AthleteProfile(), LocalDate.parse(today), TimeZone.UTC)
            .match(emptyList(), emptyList(), "$today$NOON")
        return AdaptRows(activities = activities, entries = matched.entries, overrides = matched.overrides)
    }

    /** What the loop saves on the first day back running. */
    private fun saved(rode: Boolean): AdaptPlan {
        val sources = rows(plan, rode, BACK).sources(plan, BACK, TimeZone.UTC)
        val d = PlanAdapt.decide(AdaptPlan(plan, built.context), PlanAdapt.inputs(plan, sources, BACK, "$BACK$NOON"), null, BACK)
        assertEquals(AdaptationKind.GAP, d.applied?.kind, "${d.pending}")
        assertEquals(GapBand.RESUME, d.gap.band)
        return assertNotNull(d.next)
    }

    private fun stateOf(stored: AdaptPlan) = Json.encodeToString(AdaptState.serializer(), AdaptState(stored.context, stored.log))

    /** Today's sessions on [today] over [stored], built as `TodayLoader` builds them. */
    private fun todaySessions(
        stored: AdaptPlan,
        rode: Boolean,
        today: String,
        state: String? = stateOf(stored)
    ): List<Pair<String, Double?>> {
        val rows = rows(stored.plan, rode, today)
        val request = TodayRequest(
            activities = rows.activities,
            progress = rows.entries,
            progressOverrides = rows.overrides,
            planState = state,
            today = today,
            now = "$today$NOON",
            zone = "UTC"
        )
        return assertNotNull(TodaySession(request, stored.plan).data.plan).todaySessions.map(::shown)
    }

    private fun shown(s: WorkoutSuggestion) = s.title to s.targetDistanceM

    private fun planned(plan: TrainingPlan, date: String) =
        planSessions(plan).filter { it.date == date && it.session.type != WorkoutType.REST }.map { shown(it.session) }

    /** The days of the return week that are still ahead on [BACK]. */
    private val returnDays = (1..5).map { DateKeys.addDays(BACK, it) }

    @Test
    fun todayEqualsTheSavedPlanAfterABreak() {
        for (rode in listOf(true, false)) {
            val stored = saved(rode)
            assertTrue(returnDays.any { planned(stored.plan, it) != planned(plan, it) }, "the saved plan is eased")
            for (day in returnDays) assertEquals(planned(stored.plan, day), todaySessions(stored, rode, day), "$day, rode: $rode")
        }
    }

    /** Undo restores the plan from before the break, and Today does not ease it again behind the runner's back. */
    @Test
    fun todayEqualsTheRestoredPlanAfterAnUndo() {
        for (rode in listOf(true, false)) {
            val restored = AdaptPlan(plan, built.context, assertNotNull(saved(rode).log).afterUndo())
            for (day in returnDays) assertEquals(planned(plan, day), todaySessions(restored, rode, day), "$day, rode: $rode")
        }
    }

    /** A plan stored without a state (before IOS-047) still shows the easier days of a break. */
    @Test
    fun aBreakNotSavedYetIsStillEased() {
        val eased = returnDays.count { todaySessions(AdaptPlan(plan, built.context), true, it) != planned(plan, it) }
        assertTrue(eased > 0)
    }

    /** A state from a newer build, or a damaged one, never takes Today away: it reads as a plan without a log. */
    @Test
    fun todayWorksWithAStateItCannotRead() {
        val stored = saved(rode = true)
        val newer = stateOf(stored).replace("\"kind\":\"gap\"", "\"kind\":\"from_a_newer_build\"")
        assertTrue("from_a_newer_build" in newer)
        for (day in returnDays) {
            val withoutALog = todaySessions(stored, rode = true, today = day, state = null)
            for (state in listOf(newer, "{", "[]")) {
                assertEquals(withoutALog, todaySessions(stored, rode = true, today = day, state = state), "$day: ${state.take(20)}")
            }
        }
    }

    private companion object {
        /** A Thursday, in the plan's third week. */
        const val BACK = "2026-12-31"
        const val BREAK_DAYS = 5
        const val NOON = "T12:00:00Z"
        const val RIDE_ID = 9_000L
        const val RUN_ID = 9_100L
    }
}
