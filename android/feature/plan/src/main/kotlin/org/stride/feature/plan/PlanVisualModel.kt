package org.stride.feature.plan

import androidx.compose.runtime.Immutable
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.CapPositions
import org.stride.core.science.plan.PaceLadder
import org.stride.core.science.plan.QualityLetter
import org.stride.core.science.plan.SeasonStrip
import org.stride.core.science.plan.SessionPace
import org.stride.core.science.plan.StripProgressEntry
import org.stride.core.science.plan.VisualZone
import org.stride.core.science.plan.WeekIntensityVsCaps
import org.stride.core.science.plan.WorkoutGlyph
import org.stride.core.science.plan.capPositions
import org.stride.core.science.plan.describeSteps
import org.stride.core.science.plan.longCapPositions
import org.stride.core.science.plan.paceLadder
import org.stride.core.science.plan.planA11ySummary
import org.stride.core.science.plan.qualityLetter
import org.stride.core.science.plan.seasonStrip
import org.stride.core.science.plan.sessionPaces
import org.stride.core.science.plan.weekIntensityVsCaps
import org.stride.core.science.plan.workoutGlyph
import org.stride.core.science.util.DateKeys

/** What one session's lane shows: its glyph, Daniels steps text, pace ranges and quality letter (PLAN-050). */
@Immutable
data class SessionVisual(
    val glyph: WorkoutGlyph?,
    val stepsText: String?,
    val paces: List<SessionPace>,
    val quality: QualityLetter?
)

/** A week's intensity vs caps with the bullet positions for its rows. */
@Immutable
data class CapsVisual(
    val caps: WeekIntensityVsCaps,
    val positions: Map<VisualZone, CapPositions>,
    val longPositions: CapPositions?
)

/**
 * The "Lanes and splits" view of a plan (PLAN-050), mirroring the web plan view (PLAN-043): the accessible summary
 * sentence, the season strip, the pace ladder at the plan's VDOT, the caps of the week to open first, and per session
 * its glyph, steps and paces. Every number comes from core:science (`PlanVisuals.kt`); this only gathers them.
 * Legacy plans (no steps, no Daniels phase) still get a view: no glyphs, no steps text, no ladder, a single pace.
 */
@Immutable
data class PlanVisualState(
    val summary: String,
    val strip: SeasonStrip,
    val ladder: PaceLadder?,
    /** The week to open first: today's, else the first week. */
    val focusWeek: Int?,
    val focusCaps: CapsVisual?,
    /** Every week's caps, by week number. */
    val caps: Map<Int, CapsVisual>,
    /** Keyed by [sessionKey]. */
    val sessions: Map<String, SessionVisual>,
    /** No week carries a Daniels phase (a plan saved by the legacy planner). */
    val legacy: Boolean,
    /** PLAN-064: the plan's VDOT checkpoints, as ticks on the season strip. */
    val checkpoints: List<StripCheckpoint> = emptyList()
)

/** A VDOT checkpoint on the season strip (PLAN-064): its column, week and the VDOT change. */
@Immutable
data class StripCheckpoint(val column: Int, val weekNumber: Int, val from: Double, val to: Double)

/** A session's progress as its day row shows it (PLAN-064): the matcher's (or the athlete's) status, else pending. */
enum class SessionStatus { COMPLETED, PARTIAL, MISSED, SKIPPED, PENDING }

/** The status of the session at [index] on [date] (a plan day's date) in [progress]; pending without an entry. */
fun sessionStatus(progress: PlanProgress?, date: String?, index: Int): SessionStatus {
    if (date == null) return SessionStatus.PENDING
    val entry = progress?.entries?.firstOrNull { it.date == date && it.index == index } ?: return SessionStatus.PENDING
    return when (entry.status) {
        PlanSessionStatus.COMPLETED -> SessionStatus.COMPLETED
        PlanSessionStatus.PARTIAL -> SessionStatus.PARTIAL
        PlanSessionStatus.MISSED -> SessionStatus.MISSED
        PlanSessionStatus.SKIPPED -> SessionStatus.SKIPPED
    }
}

/** The plan's checkpoints placed on [strip]'s columns (the week holding each one's date), oldest first. */
internal fun stripCheckpoints(plan: TrainingPlan, strip: SeasonStrip): List<StripCheckpoint> {
    val start = DateKeys.toDateKey(plan.startDate)
    return plan.checkpoints.orEmpty().sortedBy { it.date }.mapNotNull { cp ->
        val week = Math.floorDiv(DateKeys.daysBetween(start, DateKeys.toDateKey(cp.date)), DAYS_PER_WEEK) + 1
        val column = strip.weeks.indexOfFirst { it.weekNumber == week }
        if (column < 0) null else StripCheckpoint(column, week, cp.from, cp.to)
    }
}

private const val DAYS_PER_WEEK = 7

/** The key of a session in [PlanVisualState.sessions]. */
fun sessionKey(weekNumber: Int, day: Int, index: Int) = "$weekNumber.$day.$index"

internal fun UnitSystem.toUnits(): Units = if (this == UnitSystem.IMPERIAL) Units.IMPERIAL else Units.METRIC

/**
 * Builds the plan view as of [today] (a `YYYY-MM-DD` key). [progress] is the stored plan progress (PLAN-062) as the
 * strip reads it; null shows nothing done.
 */
fun planVisuals(plan: TrainingPlan, today: String, units: UnitSystem, progress: List<StripProgressEntry>? = null): PlanVisualState {
    val u = units.toUnits()
    val strip = seasonStrip(plan, progress, today)
    val focusWeek = strip.todayWeek ?: strip.weeks.firstOrNull()?.weekNumber
    val caps = plan.weeks.associate { week ->
        val c = weekIntensityVsCaps(week)
        week.weekNumber to CapsVisual(c, capPositions(c), c.long?.let(::longCapPositions))
    }
    val sessions = buildMap {
        for (week in plan.weeks) {
            for (day in week.days) {
                day.sessions.forEachIndexed { index, s ->
                    if (s.type == WorkoutType.REST) return@forEachIndexed
                    val steps = s.steps?.takeIf { it.isNotEmpty() }
                    put(
                        sessionKey(week.weekNumber, day.day, index),
                        SessionVisual(
                            glyph = workoutGlyph(steps),
                            stepsText = steps?.let { describeSteps(it, u) },
                            paces = sessionPaces(s, u),
                            quality = qualityLetter(s)
                        )
                    )
                }
            }
        }
    }
    val vdot = plan.weeks.asSequence().flatMap { it.days }.flatMap { it.sessions }.firstNotNullOfOrNull { it.vdot }
    return PlanVisualState(
        summary = planA11ySummary(plan, progress, today, u),
        strip = strip,
        ladder = vdot?.let { paceLadder(it, u) },
        focusWeek = focusWeek,
        focusCaps = caps[focusWeek],
        caps = caps,
        sessions = sessions,
        legacy = plan.weeks.none { it.danielsPhase != null },
        checkpoints = stripCheckpoints(plan, strip)
    )
}
