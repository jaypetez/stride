package org.stride.core.science.plan

import org.stride.core.science.model.IntensityLabel
import org.stride.core.science.model.PlanDay
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString

/*
 * What a plan's short long runs are called where a plan is shown (#1223). Mirrors packages/core/src/coach/plan-shown.ts,
 * pinned by plan-shown.json.
 *
 * A week that builds up too fast is cut at its long run first, and that can leave a "long run" shorter than an easy run of
 * the same week. The plan stays as it is, so every later cut and check reads the same one. Only a copy to show has the easy
 * run it really is. Never store that copy, and never give it back to the engine.
 */

/** Said first of such a run, before its own reasons and instead of what a long run is for. */
const val SHORT_LONG_RUN_WHY: String =
    "This was the week's long run. It was made shorter to keep you safe, so it is now shorter than an easy run."

/** The same as a short note, for the coach's facts. */
const val SHORT_LONG_RUN_NOTE: String = "was the week's long run, made shorter"

private val SENTENCES = Regex("(?<=[.!?]) (?=[A-Z])")
private val LONG_RUN = Regex("\\blong runs?\\b", RegexOption.IGNORE_CASE)

/** How a sentence starts that says why a run is short. */
private val SHORTER_WHY = Regex("^(Shortened|Capped|Trimmed|Race week|Back to)\\b")
private val EASY_TYPES = setOf(WorkoutType.EASY, WorkoutType.RECOVERY)

/** True when [s] is a long run of [week] that is shorter than the week's longest easy run. Mirrors plan-shown.ts#isShortLongRun. */
fun isShortLongRun(week: PlanWeek, s: WorkoutSuggestion): Boolean {
    val easyLong = s.type == WorkoutType.LONG && (s.label ?: IntensityLabel.E) == IntensityLabel.E && s.steps.isNullOrEmpty()
    // A longer long run (#1219) keeps its name.
    if (!easyLong || week.extraLongRun == true || EXTRA_LONG_RUN_STOP in s.rationale) return false
    val sec = s.targetDurationSec ?: 0.0
    val easy = week.days.flatMap { it.sessions }.filter { it.type in EASY_TYPES }.maxOfOrNull { it.targetDurationSec ?: 0.0 } ?: 0.0
    return sec > 0 && sec < easy
}

/** True when this is a short long run under its other name ([asEasyRun]). Mirrors plan-shown.ts#wasLongRun. */
val WorkoutSuggestion.wasLongRun: Boolean get() = type == WorkoutType.EASY && rationale.startsWith(SHORT_LONG_RUN_WHY)

/** What a short long run says: why it is short, then its own reasons, without what a long run is for. */
private fun shortLongRunWhy(rationale: String): String {
    val own = rationale.split(SENTENCES).filter { it.isNotEmpty() && (!LONG_RUN.containsMatchIn(it) || SHORTER_WHY.containsMatchIn(it)) }
    return (listOf(SHORT_LONG_RUN_WHY) + own).joinToString(" ")
}

/** A short long run as the easy run it is: the same numbers in other words. Mirrors plan-shown.ts#asEasyRun. */
fun WorkoutSuggestion.asEasyRun(): WorkoutSuggestion = copy(
    type = WorkoutType.EASY,
    title = if (title.startsWith("Long run")) title.replaceFirst("Long run", "Easy run") else "Easy run",
    description = "${jsString(jsRound((targetDurationSec ?: 0.0) / 60))} min at a conversational, aerobic pace.",
    rationale = shortLongRunWhy(rationale)
)

/** The keys of the runs of [plan] that are done: each keeps the name it was run under. */
private fun PlanProgress?.doneIn(plan: TrainingPlan): Set<String> = this?.takeIf { it.planId == plan.id }?.entries.orEmpty()
    .filter { it.status == PlanSessionStatus.COMPLETED || it.status == PlanSessionStatus.PARTIAL }
    .map { it.key }.toSet()

/**
 * This plan to show: its short long runs as easy runs, but a run that is done keeps the name it was run under. The same plan
 * when there is none. Mirrors plan-shown.ts#planAsShown.
 */
fun TrainingPlan.asShown(progress: PlanProgress?): TrainingPlan {
    val done = progress.doneIn(this)
    val shown = weeks.map { week -> week.copy(days = week.days.map { it.asShown(week, planDayDate(this, week, it), done) }) }
    return if (shown == weeks) this else copy(weeks = shown)
}

private fun PlanDay.asShown(week: PlanWeek, date: String, done: Set<String>): PlanDay =
    copy(sessions = sessions.mapIndexed { i, s -> if (isShortLongRun(week, s) && sessionKey(date, i) !in done) s.asEasyRun() else s })

/**
 * These sessions of [date], the first of them number [first] of the day, by the names [plan] shows them by: for sessions that
 * are not read from the plan itself, such as today's after today's rules.
 */
fun List<WorkoutSuggestion>.shownIn(
    plan: TrainingPlan,
    date: String,
    progress: PlanProgress?,
    first: Int = 0
): List<WorkoutSuggestion> {
    if (isEmpty()) return this
    val week = plan.weeks.firstOrNull { w -> w.days.any { planDayDate(plan, w, it) == date } } ?: return this
    val day = PlanDay(day = 1, date = date, sessions = List(first) { this[0] } + this)
    return day.asShown(week, date, progress.doneIn(plan)).sessions.drop(first)
}
