package org.stride.core.shared.today

import kotlin.math.abs
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.isoDayNumber
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.Units
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.GLYPH_LEVELS
import org.stride.core.science.plan.GlyphZone
import org.stride.core.science.plan.PAIN_EASE_SHARE
import org.stride.core.science.plan.PainLevel
import org.stride.core.science.plan.easyPaceRange
import org.stride.core.science.plan.flattenSteps
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.seasonStrip
import org.stride.core.science.plan.sessionPaces
import org.stride.core.science.plan.stepAmount
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.formatFixed
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.plan.PainCheckIn
import org.stride.core.shared.plan.PlanDayView
import org.stride.core.shared.plan.PlanModels
import org.stride.core.shared.plan.PlanSessionView
import org.stride.core.shared.plan.PlanViews
import org.stride.core.shared.readiness.SessionChange
import org.stride.core.shared.readiness.SessionChangeKind

/*
 * Today's one answer (RVP-020): what to run, said once. The plan's session after the adaptation rules wins; the suggested
 * workout stands in only when no plan covers today; a safety stop replaces everything. The screen draws this and never
 * weighs two sources itself, so it cannot show two answers.
 */

/** What today is. Exactly one holds. */
@Serializable
enum class TodayAnswerKind {
    /** The safety layer stopped coaching: only [TodayAnswer.messages], no session at all. */
    HALTED,

    /** A plan is saved but today's session is not worked out yet. */
    WAITING,

    /** Every session of today is done. */
    DONE,

    /** The runner chose to skip what is left of today. */
    SKIPPED,
    RACE,
    SESSION,

    /** A recovery run. */
    RECOVERY,
    REST,

    /** No plan covers today: the engine's suggested workout. */
    SUGGESTED,

    /** Nothing to go on yet. */
    NONE
}

/** One bar of a session's shape. [zone] is the pace band's letter ("E".."R"), null for a jog, walk or stand. */
@Serializable
data class TodayStep(val zone: String?, val weight: Double, val intensity: Double, val isWork: Boolean)

/** One session as the hero shows it. */
@Serializable
data class TodaySessionView(
    /** Its position in the day, for `SessionRoute`. */
    val index: Int,
    /** "Threshold run": plain words, not the workout's notation. */
    val title: String,
    /** "11.2" and "km", or "45" and "min" without a distance; null when the session has neither. */
    val number: String?,
    val unit: String?,
    /** "58m", when [number] is the distance. */
    val durationText: String?,
    /** The pace that matters, "4:20–4:12 /km": the work's on a hard day, else the easy range. */
    val paceText: String?,
    /** How much of the session [paceText] is for, "20 min" or "1.6 km"; null when it is the whole session. */
    val workText: String?,
    /** The session in the engine's words. */
    val description: String,
    val steps: List<TodayStep>,
    val isHard: Boolean,
    /** Already done today. */
    val done: Boolean,
    /** A race of which only a part was run, as a warm-up is ([ran]): while a check-in holds, it is still ahead. */
    val raceAhead: Boolean = false,
    /** The runner marked it skipped. */
    val skipped: Boolean,
    /** The run it was done as. */
    val runId: Long?,
    /** The session itself, for the watch file. */
    val session: WorkoutSuggestion
)

/** Today's single answer. */
@Serializable
data class TodayAnswer(
    val kind: TodayAnswerKind,
    /** YYYY-MM-DD. */
    val date: String,
    /** The one the hero is about; null on a rest day, when halted, waiting or empty. */
    val session: TodaySessionView? = null,
    /** The day's other sessions, in order. */
    val others: List<TodaySessionView> = emptyList(),
    /** Set only when a rule changed today: what was planned and why, in plain words. */
    val change: SessionChange? = null,
    /** The safety message when [TodayAnswerKind.HALTED], else empty. */
    val messages: List<String> = emptyList(),
    /** Why this session (the engine's rationale); null without a session. */
    val why: String? = null
) {
    /** The race is today and a check-in holds it: the plan keeps it, and nothing may offer it. */
    val noRacing: Boolean get() = change?.word == NO_RACING
}

