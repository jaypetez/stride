package org.stride.core.shared.plan

import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlinx.serialization.Serializable
import org.stride.core.science.model.PlanKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RaceDistance
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.CapStatus
import org.stride.core.science.plan.SeasonStrip
import org.stride.core.science.plan.StripProgressEntry
import org.stride.core.science.plan.WeekIntensityVsCaps
import org.stride.core.science.plan.WorkoutGlyph
import org.stride.core.science.plan.asShown
import org.stride.core.science.plan.capPositions
import org.stride.core.science.plan.describeSteps
import org.stride.core.science.plan.longCapPositions
import org.stride.core.science.plan.paceLadder
import org.stride.core.science.plan.planA11ySummary
import org.stride.core.science.plan.qualityLetter
import org.stride.core.science.plan.seasonStrip
import org.stride.core.science.plan.sessionKey
import org.stride.core.science.plan.sessionPaces
import org.stride.core.science.plan.weekIntensityVsCaps
import org.stride.core.science.plan.workoutGlyph
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.formatFixed

/*
 * The "Lanes and splits" plan screen as data (IOS-046): Android's `planVisuals` (feature/plan PlanVisualModel.kt,
 * PLAN-050) plus every number the screen prints, already formatted as Android's core:ui `Format` prints it. The iOS
 * screen draws and words it and computes nothing; `PlanViewParityTest` (feature:plan) holds it to Android's view.
 * Dates stay YYYY-MM-DD keys: each app prints them in the phone's locale.
 */

/** The whole plan screen for one plan as of a day. */
@Serializable
data class PlanView(
    /** The computed sentence that names the view (core's planA11ySummary), e.g. "Week 3 of 12, phase I, ...". */
    val summary: String,
    /** A build plan (MVP-026): no race. */
    val isBuild: Boolean,
    val weekCount: Int,
    /** The goal's distance as its wire name ("5k", "10k", "half", "marathon", "custom"). */
    val distance: String,
    /** A custom race's distance, "15.0 km". */
    val customDistanceText: String?,
    /** The race date, YYYY-MM-DD. */
    val raceDate: String?,
    /** The goal time, "1:45:00". */
    val goalTimeText: String?,
    val startDate: String,
    val endDate: String?,
    /** The builder's own summary of the plan. */
    val planSummary: String?,
    /** No week carries a Daniels phase (a plan saved by the legacy planner). */
    val legacy: Boolean,
    /** "km" or "mi". */
    val distanceUnit: String,
    /** "/km" or "/mi". */
    val paceUnit: String,
    val strip: PlanStripView,
    /** Intensity vs caps of the week to open first (today's, else the first). */
    val caps: PlanCapsView?,
    /** The pace ladder at the plan's VDOT; null on a legacy plan. */
    val ladder: PlanLadderView?,
    val weeks: List<PlanWeekView>,
    /** Index into [weeks] of the week holding today. */
    val currentWeekIndex: Int?
)

/** The season strip: one column per week over the Daniels phase bands. */
@Serializable
data class PlanStripView(
    val columns: List<StripColumnView>,
    val bands: List<StripBandView>,
    val todayIndex: Int?,
    val raceIndex: Int?,
    val checkpoints: List<StripCheckpointView>
)

/** One week of the strip: its planned and completed distance as fractions of the strip's top, and quality letters. */
@Serializable
data class StripColumnView(
    val weekNumber: Int,
    val plannedFraction: Double,
    val completedFraction: Double,
    /** "M", "T", "I", "R", one per quality session. */
    val qualityLetters: List<String>,
    /** The planned and completed distance, "52.0 km" and "12.3 km". */
    val plannedText: String,
    val completedText: String
)

/** A run of weeks in one Daniels phase ("I".."IV"), as column indices. */
@Serializable
data class StripBandView(val phase: String, val from: Int, val to: Int)

/** A VDOT checkpoint (PLAN-064): its column, its week and the change, "48.0" to "49.0". */
@Serializable
data class StripCheckpointView(val column: Int, val weekNumber: Int, val fromText: String, val toText: String)

/** Intensity vs caps for one week: easy share, each quality zone's longest session against its cap, the long run. */
@Serializable
data class PlanCapsView(val weekNumber: Int, val rows: List<CapsRowView>)

/**
 * One caps row. The easy row ([easy]) shows its distance and share of the week; every other row its binding session
 * against its cap with a [status] ("under", "at", "over"). [letter] is the zone's letter, null for the long run.
 */
@Serializable
data class CapsRowView(
    val letter: String?,
    val zoneIndex: Int?,
    val easy: Boolean,
    /** 0..1: the bar. */
    val fraction: Double,
    /** 0..1: the cap tick, when there is one. */
    val capFraction: Double?,
    /** "34.8 km" (easy distance or the session). */
    val kmText: String,
    /** "13.0 km": the cap. */
    val capKmText: String?,
    /** "80": the easy share of the week, in percent. */
    val shareText: String?,
    val status: String?
)

