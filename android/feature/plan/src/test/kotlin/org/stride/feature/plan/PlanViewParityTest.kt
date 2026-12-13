package org.stride.feature.plan

import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.Test
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.RaceGoal
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.CapStatus
import org.stride.core.science.plan.DanielsPlanParams
import org.stride.core.science.plan.buildDanielsPlan
import org.stride.core.shared.plan.PlanView
import org.stride.core.shared.plan.PlanViews
import org.stride.core.ui.Format

/**
 * IOS-046: the shared plan screen data the iOS app draws ([PlanViews]) says what Android's plan screen says: the same
 * strip, caps, ladder and lanes as [planVisuals], and every number printed as core:ui's [Format] prints it here.
 */
class PlanViewParityTest {
    private fun plan(distance: RaceDistance, date: String, weeks: Int, vdot: Double): TrainingPlan = buildDanielsPlan(
        DanielsPlanParams(
            goal = RaceGoal(distance = distance, date = date, goalTimeSec = 6_300.0),
            vdot = vdot,
            recentWeeklyKm = 40.0,
            weeks = weeks,
            startDate = "2026-11-09",
            asOf = "2026-11-05T07:00:00Z",
            planId = "parity"
        )
    ).plan

    private val plans = listOf(
        plan(RaceDistance.HALF, "2027-01-31", 12, 45.0),
        plan(RaceDistance.TEN_K, "2027-01-10", 9, 52.3),
        plan(RaceDistance.MARATHON, "2027-04-25", 24, 41.7)
    )

    private fun progress(plan: TrainingPlan): PlanProgress {
        val day = plan.weeks.first().days.first { d -> d.sessions.any { it.type != WorkoutType.REST } }
        val date = assertNotNull(day.date)
        return PlanProgress(
            plan.id,
            "2026-11-20T00:00:00Z",
            listOf(
                PlanProgressEntry(
                    "$date.0",
                    date,
                    0,
                    PlanSessionStatus.COMPLETED,
                    actualDistanceM = 8_123.0,
                    source = PlanProgressSource.MATCHER
                )
            )
        )
    }

    @Test
    fun theSharedViewMatchesAndroidsPlanScreen() {
        for (plan in plans) {
            for (units in UnitSystem.entries) {
                for (today in listOf("2026-11-01", "2026-11-25", "2027-01-20")) {
                    val p = progress(plan)
                    val android = planVisuals(
                        plan,
                        today,
                        units,
                        p.entries.map { e ->
                            org.stride.core.science.plan.StripProgressEntry(e.date, e.status.name.lowercase(), e.actualDistanceM)
                        }
                    )
                    val shared = PlanViews.build(plan, today, units == UnitSystem.IMPERIAL, p)
                    compare(plan, android, shared, units, "${plan.goal.distance} $units $today")
                }
            }
        }
    }