/**
 * Today's answer from [data]. [progress] is the saved plan's stored progress (what is done already) and [change] what the
 * rules did to today's session, from the readiness screen. [painHeld]: a pain stage saved in the plan covers today.
 * [saved] is the plan as saved, whose race still has its targets; without it the ones of today's session count.
 */
fun todayAnswer(
    data: TodayData,
    progress: PlanProgress?,
    change: SessionChange?,
    imperial: Boolean,
    painHeld: Boolean = false,
    saved: TrainingPlan? = null
): TodayAnswer {
    val plan = data.plan
    val changed = change?.takeIf { it.kind in CHANGES }
    return when {
        plan != null && plan.halted -> TodayAnswer(TodayAnswerKind.HALTED, data.today, messages = plan.reasons)

        data.hasPlan && plan == null -> TodayAnswer(TodayAnswerKind.WAITING, data.today)

        // The plan's view of another day: it cannot say that the plan leaves today free.
        plan != null && plan.date != data.today -> TodayAnswer(TodayAnswerKind.WAITING, data.today)

        plan != null && plan.scheduled -> {
            planAnswer(plan, progress, changed, imperial, held = data.illness != IllnessKind.NONE || painHeld, saved)
        }

        else -> suggestion(data, changed, imperial)
    }
}

/** The last run was today: a suggestion is then for the next one. */
val TodayData.ranToday: Boolean get() = lastRun?.activity?.localDate(TimeZone.currentSystemDefault()) == today

/**
 * Whether to ask if today's run replaced today's session: there is a run today that is not matched to any session, the
 * session is still to do, and the runner has not said so yet ([stillToDoFor], the run they said it about). Until they
 * answer, the session is not pushed: it could be a second hard run in one day.
 */
fun runMayReplaceSession(data: TodayData, answer: TodayAnswer, progress: PlanProgress?, stillToDoFor: Long?): Boolean {
    val run = data.lastRun?.activity?.id ?: return false
    val matched = progress?.entries.orEmpty().any { it.activityId == run.toString() }
    return data.ranToday && !matched && run != stillToDoFor && answer.kind in TO_DO
}

private val TO_DO = setOf(TodayAnswerKind.SESSION, TodayAnswerKind.RECOVERY, TodayAnswerKind.RACE)

/** A session of today marked done by hand has no run of its own: today's run gives it its numbers. */
fun PlanProgress.withTodaysRun(data: TodayData): PlanProgress {
    val run = data.lastRun?.activity?.takeIf { data.ranToday } ?: return this
    if (entries.any { it.activityId == run.id.toString() }) return this
    val byHand = entries.indexOfFirst { it.date == data.today && it.status == PlanSessionStatus.COMPLETED && it.activityId == null }
    if (byHand < 0) return this
    val seconds = run.movingTimeSec ?: run.durationSec
    val entry = entries[byHand].copy(
        activityId = run.id.toString(),
        actualDistanceM = run.distanceM,
        actualDurationSec = seconds,
        actualPaceSecPerKm = if (run.distanceM > 0) seconds / (run.distanceM / METRES_PER_KM) else null
    )
    return copy(entries = entries.toMutableList().also { it[byHand] = entry })
}

private fun suggestion(data: TodayData, change: SessionChange?, imperial: Boolean): TodayAnswer {
    // What the check-in allows today, said beside whatever stays; what it rules out is never named.
    val rule = data.illness.rule(data.checkInPhase)?.let { data.plan?.reasons?.firstOrNull() ?: it }
    val next = data.nextWorkout?.takeIf { data.illness.allows(it, data.checkInPhase) }
    val said = change ?: rule?.let {
        when {
            next == null -> SessionChange(SessionChangeKind.REST, NO_RUN, it)
            next.type == WorkoutType.REST -> SessionChange(SessionChangeKind.REST, "Rest today", it)
            else -> SessionChange(SessionChangeKind.EASED, "Easy only", it)
        }
    }
    val why = next?.rationale?.ifBlank { null }
    return when {
        next == null && rule == null -> TodayAnswer(TodayAnswerKind.NONE, data.today)
        next == null || next.type == WorkoutType.REST -> TodayAnswer(TodayAnswerKind.REST, data.today, change = said, why = why)
        else -> TodayAnswer(TodayAnswerKind.SUGGESTED, data.today, sessionView(next, 0, null, imperial), change = said, why = why)
    }
}