/** The pace ladder: five lanes E..R on one axis, slow to fast. */
@Serializable
data class PlanLadderView(
    /** "50.0". */
    val vdotText: String,
    val unit: String,
    val per400Unit: String,
    val lanes: List<LadderLaneView>,
    val ticks: List<LadderTickView>
)

/** One ladder lane: its span on the axis (0 slow .. 1 fast) and its labels per unit and per 400 m. */
@Serializable
data class LadderLaneView(
    val letter: String,
    val zoneIndex: Int,
    val from: Double,
    val to: Double,
    val label: String,
    val per400Label: String
)

@Serializable
data class LadderTickView(val pos: Double, val label: String)

/** One week of the agenda. */
@Serializable
data class PlanWeekView(
    val weekNumber: Int,
    /** The mesocycle phase wire name ("base", "build", "peak", "taper", "recovery"). */
    val phase: String,
    /** The Daniels phase, "I".."IV"; null on legacy plans and marathon 2Q weeks. */
    val danielsPhase: String?,
    /** "52.0 km". */
    val distanceText: String?,
    /** "320": a legacy week's TSS. */
    val tssText: String?,
    val isCurrent: Boolean,
    val isRaceWeek: Boolean,
    val days: List<PlanDayView>
)

/** One day of the agenda (day 1 = Monday). */
@Serializable
data class PlanDayView(val day: Int, val date: String?, val isToday: Boolean, val sessions: List<PlanSessionView>)

/** One session: a rest, or a run with its glyph, quality letter, totals, steps and pace ranges. */
@Serializable
data class PlanSessionView(
    val index: Int,
    val rest: Boolean,
    val title: String,
    /** "45m · 8.0 km". */
    val detailsText: String?,
    /** The Daniels steps in words. */
    val stepsText: String?,
    val paces: List<SessionPaceView>,
    val glyph: WorkoutGlyph?,
    val quality: String?,
    val qualityZoneIndex: Int?,
    /** "completed", "partial", "missed", "skipped" or "pending" (PLAN-064). */
    val status: String,
    /** `<date>.<index>`, the plan-progress key, when the session has a date. */
    val progressKey: String?
)

/** A session's pace range in one zone, "5:43–5:04". */
@Serializable
data class SessionPaceView(val letter: String, val zoneIndex: Int, val label: String)

/** Builds the plan screen's data. */
object PlanViews {
    private const val METRES_PER_KM = 1_000.0
    private const val METRES_PER_MILE = 1_609.344
    private const val SECONDS_PER_MINUTE = 60
    private const val SECONDS_PER_HOUR = 3_600
    private const val MINUTES_PER_HOUR = 60
    private const val PERCENT = 100.0
    private const val DAYS_PER_WEEK = 7

    /**
     * The plan screen as of [today] (YYYY-MM-DD) in [imperial] or metric units. [progress] is the stored plan progress
     * (PLAN-062): it fills the strip's completed distance and each session's status; null shows nothing done.
     */
    fun build(stored: TrainingPlan, today: String, imperial: Boolean, progress: PlanProgress? = null): PlanView {
        val plan = stored.asShown(progress)
        val units = if (imperial) Units.IMPERIAL else Units.METRIC
        val entries = progress?.takeIf { it.planId == plan.id }?.entries
        val stripEntries = entries?.map { StripProgressEntry(it.date, it.status.name.lowercase(), it.actualDistanceM) }
        val strip = seasonStrip(plan, stripEntries, today)
        val focusWeek = strip.todayWeek ?: strip.weeks.firstOrNull()?.weekNumber
        val focus = plan.weeks.firstOrNull { it.weekNumber == focusWeek }
        val vdot = plan.weeks.asSequence().flatMap { it.days }.flatMap { it.sessions }.firstNotNullOfOrNull { it.vdot }
        val raceWeek = strip.raceWeek
        val current = plan.weeks.indexOfFirst { w -> w.days.any { it.date == today } }.takeIf { it >= 0 }
        val goal = plan.goal
        return PlanView(
            summary = planA11ySummary(plan, stripEntries, today, units),
            isBuild = plan.kind == PlanKind.BUILD,
            weekCount = plan.weeks.size,
            distance = goal.distance.wire,
            customDistanceText = goal.customDistanceM?.takeIf { goal.distance == RaceDistance.CUSTOM }
                ?.let { distanceWithUnit(it, imperial, 1) },
            raceDate = goal.date,
            goalTimeText = goal.goalTimeSec?.let(::duration),
            startDate = plan.startDate,
            endDate = plan.endDate,
            planSummary = plan.summary,
            legacy = plan.weeks.none { it.danielsPhase != null },
            distanceUnit = if (imperial) "mi" else "km",
            paceUnit = if (imperial) "/mi" else "/km",
            strip = stripView(plan, strip, imperial),
            caps = focus?.let { caps(it, imperial) },
            ladder = vdot?.let { ladderView(it, units) },
            weeks = plan.weeks.mapIndexed { index, week ->
                PlanWeekView(
                    weekNumber = week.weekNumber,
                    phase = week.phase.name.lowercase(),
                    danielsPhase = week.danielsPhase?.name,
                    distanceText = week.targetDistanceKm?.let { distanceWithUnit(it * METRES_PER_KM, imperial, 1) },
                    tssText = week.targetTss?.takeIf { week.danielsPhase == null }?.let { formatFixed(it, 0) },
                    isCurrent = index == current,
                    isRaceWeek = week.weekNumber == raceWeek,
                    days = week.days.map { day ->
                        PlanDayView(
                            day = day.day,
                            date = day.date,
                            isToday = day.date == today,
                            sessions = day.sessions.mapIndexed { i, s ->
                                val date = (s.date ?: day.date)?.let(DateKeys::toDateKey)
                                sessionView(s, i, units, imperial, statusOf(entries, date, i), date?.let { sessionKey(it, i) })
                            }
                        )
                    }
                )
            },
            currentWeekIndex = current
        )
    }

