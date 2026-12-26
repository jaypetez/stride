package org.stride.feature.fitness

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import org.stride.core.science.plan.WeeksOnPlan

/** The rule on the Methods page. */
internal const val WEEKS_ON_PLAN_ANCHOR = "weeks-on-plan"

/** The weeks on plan in words: a number and what is under way, never what was lost. */
internal data class WeeksOnPlanText(
    val value: String,
    val unit: String?,
    val caption: String?,
    /** Every week kept so far, when that is more than the weeks in a row. */
    val total: String?,
    val spoken: String
)

/** [weeks] as every surface words them; null when there is nothing to say, which includes a zero. */
@Composable
internal fun weeksOnPlanText(weeks: WeeksOnPlan?): WeeksOnPlanText? {
    if (weeks == null || (weeks.current == 0 && !weeks.inProgress)) return null
    val name = stringResource(R.string.weeks_on_plan)
    val total = weeks.total.takeIf { it > weeks.current }?.let { pluralStringResource(R.plurals.weeks_on_plan_total, it, it) }
    val first = weeks.current == 0
    val value = if (first) stringResource(R.string.weeks_on_plan_first) else weeks.current.toString()
    val caption = when {
        weeks.waiting -> stringResource(R.string.weeks_on_plan_waiting)
        first -> stringResource(R.string.weeks_on_plan_first_caption)
        weeks.inProgress -> stringResource(R.string.weeks_on_plan_in_progress)
        else -> null
    }
    val number = if (first) value else pluralStringResource(R.plurals.metric_spoken_weeks, weeks.current, value)
    return WeeksOnPlanText(
        value = value,
        unit = if (first) null else pluralStringResource(R.plurals.metric_unit_weeks, weeks.current),
        caption = caption,
        total = total,
        spoken = listOfNotNull(name, number, caption, total).joinToString(", ")
    )
}