/**
 * [answer] after today's pain check-in: a red flag leaves only the message, "do not run today" is a rest day whatever was
 * planned, and "ease" makes the run easy and shorter, before the athlete confirms the change to the plan. Pain never adds
 * running, and a run already done stays done. [share] is how much of a run the day's stage leaves. [held] is today in the
 * plan with an illness and the pain both on it: what saving the eased plan would leave, so today says that already.
 * A race is not run on any day of a stage, an easy one included.
 */
fun answerAfterPain(
    answer: TodayAnswer,
    pain: PainCheckIn?,
    imperial: Boolean,
    share: Double = PAIN_EASE_SHARE,
    held: List<WorkoutSuggestion>? = null
): TodayAnswer {
    if (pain == null || answer.kind == TodayAnswerKind.HALTED) return answer
    val advice = pain.messages.firstOrNull().orEmpty()
    val session = answer.session
    return when {
        pain.level == PainLevel.HALT -> TodayAnswer(TodayAnswerKind.HALTED, answer.date, messages = pain.messages)

        answer.kind in SETTLED && session?.raceAhead != true -> answer

        (answer.kind == TodayAnswerKind.RACE || session?.raceAhead == true) && pain.level != PainLevel.CLEAR ->
            noRacing(answer.date, session?.title, if (pain.runToday) NO_RACE_ASK_FIRST else advice)

        !pain.runToday -> TodayAnswer(
            TodayAnswerKind.REST,
            answer.date,
            // A planned session is named as what was planned; a suggestion that is ruled out is not named at all.
            change = SessionChange(
                SessionChangeKind.REST,
                NO_RUN,
                advice,
                planned = session?.title?.takeIf { answer.kind != TodayAnswerKind.SUGGESTED }
            )
        )

        pain.level == PainLevel.EASE && session != null -> {
            fun ease(v: TodaySessionView): TodaySessionView {
                val both = held?.getOrNull(v.index)?.takeIf { it.seconds() <= v.session.seconds() }
                val eased = both?.copy(rationale = advice) ?: easedByPain(v.session, advice, share)
                return if (v.done || v.skipped || eased == v.session) v else sessionView(eased, v.index, null, imperial)
            }
            answer.eased(session, advice, ::ease)
        }

        else -> answer
    }
}

/** This answer with every run made easier by [ease], [session] first; itself when that changes nothing. */
private fun TodayAnswer.eased(session: TodaySessionView, advice: String, ease: (TodaySessionView) -> TodaySessionView): TodayAnswer {
    val eased = ease(session)
    val change = SessionChange(SessionChangeKind.EASED, "Made easier", advice, planned = session.title, today = eased.title)
    return when {
        // Too little of a suggestion left to be a run is a rest day.
        kind == TodayAnswerKind.SUGGESTED && eased.session.type == WorkoutType.REST ->
            TodayAnswer(TodayAnswerKind.REST, date, change = SessionChange(SessionChangeKind.REST, NO_RUN, advice))

        eased == session -> this

        else -> copy(session = eased, others = others.map(ease), change = change, why = advice)
    }
}

private fun WorkoutSuggestion.seconds(): Double = targetDurationSec ?: 0.0

