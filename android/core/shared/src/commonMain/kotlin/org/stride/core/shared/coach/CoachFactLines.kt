package org.stride.core.shared.coach

import kotlinx.serialization.Serializable

/*
 * The "What Stride sends" list (IOS-051): one line per value in the FACTS, in Android's `CoachFacts.describe` order,
 * with the values as the FACTS hold them. Each app puts its own label (Android resources, the iOS String Catalog)
 * around [CoachFactLine.values]; neither formats a number itself, so the list shows exactly what is sent.
 */

/** One row of the list: a label [key] (`distance`, `this_week`…) and the FACTS values it shows, as text. */
@Serializable
data class CoachFactLine(val key: String, val values: List<String>)

/** Line keys. Each app maps them to its own label and value format. */
object CoachFactKey {
    const val DATE = "date"
    const val SPORT = "sport"

    /** values: distance, unit. */
    const val DISTANCE = "distance"

    /** values: minutes. */
    const val DURATION = "duration"

    /** values: pace, unit. */
    const val AVG_PACE = "avg_pace"

    /** values: bpm. */
    const val AVG_HR = "avg_hr"

    /** values: load, method (the method is left out when unknown). */
    const val LOAD = "load"
    const val INTENSITY = "intensity"

    /** values: the zone minutes, one per zone. */
    const val ZONE_MINUTES = "zone_minutes"
    const val VDOT = "vdot"
    const val EFFICIENCY = "efficiency"

    /** values: percent. */
    const val DECOUPLING = "decoupling"
    const val CTL = "ctl"
    const val ATL = "atl"

    /** values: TSB, then the form band when known. */
    const val TSB = "tsb"
    const val ACWR = "acwr"

    /** values: distance, unit, runs, load. */
    const val THIS_WEEK = "this_week"

    /** values: distance, unit, runs, load. */
    const val LAST_WEEK = "last_week"

    /** values: week, weeks in the plan, phase. */
    const val PLAN_WEEK = "plan_week"

    /** values: current VDOT, its source, the plan's VDOT. */
    const val PLAN_VDOT = "plan_vdot"

    /** values: the plan's VDOT (no current VDOT is known). */
    const val PLAN_VDOT_ONLY = "plan_vdot_only"

    /** values: one "zone pace" per zone, then the unit. */
    const val PACES = "paces"

    /** values: the session title, then its steps when it has some. */
    const val TODAY = "today"

    /** values: one per adaptation. */
    const val ADAPTATIONS = "adaptations"

    /** values: the planned session's title, then its steps, when today shows another one. */
    const val PLANNED_TODAY = "planned_today"

    /** values: one per reason. */
    const val TODAY_REASONS = "today_reasons"

    /** values: the metric id (`form`, `loadRatio`…); each app shows the metric's own name (NAV-033). */
    const val METRIC = "metric"

    /** values: the value (a time or pace as m:ss), then its unit key. */
    const val METRIC_VALUE = "metric_value"

    /** values: the status word ("Building"). */
    const val METRIC_STATUS = "metric_status"

    /** values: from, to, days. */
    const val METRIC_CHANGE = "metric_change"

    /** values: first day, last day, then the series' first, last, lowest and highest values. */
    const val METRIC_SERIES = "metric_series"

    /** values: why there is no value (`noReadings`…). */
    const val METRIC_NO_DATA = "metric_no_data"

    /** values: the page's "What it means" text. */
    const val METRIC_MEANING = "metric_meaning"
}

/** The lines of [facts], in the order Android's "What Stride sends" card shows them. */
@Suppress("CyclomaticComplexMethod", "LongMethod") // one line per FACTS field, by design
fun coachFactLines(facts: CoachFacts): List<CoachFactLine> = buildList {
    fun line(key: String, vararg values: Any?) {
        if (values.firstOrNull() != null) add(CoachFactLine(key, values.filterNotNull().map { it.toString() }))
    }
    val unit = facts.distanceUnit
    facts.activity?.let { a ->
        line(CoachFactKey.DATE, a.date)
        line(CoachFactKey.SPORT, a.sport)
        line(CoachFactKey.DISTANCE, a.distance, unit)
        line(CoachFactKey.DURATION, a.durationMin)
        line(CoachFactKey.AVG_PACE, a.avgPace, unit)
        line(CoachFactKey.AVG_HR, a.avgHr)
        line(CoachFactKey.LOAD, a.load, a.loadMethod)
        line(CoachFactKey.INTENSITY, a.intensityFactor)
        a.hrZoneMinutes?.let { add(CoachFactLine(CoachFactKey.ZONE_MINUTES, it.map(Double::toString))) }
        line(CoachFactKey.VDOT, a.vdot)
        line(CoachFactKey.EFFICIENCY, a.efficiencyFactor)
        line(CoachFactKey.DECOUPLING, a.decouplingPct)
    }
    facts.fitness?.let { f ->
        line(CoachFactKey.DATE, f.date)
        line(CoachFactKey.CTL, f.ctl)
        line(CoachFactKey.ATL, f.atl)
        line(CoachFactKey.TSB, f.tsb, f.formBand)
        line(CoachFactKey.ACWR, f.acwr)
        line(CoachFactKey.THIS_WEEK, f.thisWeek.distance, unit, f.thisWeek.runs, f.thisWeek.load)
        line(CoachFactKey.LAST_WEEK, f.lastWeek.distance, unit, f.lastWeek.runs, f.lastWeek.load)
        line(CoachFactKey.VDOT, f.vdot)
    }
    facts.plan?.let { p ->
        line(CoachFactKey.DATE, p.date)
        line(CoachFactKey.PLAN_WEEK, p.week, p.weeksTotal, p.phase)
        p.vdot?.let { v ->
            if (v.current != null) {
                line(CoachFactKey.PLAN_VDOT, v.current, v.source.orEmpty(), v.planVdot)
            } else {
                line(CoachFactKey.PLAN_VDOT_ONLY, v.planVdot)
            }
        }
        p.paces?.let { paces ->
            add(CoachFactLine(CoachFactKey.PACES, paces.paces.map { "${it.zone} ${it.pace}" } + paces.unit))
        }
        p.today.forEach { s -> line(CoachFactKey.TODAY, s.title, s.steps) }
        p.plannedToday?.forEach { s -> line(CoachFactKey.PLANNED_TODAY, s.title, s.steps) }
        p.todayReasons?.let { add(CoachFactLine(CoachFactKey.TODAY_REASONS, it)) }
        if (p.adaptations.isNotEmpty()) add(CoachFactLine(CoachFactKey.ADAPTATIONS, p.adaptations))
    }
    facts.metric?.let { m ->
        line(CoachFactKey.METRIC, m.metric)
        line(CoachFactKey.DATE, m.asOf)
        m.value?.let { v -> line(CoachFactKey.METRIC_VALUE, m.valueText ?: v, m.unit) }
        line(CoachFactKey.METRIC_STATUS, m.statusWord)
        m.change?.let { c -> line(CoachFactKey.METRIC_CHANGE, c.from, c.to, c.days) }
        // A series with points has all four values; one without has none to show.
        m.series?.takeIf { it.points > 0 }?.let { s ->
            line(CoachFactKey.METRIC_SERIES, s.from, s.to, s.first, s.last, s.lowest, s.highest)
        }
        line(CoachFactKey.METRIC_NO_DATA, m.noDataReason)
        line(CoachFactKey.METRIC_MEANING, m.explanation)
    }
}
