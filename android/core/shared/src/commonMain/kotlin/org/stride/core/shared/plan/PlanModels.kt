package org.stride.core.shared.plan

import kotlin.math.roundToInt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.IntensityLabel
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanHold
import org.stride.core.science.model.PlanHoldCause
import org.stride.core.science.model.PlanHoldKind
import org.stride.core.science.model.PlanPhase
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutStep
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.EXTRA_LONG_RUN_STOP
import org.stride.core.science.plan.GlyphOptions
import org.stride.core.science.plan.asShown
import org.stride.core.science.plan.canEditDay
import org.stride.core.science.plan.formatStepPace
import org.stride.core.science.plan.holdOn
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.plainDate
import org.stride.core.science.plan.planDayDate
import org.stride.core.science.plan.qualityLetter
import org.stride.core.science.plan.sessionKey
import org.stride.core.science.plan.sessionPaceText
import org.stride.core.science.plan.sessionWords
import org.stride.core.science.plan.workoutGlyph
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.formatFixed

/*
 * One week and one session of the plan as data, for every screen that shows them (Today, the week page, the session
 * page, the widget). Every number is formatted here and every first-level label is in plain words: no ISO date and no
 * workout notation. The notation ("5 × 1 km I w/3 min jg") is only in SessionModel.notation, for the detail level.
 */

/** Where a session stands. */
@Serializable
enum class SessionState(val label: String) {
    @SerialName("done")
    DONE("Done"),

    @SerialName("partly_done")
    PARTLY_DONE("Partly done"),

    @SerialName("missed")
    MISSED("Missed"),

    @SerialName("skipped")
    SKIPPED("Skipped"),

    @SerialName("today")
    TODAY("Today"),

    @SerialName("planned")
    PLANNED("Planned"),

    @SerialName("rest")
    REST("Rest")
}

/**
 * One bar of a session's shape. [start] and [width] are shares of the session's time, [height] of the hardest effort
 * (jog 1/6 .. fast repeats 1). [zone] is "E", "M", "T", "I", "R", "recovery" or "rest"; [zoneIndex] its chart colour.
 */
@Serializable
data class StepBar(val zone: String, val zoneIndex: Int?, val start: Double, val width: Double, val height: Double)

/** One week of the plan. */
@Serializable
data class PlanWeekModel(
    val weekNumber: Int,
    val weekCount: Int,
    /** "Week 3 of 12". */
    val title: String,
    /** The phase's wire name ("base", "build", "peak", "taper", "recovery"). */
    val phase: String,
    /** The phase in plain words, "Building your base". */
    val phaseName: String,
    /** "Mon 9 Mar to Sun 15 Mar". */
    val datesText: String,
    val startDate: String,
    val endDate: String,
    val isCurrent: Boolean,
    val isRaceWeek: Boolean,
    val totals: PlanWeekTotals,
    /** Seven rows, first to last day. */
    val days: List<PlanWeekDay>
)

/** Planned against done for a week. */
@Serializable
data class PlanWeekTotals(
    /** "42.0 km". */
    val plannedText: String,
    val doneText: String,
    /** 0..1: done over planned distance. */
    val doneFraction: Double,
    /** "4h 10m". */
    val plannedTimeText: String,
    val plannedRuns: Int,
    val doneRuns: Int,
    /** Hard sessions planned (not the long run or a race). */
    val hardRuns: Int
)

/** One day row. */
@Serializable
data class PlanWeekDay(
    val date: String,
    /** "Tue 3 Mar". */
    val dateText: String,
    val isToday: Boolean,
    val isPast: Boolean,
    /** True when the day may be moved, swapped, shortened or skipped. */
    val canEdit: Boolean,
    /** Why the day is lighter than usual ("Day off", "Easy return after your break", ...), or null. */
    val note: String?,
    val sessions: List<PlanWeekSession>
)

