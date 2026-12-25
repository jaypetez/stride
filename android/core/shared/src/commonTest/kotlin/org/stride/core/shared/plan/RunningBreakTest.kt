package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.stride.core.science.model.Activity
import org.stride.core.science.model.ActivitySource
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.LoadMethod
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.SportType
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.GapBand
import org.stride.core.science.plan.neverAddsLoad
import org.stride.core.science.plan.planSessions
import org.stride.core.science.pmc.SportLoad
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.load.runningLoadRows

/** Rides in place of runs (#1102): a break from running for the plan's return rules, which only ever eases the plan. */
class RunningBreakTest {
    private val built = assertIs<PlanBuildOutcome.Built>(
        PlanBuilder.build(PlanFixtures.requests.toMap().getValue("10K race with a goal time"), PlanFixtures.context())
    )
    private val stored = AdaptPlan(built.plan, built.context)
    private val sessions = planSessions(built.plan).filter { it.session.type != WorkoutType.REST }

    /** Back today, four weeks in. */
    private val today = DateKeys.addDays(built.plan.startDate, 28)

    private fun activity(date: String, sport: SportType, metres: Double) = Activity(
        id = "$sport-$date",
        source = ActivitySource.MANUAL,
        sportType = sport,
        name = "",
        startDate = "${date}T07:00:00Z",
        startDateLocal = "${date}T07:00:00",
        distance = metres,
        movingTime = 3600.0,
        elapsedTime = 3600.0
    )

    /** The plan as lived: run as planned, but for the last [missed] days before [today], ridden instead when [rode]. */
    private fun sources(missed: Int, rode: Boolean): AdaptSources {
        val cut = DateKeys.addDays(today, -missed)
        val past = sessions.filter { it.date < today }
        val runs = past.filter { it.date < cut }.map { activity(it.date, SportType.RUN, it.session.targetDistanceM ?: 5000.0) }
        val rides = if (rode) (1..missed).map { activity(DateKeys.addDays(today, -it), SportType.OTHER, 40_000.0) } else emptyList()
        val entries = past.map {
            val ran = it.date < cut
            PlanProgressEntry(
                key = it.key,
                date = it.date,
                index = it.index,
                status = if (ran) PlanSessionStatus.COMPLETED else PlanSessionStatus.MISSED,
                activityId = if (ran) "${SportType.RUN}-${it.date}" else null,
                actualDistanceM = it.session.targetDistanceM.takeIf { ran },
                source = PlanProgressSource.MATCHER
            )
        }
        return AdaptSources(
            profile = AthleteProfile(id = "t", vdot = 45.0, thresholdSpeedMps = 3.6),
            activities = (runs + rides).sortedBy { it.startDate },
            progress = PlanProgress(built.plan.id, today, entries),
            races = emptyList(),
            wellness = emptyList(),
            dailyLoads = emptyList()
        )
    }

    private fun inputs(missed: Int, rode: Boolean) = PlanAdapt.inputs(stored.plan, sources(missed, rode), today, "$today$NOW_TIME")

    @Test
    fun ridesDoNotEndABreakFromRunning() {
        for (missed in listOf(5, 9, 16)) {
            val rode = inputs(missed, rode = true)
            val view = PlanAdapt.view(stored, rode, null, today, "$today$NOW_TIME")
            val rested = PlanAdapt.view(stored, inputs(missed, rode = false), null, today, "$today$NOW_TIME")
            assertTrue(view.gap.days >= missed, "$missed days: ${view.gap}")
            assertEquals(rested.gap, view.gap)
            assertTrue(view.changes.isNotEmpty(), "$missed days ease the plan")
            assertTrue(neverAddsLoad(stored.plan, assertNotNull(view.plan), rode.progress, today), "$missed days add nothing")
            assertEquals(rested.gap, PlanAdapt.decide(stored, rode, null, today).gap)
        }
    }

    @Test
    fun oneOrTwoRidingDaysChangeNothing() {
        val view = PlanAdapt.view(stored, inputs(1, rode = true), null, today, "$today$NOW_TIME")
        assertTrue(view.gap.band == GapBand.NONE || view.gap.days > 2, "${view.gap}")
    }

    private fun load(day: Int, sport: SportType, tss: Double) =
        SportLoad("$sport$day", DateKeys.addDays(today, day), sport, tss, 3600.0, 10_000.0, LoadMethod.HRTSS)

    /** The plan's ramp cap is seeded from the running series: rides raise the total only. */
    @Test
    fun ridesNeverRaiseWhatTheRunningLimitsRead() {
        val runs = (0..20).map { load(-2 * it - 1, SportType.RUN, 50.0) }
        val rides = (0..20).map { load(-2 * it, SportType.OTHER, 90.0) }
        assertEquals(runningLoadRows(runs, today), runningLoadRows(runs + rides, today))
        fun runsOf(rode: Boolean) = inputs(5, rode).runs.filter { it.sportType == "run" }
        assertEquals(runsOf(rode = false), runsOf(rode = true))
    }

    private companion object {
        const val NOW_TIME = "T07:00:00Z"
    }
}