/** Today's sessions of [plan] as the hero shows them. Whether a race was run is asked of the [saved] plan's. */
private fun todayViews(plan: TodayPlan, progress: PlanProgress?, imperial: Boolean, saved: TrainingPlan?): List<TodaySessionView> {
    val races = saved?.let(::planSessions).orEmpty()
        .filter { it.date == plan.date && it.session.type == WorkoutType.RACE }
        .associate { it.index to it.session }
    return plan.todaySessions.mapIndexed { i, s ->
        val entry = progress?.entries?.firstOrNull { it.date == plan.date && it.index == i }
        val view = sessionView(s, i, entry, imperial)
        view.copy(raceAhead = view.done && s.type == WorkoutType.RACE && entry?.ran(races[i] ?: s) == false)
    }
}

private fun planAnswer(
    plan: TodayPlan,
    progress: PlanProgress?,
    change: SessionChange?,
    imperial: Boolean,
    held: Boolean,
    saved: TrainingPlan?
): TodayAnswer {
    val views = todayViews(plan, progress, imperial, saved)
    fun open(v: TodaySessionView) = (!v.done && !v.skipped) || (held && v.raceAhead)
    // The first session still to run leads; with none left, the last one done, then the last one skipped.
    val lead = views.firstOrNull(::open) ?: views.lastOrNull { it.done } ?: views.lastOrNull()
        ?: return TodayAnswer(TodayAnswerKind.REST, plan.date, change = change)
    if (held && open(lead) && lead.session.type == WorkoutType.RACE) {
        // The plan keeps the race, but nobody races while a check-in holds: the day says so and offers no run.
        // An illness has taken the targets off already, and says why; the saved plan still has them on a day of a pain stage.
        val why = lead.session.rationale.takeIf { it == NO_RACE_FOR_NOW } ?: NO_RACE_ASK_FIRST
        return noRacing(plan.date, lead.title, why)
    }
    val kind = when {
        lead.done -> TodayAnswerKind.DONE
        lead.skipped -> TodayAnswerKind.SKIPPED
        lead.session.type == WorkoutType.RACE -> TodayAnswerKind.RACE
        lead.session.type == WorkoutType.RECOVERY -> TodayAnswerKind.RECOVERY
        else -> TodayAnswerKind.SESSION
    }
    return TodayAnswer(
        kind = kind,
        date = plan.date,
        session = lead,
        others = views - lead,
        change = change.takeIf { kind != TodayAnswerKind.DONE && kind != TodayAnswerKind.SKIPPED },
        why = lead.session.rationale.ifBlank { null }
    )
}

/** A day without its race: the plan keeps it. */
private fun noRacing(date: String, title: String?, why: String) =
    TodayAnswer(TodayAnswerKind.REST, date, change = SessionChange(SessionChangeKind.REST, NO_RACING, why, planned = title))

internal fun sessionView(s: WorkoutSuggestion, index: Int, entry: PlanProgressEntry?, imperial: Boolean): TodaySessionView {
    val view = PlanViews.session(s, index, imperial)
    val done = entry?.status == PlanSessionStatus.COMPLETED || entry?.status == PlanSessionStatus.PARTIAL
    // Once done, the number is what was run, and the pace only the run's own: the target is not how it went.
    val metres = entry?.actualDistanceM?.takeIf { done } ?: s.targetDistanceM?.takeIf { it > 0 }
    val seconds = entry?.actualDurationSec?.takeIf { done } ?: s.targetDurationSec?.takeIf { it > 0 }
    return TodaySessionView(
        index = index,
        title = PlanModels.titleOf(s),
        number = metres?.let { TodayFormat.distance(it, imperial, 1).removeSuffix(".0") }
            ?: seconds?.let { formatFixed(it / SECONDS_PER_MINUTE, 0) },
        unit = if (metres != null) TodayFormat.distanceUnit(imperial) else seconds?.let { "min" },
        durationText = seconds?.takeIf { metres != null }?.let(TodayFormat::durationShort),
        paceText = if (done) entry?.actualPaceSecPerKm?.let { pace(it, imperial) } else paceText(s, view, imperial),
        workText = if (done) null else workText(s, view, imperial),
        description = s.description,
        steps = steps(view),
        isHard = view.quality != null || s.type == WorkoutType.RACE,
        done = done,
        skipped = entry?.status == PlanSessionStatus.SKIPPED,
        runId = entry?.activityId?.toLongOrNull(),
        session = s
    )
}