/** One session in a day row. */
@Serializable
data class PlanWeekSession(
    /** `<date>.<index>`: the plan-progress key and the [SessionModel] to open. */
    val key: String,
    /** The workout type's wire name ("easy", "long", ...). */
    val type: String,
    /** "Threshold run". */
    val title: String,
    /** "52m · 9.6 km"; null on a rest day. */
    val totalsText: String?,
    /** A past session that is [SessionState.PLANNED] and has a [matchedRunId] was run, and nothing says how it went. */
    val state: SessionState,
    /** The session's shape; empty on a rest day. */
    val bars: List<StepBar>,
    /** 0..1: the session's time over the longest session of the week. */
    val lengthFraction: Double,
    val isHard: Boolean,
    /** The run that fulfilled it. */
    val matchedRunId: String?,
    /** When to stop a longer long run (#1219) that is still to come; null for every other session. */
    val stopText: String? = null
)

/** What the athlete can do with a session. The screen shows only these. */
@Serializable
enum class SessionAction {
    @SerialName("open_run")
    OPEN_RUN,

    @SerialName("mark_done")
    MARK_DONE,

    /** The matched run was something else. */
    @SerialName("unlink_run")
    UNLINK_RUN,

    @SerialName("shorten")
    SHORTEN,

    @SerialName("move")
    MOVE,

    @SerialName("swap")
    SWAP,

    @SerialName("skip")
    SKIP,

    /** Take a tune-up race out of the plan. */
    @SerialName("remove_race")
    REMOVE_RACE,

    /** The session has steps a watch can follow. */
    @SerialName("send_to_watch")
    SEND_TO_WATCH
}

/** One part of a step: "Warm-up", "10 min", "easy", "5:43–5:04/km". */
@Serializable
data class SessionStepPart(
    val name: String,
    val amountText: String,
    val effort: String,
    val zone: String,
    val zoneIndex: Int?,
    /** The pace range, slow to fast; null for a jog, walk or rest without one. */
    val paceText: String?
)

/** One step of a session: [parts] run [repeat] times (1 for a plain step). */
@Serializable
data class SessionStepModel(val repeat: Int, val parts: List<SessionStepPart>)

/** One session page. */
@Serializable
data class SessionModel(
    val key: String,
    val date: String,
    /** "Tue 3 Mar". */
    val dateText: String,
    val weekNumber: Int,
    val type: String,
    /** "Threshold run". */
    val title: String,
    /** What it is for, in one plain sentence. */
    val purpose: String,
    /** "52m · 9.6 km"; null on a rest day. */
    val totalsText: String?,
    val state: SessionState,
    val bars: List<StepBar>,
    val steps: List<SessionStepModel>,
    /** The session's own pace when it has no steps, "5:49/km". */
    val paceText: String?,
    /** Why it is in the plan this way (the engine's own reason, with any change made to it). */
    val why: String,
    /** The workout notation, for the detail level. */
    val notation: String,
    /** Slot for the fuel lane's hint; null hides it. */
    val fuelHint: String?,
    val matchedRunId: String?,
    /** What was run, "9.4 km in 50:12"; null until done. */
    val doneText: String?,
    val actions: List<SessionAction>
)

/** Builds [PlanWeekModel] and [SessionModel] from the plan and its progress. */
object PlanModels {
    private const val METRES_PER_KM = 1_000.0
    private const val FULL_SHAPE = 1.0
    private const val EASY_HEIGHT = 1.0 / 3
    private const val HARD_HEIGHT = 2.0 / 3

