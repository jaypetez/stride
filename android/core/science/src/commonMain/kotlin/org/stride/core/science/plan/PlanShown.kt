package org.stride.core.science.plan

import org.stride.core.science.model.IntensityLabel
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.PlanWeek
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.jsString
import org.stride.core.science.util.jsRound

/*
 * What a plan's short long runs are called where a plan is shown (#1223). Mirrors packages/core/src/coach/plan-shown.ts,
 * pinned by plan-shown.json.
 *
 * A week that builds up too fast is cut at its long run first, and that can leave a "long run" shorter than an easy run of
 * the same week. The plan stays as it is, so every later cut and check reads the same one. Only a copy to show has the easy
 * run it really is. Never store that copy, and never give it back to the engine.
 */

/** Said of such a run instead of what a long run is for. */
const val SHORT_LONG_RUN_WHY: String = "This was the week's long run. The week was made lighter, so it is shorter than an easy run."

private val LONG_RUN = Regex("\\blong run\\b", RegexOption.IGNORE_CASE)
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

/** A short long run as the easy run it is: the same numbers in other words. Mirrors plan-shown.ts#asEasyRun. */
fun WorkoutSuggestion.asEasyRun(): WorkoutSuggestion = copy(
    type = WorkoutType.EASY,
    title = if (title.startsWith("Long run")) title.replaceFirst("Long run", "Easy run") else "Easy run",
    description = "${jsString(jsRound((targetDurationSec ?: 0.0) / 60))} min at a conversational, aerobic pace.",
    rationale = if (LONG_RUN.containsMatchIn(rationale)) SHORT_LONG_RUN_WHY else rationale
)

/**
 * This plan to show: its short long runs as easy runs, but a run that is done keeps the name it was run under. The same plan
 * when there is none. Mirrors plan-shown.ts#planAsShown.
 */
fun TrainingPlan.asShown(progress: PlanProgress?): TrainingPlan {
    val done = progress?.takeIf { it.planId == id }?.entries.orEmpty()
        .filter { it.status == PlanSessionStatus.COMPLETED || it.status == PlanSessionStatus.PARTIAL }
        .map { it.key }.toSet()
    fun short(week: PlanWeek, date: String, index: Int, s: WorkoutSuggestion) = isShortLongRun(week, s) && "$date.$index" !in done
    var changed = false
    val shown = weeks.map { week ->
        week.copy(
            days = week.days.map { day ->
                val date = planDayDate(this, week, day)
                day.copy(
                    sessions = day.sessions.mapIndexed { i, s ->
                        if (short(week, date, i, s)) s.asEasyRun().also { changed = true } else s
                    }
                )
            }
        )
    }
    return if (changed) copy(weeks = shown) else this
}