    private fun compare(plan: TrainingPlan, android: PlanVisualState, shared: PlanView, units: UnitSystem, at: String) {
        val km = { v: Double -> Format.distanceWithUnit(v * 1000, units, 1) }
        assertEquals(android.summary, shared.summary, at)
        assertEquals(android.legacy, shared.legacy, at)
        assertEquals(Format.distanceUnit(units), shared.distanceUnit, at)
        assertEquals(Format.paceUnit(units), shared.paceUnit, at)
        assertEquals(plan.goal.goalTimeSec?.let(Format::duration), shared.goalTimeText, at)

        // Season strip.
        val strip = android.strip
        assertEquals(strip.weeks.map { it.weekNumber }, shared.strip.columns.map { it.weekNumber }, at)
        assertEquals(strip.weeks.map { w -> w.qualityLetters.map { it.name } }, shared.strip.columns.map { it.qualityLetters }, at)
        assertEquals(strip.weeks.map { it.plannedKm / strip.maxKm }, shared.strip.columns.map { it.plannedFraction }, at)
        assertEquals(strip.weeks.map { it.completedKm / strip.maxKm }, shared.strip.columns.map { it.completedFraction }, at)
        assertEquals(strip.weeks.map { km(it.plannedKm) }, shared.strip.columns.map { it.plannedText }, at)
        val column = { week: Int -> strip.weeks.indexOfFirst { it.weekNumber == week } }
        assertEquals(
            strip.bands.map { b -> Triple(b.phase.name, column(b.fromWeek), column(b.toWeek)) },
            shared.strip.bands.map { Triple(it.phase, it.from, it.to) },
            at
        )
        assertEquals(strip.todayWeek?.let { t -> strip.weeks.indexOfFirst { it.weekNumber == t } }, shared.strip.todayIndex, at)
        assertEquals(strip.raceWeek?.let { r -> strip.weeks.indexOfFirst { it.weekNumber == r } }, shared.strip.raceIndex, at)

        // Caps of the focus week: the same rows and the same text as CapsCard.
        val caps = assertNotNull(android.focusCaps, at)
        val rows = assertNotNull(shared.caps, at).rows
        assertEquals(caps.caps.weekNumber, shared.caps?.weekNumber, at)
        caps.caps.zones.forEachIndexed { i, z ->
            val row = rows[i]
            assertEquals(z.zone.name, row.letter, at)
            if (z.status == null) {
                assertEquals(km(z.km), row.kmText, at)
                assertEquals(Format.number(z.sharePct, 0), row.shareText, at)
                assertEquals(z.sharePct / 100, row.fraction, at)
            } else {
                assertEquals(km(z.sessionKm ?: 0.0), row.kmText, at)
                assertEquals(km(z.capKm ?: 0.0), row.capKmText, at)
                assertEquals(caps.positions[z.zone]?.sessionPos ?: 0.0, row.fraction, at)
                assertEquals(caps.positions[z.zone]?.capPos, row.capFraction, at)
                assertEquals(z.status?.wire(), row.status, at)
            }
        }
        caps.caps.long?.let { long ->
            val row = rows.last()
            assertEquals(null, row.letter, at)
            assertEquals(km(long.km), row.kmText, at)
            assertEquals(km(long.capKm), row.capKmText, at)
            assertEquals(long.status.wire(), row.status, at)
        }

        // Pace ladder.
        val ladder = assertNotNull(android.ladder, at)
        val sharedLadder = assertNotNull(shared.ladder, at)
        assertEquals(Format.number(ladder.vdot, 1), sharedLadder.vdotText, at)
        assertEquals(
            ladder.lanes.map { listOf(it.zone.name, it.label, it.per400Label) },
            sharedLadder.lanes.map { listOf(it.letter, it.label, it.per400Label) },
            at
        )
        assertEquals(ladder.lanes.map { it.from to it.to }, sharedLadder.lanes.map { it.from to it.to }, at)
        assertEquals(ladder.axis.ticks.map { it.pos to it.label }, sharedLadder.ticks.map { it.pos to it.label }, at)

        // Lanes: every session, and each week's header.
        plan.weeks.forEachIndexed { wi, week ->
            val sw = shared.weeks[wi]
            assertEquals(week.targetDistanceKm?.let(km), sw.distanceText, at)
            assertEquals(week.danielsPhase?.name, sw.danielsPhase, at)
            week.days.forEachIndexed { di, day ->
                day.sessions.forEachIndexed { si, s ->
                    val view = shared.weeks[wi].days[di].sessions[si]
                    if (s.type == WorkoutType.REST) {
                        assertEquals(true, view.rest, at)
                        return@forEachIndexed
                    }
                    val visual = assertNotNull(android.sessions[sessionKey(week.weekNumber, day.day, si)], at)
                    assertEquals(visual.glyph, view.glyph, at)
                    assertEquals(visual.stepsText, view.stepsText, at)
                    assertEquals(visual.paces.map { it.zone.name to it.label }, view.paces.map { it.letter to it.label }, at)
                    assertEquals(visual.quality?.name, view.quality, at)
                    val details = listOfNotNull(
                        s.targetDurationSec?.let { Format.durationShort(it) },
                        s.targetDistanceM?.let { Format.distanceWithUnit(it, units, 1) }
                    ).joinToString(" · ")
                    assertEquals(details.ifEmpty { null }, view.detailsText, at)
                    val date = (s.date ?: day.date)?.take(10)
                    val status = sessionStatus(progress(plan), date, si).name.lowercase()
                    assertEquals(status, view.status, at)
                }
            }
        }
    }

    private fun CapStatus.wire() = name.lowercase()
}