    /**
     * Week [weekNumber] of [plan] as of [today] (YYYY-MM-DD); without a number the week holding today, else the first
     * (before the plan) or last (after it). Null when the plan has no such week.
     */
    fun week(stored: TrainingPlan, progress: PlanProgress?, today: String, imperial: Boolean, weekNumber: Int? = null): PlanWeekModel? {
        val plan = stored.asShown(progress)
        val current = plan.weeks.firstOrNull { w -> w.days.any { planDayDate(plan, w, it) == today } }
        val week = when {
            weekNumber != null -> plan.weeks.firstOrNull { it.weekNumber == weekNumber }
            current != null -> current
            today < DateKeys.toDateKey(plan.startDate) -> plan.weeks.firstOrNull()
            else -> plan.weeks.lastOrNull()
        } ?: return null
        val entries = entriesOf(plan, progress)
        val dates = week.days.map { planDayDate(plan, week, it) }
        val longest = week.days.flatMap { it.sessions }.maxOfOrNull { it.targetDurationSec ?: 0.0 } ?: 0.0
        val days = week.days.zip(dates) { day, date ->
            PlanWeekDay(
                date = date,
                dateText = plainDate(date),
                isToday = date == today,
                isPast = date < today,
                canEdit = canEditDay(plan, progress, date, today),
                note = holdOn(plan.holds, date)?.let(::holdWords),
                sessions = day.sessions.mapIndexed { i, s ->
                    val entry = entries[sessionKey(date, i)]
                    val state = stateOf(s, entry, date, today)
                    val toCome = date >= today && (state == SessionState.TODAY || state == SessionState.PLANNED)
                    PlanWeekSession(
                        key = sessionKey(date, i),
                        type = wire(s.type),
                        title = titleOf(s),
                        totalsText = totalsText(s, imperial),
                        state = state,
                        bars = barsOf(s),
                        lengthFraction = if (longest > 0) (s.targetDurationSec ?: 0.0) / longest else 0.0,
                        isHard = isPlannedQuality(s),
                        matchedRunId = entry?.activityId,
                        stopText = EXTRA_LONG_RUN_STOP.takeIf { toCome && isLongerLongRun(s) }
                    )
                }
            )
        }
        return PlanWeekModel(
            weekNumber = week.weekNumber,
            weekCount = plan.weeks.size,
            title = "Week ${week.weekNumber} of ${plan.weeks.size}",
            phase = week.phase.name.lowercase(),
            phaseName = phaseWords(plan, week),
            datesText = "${plainDate(dates.first())} to ${plainDate(dates.last())}",
            startDate = dates.first(),
            endDate = dates.last(),
            isCurrent = week === current,
            isRaceWeek = isRaceWeek(plan, week),
            totals = totalsOf(week, dates, entries, imperial),
            days = days
        )
    }

    /**
     * The session with [key] (`<date>.<index>`), or null when the plan has none. [fuelHint] fills the hint slot from
     * the fuel engine; it is not asked about a rest day.
     */
    fun session(
        stored: TrainingPlan,
        progress: PlanProgress?,
        key: String,
        today: String,
        imperial: Boolean,
        fuelHint: (WorkoutSuggestion) -> String? = { null }
    ): SessionModel? {
        val plan = stored.asShown(progress)
        val at = plan.weeks.firstNotNullOfOrNull { w ->
            w.days.firstNotNullOfOrNull { d ->
                val date = planDayDate(plan, w, d)
                d.sessions.indices.firstOrNull { sessionKey(date, it) == key }?.let { Found(w, d, date, d.sessions[it]) }
            }
        } ?: return null
        val s = at.session
        val units = if (imperial) Units.IMPERIAL else Units.METRIC
        val entry = entriesOf(plan, progress)[key]
        val steps = s.steps.orEmpty()
        return SessionModel(
            key = key,
            date = at.date,
            dateText = plainDate(at.date),
            weekNumber = at.week.weekNumber,
            type = wire(s.type),
            title = titleOf(s),
            purpose = purposeOf(s),
            totalsText = totalsText(s, imperial),
            state = stateOf(s, entry, at.date, today),
            bars = barsOf(s),
            steps = steps.map { stepModel(it, imperial, units) },
            paceText = if (steps.isEmpty()) sessionPaceText(s.copy(label = null), units) else null,
            why = s.rationale,
            notation = s.description,
            fuelHint = if (s.type == WorkoutType.REST) null else fuelHint(s),
            matchedRunId = entry?.activityId,
            doneText = entry?.let { doneText(it, imperial) },
            actions = actionsOf(plan, progress, at, entry, today)
        )
    }