    private fun statusOf(entries: List<PlanProgressEntry>?, date: String?, index: Int): String {
        val entry = date?.let { d -> entries?.firstOrNull { it.date == d && it.index == index } }
        if (entry == null || entry.unmarked) return "pending"
        return when (entry.status) {
            PlanSessionStatus.COMPLETED -> "completed"
            PlanSessionStatus.PARTIAL -> "partial"
            PlanSessionStatus.MISSED -> "missed"
            PlanSessionStatus.SKIPPED -> "skipped"
        }
    }

    /**
     * One session as the plan screen shows it, with no status ("pending") and no progress key: the Today widget and the
     * Siri answer (IOS-092) word today's sessions after the adaptation rules with the plan screen's own text.
     */
    fun session(s: WorkoutSuggestion, index: Int, imperial: Boolean): PlanSessionView =
        sessionView(s, index, if (imperial) Units.IMPERIAL else Units.METRIC, imperial, "pending", null)

    @Suppress("LongParameterList") // the session, where it sits and how it is shown
    private fun sessionView(
        s: WorkoutSuggestion,
        index: Int,
        units: Units,
        imperial: Boolean,
        status: String,
        key: String?
    ): PlanSessionView {
        if (s.type == WorkoutType.REST) {
            return PlanSessionView(index, true, s.title, null, null, emptyList(), null, null, null, status, key)
        }
        val steps = s.steps?.takeIf { it.isNotEmpty() }
        val details = listOfNotNull(
            s.targetDurationSec?.let(::durationShort),
            s.targetDistanceM?.let { distanceWithUnit(it, imperial, 1) }
        ).joinToString(" · ")
        val quality = qualityLetter(s)
        return PlanSessionView(
            index = index,
            rest = false,
            title = s.title,
            detailsText = details.ifEmpty { null },
            stepsText = steps?.let { describeSteps(it, units) },
            paces = sessionPaces(s, units).map { SessionPaceView(it.zone.name, it.zone.zoneIndex, it.label) },
            glyph = workoutGlyph(steps),
            quality = quality?.name,
            qualityZoneIndex = quality?.zone?.zoneIndex,
            status = status,
            progressKey = key
        )
    }

    /** Each time the plan's paces followed the runner's fitness, in a week of [strip], oldest first. */
    internal fun paceChanges(plan: TrainingPlan, strip: SeasonStrip): List<SeasonPaceChange> {
        val start = DateKeys.toDateKey(plan.startDate)
        return plan.checkpoints.orEmpty().sortedBy { it.date }.mapNotNull { cp ->
            val week = DateKeys.daysBetween(start, DateKeys.toDateKey(cp.date)).floorDiv(DAYS_PER_WEEK) + 1
            SeasonPaceChange(week, formatFixed(cp.from, 1), formatFixed(cp.to, 1), faster = cp.to > cp.from)
                .takeIf { strip.weeks.any { it.weekNumber == week } }
        }
    }