private fun pace(secPerKm: Double, imperial: Boolean) =
    "${TodayFormat.paceFromSecPerKm(secPerKm, imperial)} ${TodayFormat.paceUnit(imperial)}"

private fun paceText(s: WorkoutSuggestion, view: PlanSessionView, imperial: Boolean): String? {
    // An easy run names one pace; what it asks for is the whole easy range, as on Paces.
    easyPaceRange(s)?.let { easy ->
        val step = SimpleStep(StepKind.STEADY, StepIntensity.E, distanceM = s.targetDistanceM, paceRange = easy)
        val units = if (imperial) Units.IMPERIAL else Units.METRIC
        sessionPaces(s.copy(steps = listOf(step)), units).firstOrNull()?.let { return "${it.label} ${TodayFormat.paceUnit(imperial)}" }
    }
    val range = view.paces.firstOrNull { it.letter == view.quality } ?: view.paces.firstOrNull()
    return range?.let { "${it.label} ${TodayFormat.paceUnit(imperial)}" }
        ?: s.targetPaceSecPerKm?.takeIf { it > 0 && isWholeRun(it, s) }?.let { pace(it, imperial) }
}

/** Without steps, a target pace the session's own time and distance do not add up to is for a part nobody has named. */
private fun isWholeRun(paceSecPerKm: Double, s: WorkoutSuggestion): Boolean {
    val seconds = s.targetDurationSec ?: return true
    val metres = s.targetDistanceM?.takeIf { it > 0 } ?: return true
    return abs(seconds / (metres / METRES_PER_KM) - paceSecPerKm) <= paceSecPerKm * PACE_TOLERANCE
}

/** The part run at the quality pace, from the engine's steps: a distance when they are distances, else minutes. */
private fun workText(s: WorkoutSuggestion, view: PlanSessionView, imperial: Boolean): String? {
    val all = flattenSteps(s.steps.orEmpty())
    val work = all.filter { it.intensity.name == view.quality }
    if (work.isEmpty() || work.size == all.size) return null
    return if (work.all { it.distanceM != null && it.durationSec == null }) {
        TodayFormat.distanceWithUnit(work.sumOf { stepAmount(it).distanceM }, imperial, 1)
    } else {
        "${formatFixed(work.sumOf { stepAmount(it).durationSec } / SECONDS_PER_MINUTE, 0)} min"
    }
}

/** The plan screen's glyph as bars; empty without steps. */
private fun steps(view: PlanSessionView): List<TodayStep> = view.glyph?.segments.orEmpty().map { g ->
    TodayStep(
        zone = g.zone.name.takeIf { g.zoneIndex != null },
        weight = g.w,
        intensity = g.level.toDouble() / GLYPH_LEVELS,
        isWork = g.zoneIndex != null && g.zone != GlyphZone.E
    )
}

// --- The week ---

/** What a day of the week holds, for its mark. The words come from the app. */
@Serializable
enum class TodayDayMark { DONE, PARTIAL, MISSED, SKIPPED, PLANNED, REST }

@Serializable
data class TodayWeekDay(val date: String, val mark: TodayDayMark, val isToday: Boolean, val isHard: Boolean)

/** The week so far against its plan; without a plan [plannedText], [fraction] and [days] are empty. */
@Serializable
data class TodayWeekProgress(
    val weekNumber: Int? = null,
    val weekCount: Int? = null,
    /** "31.0 km". */
    val doneText: String,
    val plannedText: String? = null,
    /** Done over planned, 0 to 1. */
    val fraction: Double? = null,
    /** Monday first; empty without a plan week. */
    val days: List<TodayWeekDay> = emptyList(),
    /** Last week's distance, "42.1 km". */
    val lastWeekText: String
)