    private class Found(val week: PlanWeek, val day: PlanDay, val date: String, val session: WorkoutSuggestion)

    private fun entriesOf(plan: TrainingPlan, progress: PlanProgress?): Map<String, PlanProgressEntry> =
        progress?.takeIf { it.planId == plan.id }?.entries.orEmpty().associateBy { it.key }

    // ---- Words ---------------------------------------------------------------------------------------------------

    /** "Threshold run": the session in plain words. */
    fun titleOf(s: WorkoutSuggestion): String =
        if (isLongerLongRun(s)) "Longer long run" else sessionWords(s).replaceFirstChar { it.uppercaseChar() }

    /** Whether [s] is a longer long run (#1219). Every one says when to stop, and one that was eased back does not. */
    fun isLongerLongRun(s: WorkoutSuggestion): Boolean = s.type == WorkoutType.LONG && EXTRA_LONG_RUN_STOP in s.rationale

    /** "52m · 9.6 km"; null on a rest day. */
    fun totalsText(s: WorkoutSuggestion, imperial: Boolean): String? = if (s.type == WorkoutType.REST) {
        null
    } else {
        listOfNotNull(
            s.targetDurationSec?.takeIf { it > 0 }?.let(PlanViews::durationShort),
            s.targetDistanceM?.takeIf { it > 0 }?.let { PlanViews.distanceWithUnit(it, imperial, 1) }
        ).joinToString(" · ").ifEmpty { null }
    }

    private fun wire(type: WorkoutType): String = type.name.lowercase()

    private fun purposeOf(s: WorkoutSuggestion): String = when (s.type) {
        WorkoutType.EASY -> "Builds your endurance while you stay fresh. You should be able to talk."

        WorkoutType.LONG -> "Teaches your body to keep going for longer. Keep it easy."

        WorkoutType.RECOVERY -> "Loosens your legs after a hard day. Slower is fine."

        WorkoutType.TEMPO -> if (s.label == IntensityLabel.M) {
            "Gets you used to your marathon pace."
        } else {
            "Raises the pace you can hold for a long time."
        }

        WorkoutType.THRESHOLD -> "Raises the pace you can hold for about an hour. Comfortably hard, not all out."

        WorkoutType.INTERVAL -> "Raises how much work your heart and lungs can do. Hard, with easy jogs between."

        WorkoutType.REPETITION -> "Makes you faster and smoother. Short and quick, with full rest between."

        WorkoutType.RACE -> "Race day. Start controlled and run your pace."

        WorkoutType.REST -> "Rest is when your body takes in the training."

        WorkoutType.CROSS_TRAINING -> "Keeps you fit without the impact of running."
    }

    private fun phaseWords(plan: TrainingPlan, week: PlanWeek): String = if (isRaceWeek(plan, week)) {
        "Race week"
    } else {
        phaseWords(week.phase)
    }

    /** What a phase is for, in a few words. */
    internal fun phaseWords(phase: PlanPhase): String = when (phase) {
        PlanPhase.BASE -> "Building your base"
        PlanPhase.BUILD -> "Getting faster"
        PlanPhase.PEAK -> "Hardest weeks"
        PlanPhase.TAPER -> "Easing off before your race"
        PlanPhase.RECOVERY -> "Lighter week"
    }

    /** The week of the goal race; a tune-up race does not make a race week. */
    internal fun isRaceWeek(plan: TrainingPlan, week: PlanWeek): Boolean {
        val tuneUps = plan.tuneUps.orEmpty().map { DateKeys.toDateKey(it.date) }
        return week.days.any { d -> d.sessions.any { it.type == WorkoutType.RACE } && planDayDate(plan, week, d) !in tuneUps }
    }