    private fun stripView(plan: TrainingPlan, strip: SeasonStrip, imperial: Boolean): PlanStripView {
        val top = strip.maxKm
        val share = { km: Double -> if (top > 0) km / top else 0.0 }
        val columnOf = { week: Int -> strip.weeks.indexOfFirst { it.weekNumber == week } }
        val checkpoints = paceChanges(plan, strip).map { StripCheckpointView(columnOf(it.weekNumber), it.weekNumber, it.from, it.to) }
        return PlanStripView(
            columns = strip.weeks.map { w ->
                StripColumnView(
                    weekNumber = w.weekNumber,
                    plannedFraction = share(w.plannedKm),
                    completedFraction = share(w.completedKm),
                    qualityLetters = w.qualityLetters.map { it.name },
                    plannedText = distanceWithUnit(w.plannedKm * METRES_PER_KM, imperial, 1),
                    completedText = distanceWithUnit(w.completedKm * METRES_PER_KM, imperial, 1)
                )
            },
            bands = strip.bands.map { b -> StripBandView(b.phase.name, columnOf(b.fromWeek), columnOf(b.toWeek)) },
            todayIndex = strip.todayWeek?.let(columnOf),
            raceIndex = strip.raceWeek?.let(columnOf),
            checkpoints = checkpoints
        )
    }

    /** [week] against the training limits. */
    fun caps(week: PlanWeek, imperial: Boolean): PlanCapsView = capsView(weekIntensityVsCaps(week), imperial)

    private fun capsView(caps: WeekIntensityVsCaps, imperial: Boolean): PlanCapsView {
        val positions = capPositions(caps)
        val km = { v: Double -> distanceWithUnit(v * METRES_PER_KM, imperial, 1) }
        val rows = caps.zones.map { z ->
            val status = z.status
            if (status == null) {
                CapsRowView(
                    letter = z.zone.name,
                    zoneIndex = z.zoneIndex,
                    easy = true,
                    fraction = z.sharePct / PERCENT,
                    capFraction = null,
                    kmText = km(z.km),
                    capKmText = null,
                    shareText = formatFixed(z.sharePct, 0),
                    status = null
                )
            } else {
                val pos = positions[z.zone]
                CapsRowView(
                    letter = z.zone.name,
                    zoneIndex = z.zoneIndex,
                    easy = false,
                    fraction = pos?.sessionPos ?: 0.0,
                    capFraction = pos?.capPos,
                    kmText = km(z.sessionKm ?: 0.0),
                    capKmText = km(z.capKm ?: 0.0),
                    shareText = null,
                    status = status.wire()
                )
            }
        }
        val long = caps.long?.let { l ->
            val pos = longCapPositions(l)
            CapsRowView(
                letter = null,
                zoneIndex = null,
                easy = false,
                fraction = pos?.sessionPos ?: 0.0,
                capFraction = pos?.capPos,
                kmText = km(l.km),
                capKmText = km(l.capKm),
                shareText = null,
                status = l.status.wire()
            )
        }
        return PlanCapsView(caps.weekNumber, rows + listOfNotNull(long))
    }

    private fun CapStatus.wire(): String = name.lowercase()

    private fun ladderView(vdot: Double, units: Units): PlanLadderView {
        val ladder = paceLadder(vdot, units)
        return PlanLadderView(
            vdotText = formatFixed(ladder.vdot, 1),
            unit = ladder.unit,
            per400Unit = ladder.per400Unit,
            lanes = ladder.lanes.map { l -> LadderLaneView(l.zone.name, l.zoneIndex, l.from, l.to, l.label, l.per400Label) },
            ticks = ladder.axis.ticks.map { LadderTickView(it.pos, it.label) }
        )
    }

    // ---- Android core:ui `Format`, for the numbers this screen prints ------------------------------------------

    /** 10234 m as "10.2 km" (or "6.4 mi"), [decimals] digits. */
    fun distanceWithUnit(metres: Double, imperial: Boolean, decimals: Int): String {
        val v = if (imperial) metres / METRES_PER_MILE else metres / METRES_PER_KM
        return "${formatFixed(v, decimals)} ${if (imperial) "mi" else "km"}"
    }

    /** Seconds as "1:02:03" or "54:12". */
    fun duration(seconds: Double): String {
        val total = seconds.roundToLong().coerceAtLeast(0)
        val h = total / SECONDS_PER_HOUR
        val m = (total % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
        val s = total % SECONDS_PER_MINUTE
        val mm = m.toString().padStart(2, '0')
        val ss = s.toString().padStart(2, '0')
        return if (h > 0) "$h:$mm:$ss" else "$m:$ss"
    }

    /** Seconds as "5h 20m" / "42m". */
    fun durationShort(seconds: Double): String {
        val totalMin = (seconds / SECONDS_PER_MINUTE).roundToInt()
        return if (totalMin >= MINUTES_PER_HOUR) "${totalMin / MINUTES_PER_HOUR}h ${totalMin % MINUTES_PER_HOUR}m" else "${totalMin}m"
    }
}
