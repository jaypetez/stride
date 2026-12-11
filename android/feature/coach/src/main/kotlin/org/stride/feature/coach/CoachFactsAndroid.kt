package org.stride.feature.coach

import android.content.res.Resources
import androidx.annotation.StringRes
import java.time.ZoneId
import kotlinx.datetime.toKotlinTimeZone
import org.stride.core.data.insights.TodayInsights
import org.stride.core.data.insights.WeeklyVolume
import org.stride.core.model.ActivityDetail
import org.stride.core.model.UnitSystem
import org.stride.core.shared.coach.CoachFacts
import org.stride.core.shared.coach.TrendInputs
import org.stride.core.shared.coach.VdotFacts
import org.stride.core.shared.coach.WeekFacts
import org.stride.core.shared.coach.WeekTotals
import org.stride.core.shared.coach.buildActivityFacts as sharedActivityFacts
import org.stride.core.shared.coach.buildTrendFacts as sharedTrendFacts

/*
 * Thin Android wrappers over the shared coach facts (IOS-013, ADR 0012): the builders and the number check live in
 * core:shared, once for Android and iOS. Only the java.time and core:data types are mapped here, plus the
 * "What Stride sends" labels, which come from Android resources.
 */

/** [sharedActivityFacts] with the device's java.time zone. */
fun buildActivityFacts(detail: ActivityDetail, units: UnitSystem, zone: ZoneId): CoachFacts =
    sharedActivityFacts(detail, units, zone.toKotlinTimeZone())

/** [sharedTrendFacts] over core:data's [TodayInsights]. */
fun buildTrendFacts(today: TodayInsights, vdot: Double?, units: UnitSystem): CoachFacts =
    sharedTrendFacts(today.toTrendInputs(), vdot, units)

internal fun TodayInsights.toTrendInputs() = TrendInputs(
    today = today,
    form = form,
    band = band,
    acwr = acwr,
    acwrFlag = acwrFlag,
    thisWeek = thisWeek.toTotals(),
    lastWeek = lastWeek.toTotals()
)

private fun WeeklyVolume.toTotals() = WeekTotals(distanceM, durationSec, load, runs)

/** Human-readable lines of what will be sent, for the "What Stride sends" card (labels from [res], AUD-034). */
fun CoachFacts.describe(res: Resources): List<Pair<String, String>> = buildList {
    fun add(@StringRes label: Int, value: Any?) {
        if (value != null) add(res.getString(label) to value.toString())
    }
    activity?.let { a ->
        add(R.string.coach_fact_date, a.date)
        add(R.string.coach_fact_sport, a.sport)
        add(R.string.coach_fact_distance, "${a.distance} $distanceUnit")
        add(R.string.coach_fact_duration, res.getString(R.string.coach_fact_minutes, a.durationMin.toString()))
        add(R.string.coach_fact_avg_pace, a.avgPace?.let { "$it /$distanceUnit" })
        add(R.string.coach_fact_avg_hr, a.avgHr?.let { res.getString(R.string.coach_fact_bpm, it.toString()) })
        add(R.string.coach_fact_load, a.load?.let { "$it (${a.loadMethod})" })
        add(R.string.coach_fact_intensity, a.intensityFactor)
        add(R.string.coach_fact_zone_minutes, a.hrZoneMinutes?.joinToString(" / "))
        add(R.string.coach_fact_vdot, a.vdot)
        add(R.string.coach_fact_efficiency, a.efficiencyFactor)
        add(R.string.coach_fact_decoupling, a.decouplingPct?.let { "$it%" })
    }
    fitness?.let { f ->
        add(R.string.coach_fact_date, f.date)
        add(R.string.coach_fact_ctl, f.ctl)
        add(R.string.coach_fact_atl, f.atl)
        add(R.string.coach_fact_tsb, f.tsb?.let { t -> "$t${f.formBand?.let { " · $it" }.orEmpty()}" })
        add(R.string.coach_fact_acwr, f.acwr)
        fun week(
            w: WeekFacts
        ) = res.getQuantityString(R.plurals.coach_fact_week, w.runs, "${w.distance} $distanceUnit", w.runs, w.load.toString())
        add(R.string.coach_fact_this_week, week(f.thisWeek))
        add(R.string.coach_fact_last_week, week(f.lastWeek))
        add(R.string.coach_fact_vdot, f.vdot)
    }
    plan?.let { p ->
        add(R.string.coach_fact_date, p.date)
        add(R.string.coach_fact_plan_week, res.getString(R.string.coach_fact_plan_week_value, p.week, p.weeksTotal, p.phase))
        add(R.string.coach_fact_vdot, p.vdot?.let { v -> describeVdot(res, v) })
        p.paces?.let { paces ->
            add(R.string.coach_fact_paces, paces.paces.joinToString(" · ") { "${it.zone} ${it.pace}" } + " ${paces.unit}")
        }
        p.today.forEach { s -> add(R.string.coach_fact_today, listOfNotNull(s.title, s.steps).joinToString(": ")) }
        if (p.adaptations.isNotEmpty()) add(R.string.coach_fact_adaptations, p.adaptations.joinToString("; "))
    }
}

private fun describeVdot(res: Resources, v: VdotFacts): String {
    val current = v.current ?: return res.getString(R.string.coach_fact_vdot_plan_only, v.planVdot.toString())
    return res.getString(R.string.coach_fact_vdot_value, current.toString(), v.source.orEmpty(), v.planVdot.toString())
}