    private fun holdWords(hold: PlanHold): String = when (hold.cause) {
        PlanHoldCause.TIME_OFF -> if (hold.kind == PlanHoldKind.REST) "Day off" else "Easy return after your break"

        PlanHoldCause.PAIN -> {
            val rest = hold.kind == PlanHoldKind.REST
            when (hold.unnamed) {
                true -> if (rest) "Resting" else "Easy return"
                else -> if (rest) "Resting because of pain" else "Easy return after pain"
            }
        }
    }

    // ---- State and totals ----------------------------------------------------------------------------------------

    private fun stateOf(s: WorkoutSuggestion, entry: PlanProgressEntry?, date: String, today: String): SessionState = when {
        s.type == WorkoutType.REST -> SessionState.REST
        entry?.status == PlanSessionStatus.COMPLETED -> SessionState.DONE
        entry?.unmarked == true -> SessionState.PLANNED
        entry?.status == PlanSessionStatus.PARTIAL -> SessionState.PARTLY_DONE
        entry?.status == PlanSessionStatus.SKIPPED -> SessionState.SKIPPED
        date == today -> SessionState.TODAY
        entry?.status == PlanSessionStatus.MISSED -> SessionState.MISSED
        else -> SessionState.PLANNED
    }

    private fun totalsOf(week: PlanWeek, dates: List<String>, entries: Map<String, PlanProgressEntry>, imperial: Boolean): PlanWeekTotals {
        val runs = week.days.flatMap { it.sessions }.filter { it.type != WorkoutType.REST && it.type != WorkoutType.CROSS_TRAINING }
        val done = entries.values.filter {
            it.date in dates && (it.status == PlanSessionStatus.COMPLETED || it.status == PlanSessionStatus.PARTIAL)
        }
        val plannedM = runs.sumOf { it.targetDistanceM ?: 0.0 }
        val doneM = done.sumOf { it.actualDistanceM ?: 0.0 }
        return PlanWeekTotals(
            plannedText = PlanViews.distanceWithUnit(plannedM, imperial, 1),
            doneText = PlanViews.distanceWithUnit(doneM, imperial, 1),
            doneFraction = if (plannedM > 0) (doneM / plannedM).coerceIn(0.0, 1.0) else 0.0,
            plannedTimeText = PlanViews.durationShort(runs.sumOf { it.targetDurationSec ?: 0.0 }),
            plannedRuns = runs.size,
            doneRuns = done.size,
            hardRuns = runs.count(::isPlannedQuality)
        )
    }

    private fun doneText(e: PlanProgressEntry, imperial: Boolean): String? {
        val distance = e.actualDistanceM ?: return null
        val km = PlanViews.distanceWithUnit(distance, imperial, 1)
        return e.actualDurationSec?.let { "$km in ${PlanViews.duration(it)}" } ?: km
    }

    // ---- Actions -------------------------------------------------------------------------------------------------

    private fun actionsOf(
        plan: TrainingPlan,
        progress: PlanProgress?,
        at: Found,
        entry: PlanProgressEntry?,
        today: String
    ): List<SessionAction> {
        val s = at.session
        if (s.type == WorkoutType.REST) return emptyList()
        val done = entry?.status == PlanSessionStatus.COMPLETED || entry?.status == PlanSessionStatus.PARTIAL
        val editable = !done && canEditDay(plan, progress, at.date, today)
        val held = holdOn(plan.holds, at.date) != null
        val race = at.day.sessions.any { it.type == WorkoutType.RACE }
        return buildList {
            if (entry?.activityId != null) {
                add(SessionAction.OPEN_RUN)
                add(SessionAction.UNLINK_RUN)
            }
            if (!done && at.date <= today) add(SessionAction.MARK_DONE)
            if (editable && !race) {
                add(SessionAction.SHORTEN)
                if (!held) {
                    add(SessionAction.MOVE)
                    add(SessionAction.SWAP)
                }
                add(SessionAction.SKIP)
            }
            if (editable && plan.tuneUps.orEmpty().any { DateKeys.toDateKey(it.date) == at.date }) add(SessionAction.REMOVE_RACE)
            if (editable && !s.steps.isNullOrEmpty()) add(SessionAction.SEND_TO_WATCH)
        }
    }