/** This week for [data]'s day. [answer] decides today's own mark, so the week never contradicts the hero. */
fun todayWeek(data: TodayData, answer: TodayAnswer, plan: TrainingPlan?, progress: PlanProgress?, imperial: Boolean): TodayWeekProgress {
    val f = TodayFormat
    val last = f.distanceWithUnit(data.lastWeek.distanceM, imperial, 1)
    val view = plan?.let { PlanViews.build(it, data.today, imperial, progress) }
    val week = view?.currentWeekIndex?.let(view.weeks::getOrNull)
    val column = view?.strip?.todayIndex?.let(view.strip.columns::getOrNull)
    if (view == null || week == null || column == null) {
        return TodayWeekProgress(doneText = f.distanceWithUnit(data.thisWeek.distanceM, imperial, 1), lastWeekText = last)
    }
    val days = week.days.mapNotNull { day -> day.date?.let { weekDay(day, it, answer) } }
    // Every run of the week counts, matched to a session or not, when the plan's week is the calendar week.
    val monday = DateKeys.addDays(data.today, 1 - LocalDate.parse(data.today).dayOfWeek.isoDayNumber)
    val run = data.thisWeek.distanceM.takeIf { days.firstOrNull()?.date == monday }
    val plannedKm = seasonStrip(plan, null, data.today).weeks.firstOrNull { it.weekNumber == week.weekNumber }?.plannedKm ?: 0.0
    val fraction = when {
        plannedKm <= 0 -> null
        run != null -> run / METRES_PER_KM / plannedKm
        else -> column.completedFraction / column.plannedFraction
    }
    return TodayWeekProgress(
        weekNumber = week.weekNumber,
        weekCount = view.weekCount,
        doneText = run?.let { f.distanceWithUnit(it, imperial, 1) } ?: column.completedText,
        plannedText = column.plannedText,
        fraction = fraction?.coerceIn(0.0, 1.0),
        days = days,
        lastWeekText = last
    )
}

private fun weekDay(day: PlanDayView, date: String, answer: TodayAnswer): TodayWeekDay {
    val runs = day.sessions.filter { !it.rest }
    if (day.isToday) {
        val mark = when (answer.kind) {
            TodayAnswerKind.DONE -> TodayDayMark.DONE
            TodayAnswerKind.SKIPPED -> TodayDayMark.SKIPPED
            TodayAnswerKind.REST, TodayAnswerKind.HALTED -> TodayDayMark.REST
            else -> TodayDayMark.PLANNED
        }
        return TodayWeekDay(date, mark, isToday = true, isHard = answer.session?.isHard == true)
    }
    val statuses = runs.map { it.status }
    val mark = when {
        runs.isEmpty() -> TodayDayMark.REST
        statuses.all { it == "completed" } -> TodayDayMark.DONE
        statuses.any { it == "completed" || it == "partial" } -> TodayDayMark.PARTIAL
        statuses.any { it == "missed" } -> TodayDayMark.MISSED
        statuses.any { it == "skipped" } -> TodayDayMark.SKIPPED
        else -> TodayDayMark.PLANNED
    }
    return TodayWeekDay(date, mark, isToday = false, isHard = runs.any { it.quality != null })
}

/** Rounding of the time, the distance and the pace together. */
private const val PACE_TOLERANCE = 0.05
private const val METRES_PER_KM = 1000.0
private const val SECONDS_PER_MINUTE = 60.0
private const val NO_RUN = "No run today"

/** What a check-in makes of race day. */
internal const val NO_RACING = "No racing today"

/** The same for a race on another day. */
internal const val NO_RACING_FOR_NOW = "No racing for now"

/** Days with nothing left to run: advice about running today has nothing to change. */
private val SETTLED = setOf(TodayAnswerKind.DONE, TodayAnswerKind.SKIPPED, TodayAnswerKind.REST, TodayAnswerKind.NONE)

/** What a rule can do to today's session that the hero must say. */
private val CHANGES = setOf(SessionChangeKind.EASED, SessionChangeKind.MOVED, SessionChangeKind.REST)