    // ---- Steps ---------------------------------------------------------------------------------------------------

    private fun barsOf(s: WorkoutSuggestion): List<StepBar> {
        if (s.type == WorkoutType.REST) return emptyList()
        val glyph = workoutGlyph(s.steps, GlyphOptions(FULL_SHAPE, FULL_SHAPE))
        if (glyph == null) {
            // A session without steps is one block at its own effort.
            val zone = qualityLetter(s)?.zone
            return listOf(StepBar(zone?.name ?: "E", zone?.zoneIndex ?: 0, 0.0, 1.0, if (zone == null) EASY_HEIGHT else HARD_HEIGHT))
        }
        val byTime = glyph.durationSec > 0
        val total = glyph.segments.sumOf { if (byTime) it.durationSec else it.w }
        var start = 0.0
        return glyph.segments.map { g ->
            val width = (if (byTime) g.durationSec else g.w) / total
            StepBar(zoneName(g.zone.name), g.zoneIndex, start, width, g.level.toDouble() / LEVELS).also { start += width }
        }
    }

    private const val LEVELS = 6

    private fun zoneName(name: String) = if (name.length == 1) name else name.lowercase()

    private fun stepModel(step: WorkoutStep, imperial: Boolean, units: Units): SessionStepModel = when (step) {
        is SimpleStep -> SessionStepModel(1, listOf(part(step, imperial, units)))
        is RepeatStep -> SessionStepModel(step.repeat, step.steps.map { part(it, imperial, units) })
    }

    private fun part(step: SimpleStep, imperial: Boolean, units: Units): SessionStepPart {
        val zone = when (step.intensity) {
            StepIntensity.JOG, StepIntensity.WALK -> "recovery"
            StepIntensity.REST -> "rest"
            else -> step.intensity.name
        }
        return SessionStepPart(
            name = when (step.kind) {
                StepKind.WARMUP -> "Warm-up"
                StepKind.COOLDOWN -> "Cool-down"
                StepKind.RECOVERY -> "Recovery"
                StepKind.WORK, StepKind.STEADY -> "Run"
            },
            amountText = amountText(step, imperial),
            effort = effortWords(step.intensity),
            zone = zone,
            zoneIndex = PACE_ZONES.indexOf(step.intensity).takeIf { it >= 0 },
            paceText = step.paceRange?.let { formatStepPace(it, units) }
        )
    }

    private val PACE_ZONES = listOf(StepIntensity.E, StepIntensity.M, StepIntensity.T, StepIntensity.I, StepIntensity.R)

    private fun effortWords(i: StepIntensity): String = when (i) {
        StepIntensity.E -> "easy"
        StepIntensity.M -> "marathon pace"
        StepIntensity.T -> "comfortably hard"
        StepIntensity.I -> "hard"
        StepIntensity.R -> "fast"
        StepIntensity.JOG -> "slow jog"
        StepIntensity.WALK -> "walk"
        StepIntensity.REST -> "standing rest"
    }

    /** "10 min", "1 min 30 s", "400 m", "1.6 km" or "1.0 mi" (track distances stay in metres). */
    private fun amountText(step: SimpleStep, imperial: Boolean): String {
        val metres = step.distanceM
        if (metres != null) {
            if (metres < METRES_PER_KM) return "${formatFixed(metres, 0)} m"
            return PlanViews.distanceWithUnit(metres, imperial, 1).replace(".0 ", " ")
        }
        val sec = (step.durationSec ?: 0.0).roundToInt()
        val min = sec / SECONDS_PER_MINUTE
        val rest = sec % SECONDS_PER_MINUTE
        return listOfNotNull("$min min".takeIf { min > 0 }, "$rest s".takeIf { rest > 0 || min == 0 }).joinToString(" ")
    }

    private const val SECONDS_PER_MINUTE = 60
}
