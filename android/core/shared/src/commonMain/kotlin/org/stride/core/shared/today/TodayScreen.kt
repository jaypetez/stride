package org.stride.core.shared.today

import kotlinx.serialization.Serializable
import org.stride.core.model.DailyWellness
import org.stride.core.science.model.WorkoutSuggestion

/*
 * The Today screen as display text (IOS-041): every number formatted as Android's feature:today formats it, so the
 * iOS view only lays the strings out. Labels ("Fitness", "Resting HR", "Zone %d") are the apps' own localized words;
 * the values, engine sentences and enum names come from here.
 */

/** Form (TSB) with its band; null [tsb] = not enough history yet. */
data class TodayFormCard(
    /** The day the form is for (YYYY-MM-DD); null with no history. */
    val date: String?,
    /** "+3", "−12" or "0". */
    val tsb: String?,
    /** The FormBand name: FRESH, NEUTRAL, PRODUCTIVE or OVERREACHING. */
    val band: String?,
    /** Fitness (CTL) and fatigue (ATL), whole numbers. */
    val ctl: String?,
    val atl: String?
)

/** Readiness (RACE-024): the 0..100 score, its level (HIGH, MODERATE, LOW, UNKNOWN) and why, resting HR first. */
data class TodayReadinessCard(val score: Int, val level: String, val reasons: List<String>)

/** One target of the next workout: [kind] is time, distance, pace or hr ([value] is the zone number for hr). */
data class TodayTarget(val kind: String, val value: String)

/** The next workout (MVP-017). */
data class TodayWorkoutCard(
    /** The type as Android shows it: "Easy", "Long", "Intervals"... */
    val typeName: String,
    val title: String,
    val sessionDescription: String,
    val targets: List<TodayTarget>,
    val rationale: String
)

/** Today's planned session after the adaptation rules (PLAN-064); see [TodayPlan]. */
data class TodayPlanCard(
    val sessions: List<String>,
    val planned: List<String>,
    val deferredTitle: String?,
    /** The day the session moved to (YYYY-MM-DD); null: eased, not moved. */
    val deferredTo: String?,
    /** Why it moved: readiness's first reason, or null for the apps' "readiness is low". */
    val deferredWhy: String?,
    val reasons: List<String>,
    val halted: Boolean,
    /** Every session in [sessions] was run before a check-in held the day: say so, do not offer it. */
    val alreadyRun: Boolean,
    /** What to say in place of today's race while a check-in holds it; null when there is no race to hold. */
    val noRace: String?
)

/** The last run: the app formats [startEpochSec] in [timeZone] as a day and time. */
@Serializable
data class TodayRunCard(
    val activityId: Long,
    val name: String,
    val startEpochSec: Long,
    val timeZone: String?,
    val distance: String,
    val time: String,
    val pace: String,
    /** Null before the recompute has run. (Not `load`: that is an NSObject class method for the iOS bridge.) */
    val runLoad: String?
)

/** One row of the week table: this week, last week and the change. */
data class TodayWeekRow(val current: String, val previous: String, val change: String)

/** This week against last week. */
data class TodayWeekCard(
    /** "km" or "mi", for the distance row's label. */
    val distanceUnit: String,
    val distance: TodayWeekRow,
    val time: TodayWeekRow,
    /** The load row (not `load`, as [TodayRunCard.runLoad]). */
    val weekLoad: TodayWeekRow,
    val runs: TodayWeekRow
)

/**
 * One wellness tile: [kind] is restingHr, hrv, sleep, bodyBattery or stress. [caption] is the HRV status ("Balanced"),
 * the sleep score or Body Battery's low, as a number the app puts in its own words.
 */
@Serializable
data class TodayWellnessTile(val kind: String, val value: String, val caption: String?)

/** The newest wellness day's tiles. */
@Serializable
data class TodayWellnessSection(val date: String, val tiles: List<TodayWellnessTile>)

/** Everything Today shows, as text (IOS-041). */
data class TodayScreenModel(
    val today: String,
    /** No runs and no form yet: the empty state instead of the cards. */
    val isEmpty: Boolean,
    val form: TodayFormCard,
    val readiness: TodayReadinessCard?,
    val nextWorkout: TodayWorkoutCard?,
    /** A plan is saved: the plan card and the check-in entry show. */
    val hasPlan: Boolean,
    val plan: TodayPlanCard?,
    val lastRun: TodayRunCard?,
    val week: TodayWeekCard,
    /** Null without wellness data, or when the newest day has no tile to show. */
    val wellness: TodayWellnessSection?
)

/** [data] as Today's text, in miles when [imperial]. */
fun todayScreen(data: TodayData, imperial: Boolean): TodayScreenModel {
    val f = TodayFormat
    val form = data.form
    return TodayScreenModel(
        today = data.today,
        isEmpty = data.isEmpty,
        form = TodayFormCard(
            date = form?.date,
            tsb = form?.let { f.signed(it.tsb) },
            band = data.band?.name,
            ctl = form?.let { f.number(it.ctl, 0) },
            atl = form?.let { f.number(it.atl, 0) }
        ),
        readiness = data.readiness?.let { TodayReadinessCard(it.score, it.level.name, it.reasons) },
        nextWorkout = data.nextWorkout?.let { workoutCard(it, imperial) },
        hasPlan = data.hasPlan,
        plan = data.plan?.let { p ->
            TodayPlanCard(
                sessions = p.sessions,
                planned = p.planned,
                deferredTitle = p.deferredTitle,
                deferredTo = p.deferredTo,
                deferredWhy = (data.recovery?.reasons ?: data.readiness?.reasons)?.firstOrNull(),
                reasons = p.reasons,
                halted = p.halted,
                alreadyRun = p.alreadyRun,
                noRace = NO_RACE_FOR_NOW.takeIf { p.raceHeld }
            )
        },
        lastRun = data.lastRun?.let { run ->
            val a = run.activity
            TodayRunCard(
                activityId = a.id,
                name = a.name,
                startEpochSec = a.startEpochSec,
                timeZone = a.timeZone,
                distance = f.distanceWithUnit(a.distanceM, imperial),
                time = f.duration(a.movingTimeSec ?: a.durationSec),
                pace = f.paceWithUnit(a.avgSpeedMps, imperial),
                runLoad = run.load?.let { f.number(it, 0) }
            )
        },
        week = weekCard(data.thisWeek, data.lastWeek, imperial),
        wellness = data.wellness?.let(::wellnessSection)
    )
}

private fun workoutCard(w: WorkoutSuggestion, imperial: Boolean): TodayWorkoutCard {
    val f = TodayFormat
    val targets = buildList {
        w.targetDurationSec?.let { add(TodayTarget("time", f.durationShort(it))) }
        w.targetDistanceM?.let { add(TodayTarget("distance", f.distanceWithUnit(it, imperial, 1))) }
        w.targetPaceSecPerKm?.let { add(TodayTarget("pace", "${f.paceFromSecPerKm(it, imperial)} ${f.paceUnit(imperial)}")) }
        w.targetHrZone?.let { add(TodayTarget("hr", it.toString())) }
    }
    return TodayWorkoutCard(
        typeName = w.type.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() },
        title = w.title,
        sessionDescription = w.description,
        targets = targets,
        rationale = w.rationale
    )
}

private fun weekCard(thisWeek: TodayVolume, lastWeek: TodayVolume, imperial: Boolean): TodayWeekCard {
    val f = TodayFormat
    return TodayWeekCard(
        distanceUnit = f.distanceUnit(imperial),
        distance = TodayWeekRow(
            f.distance(thisWeek.distanceM, imperial, 1),
            f.distance(lastWeek.distanceM, imperial, 1),
            f.signedDistance(thisWeek.distanceM - lastWeek.distanceM, imperial)
        ),
        time = TodayWeekRow(
            f.durationShort(thisWeek.durationSec),
            f.durationShort(lastWeek.durationSec),
            f.signedDurationShort(thisWeek.durationSec - lastWeek.durationSec)
        ),
        weekLoad = TodayWeekRow(
            f.number(thisWeek.load, 0),
            f.number(lastWeek.load, 0),
            f.signed(thisWeek.load - lastWeek.load)
        ),
        runs = TodayWeekRow(
            thisWeek.runs.toString(),
            lastWeek.runs.toString(),
            f.signed((thisWeek.runs - lastWeek.runs).toDouble())
        )
    )
}

/** Android feature:today `WellnessSection`'s tiles, in its order; null when none has a value. */
private fun wellnessSection(w: DailyWellness): TodayWellnessSection? {
    val f = TodayFormat
    val tiles = buildList {
        w.restingHr?.let { add(TodayWellnessTile("restingHr", it.toString(), null)) }
        w.hrvLastNightMs?.let {
            val status = w.hrvStatus?.lowercase()?.replaceFirstChar { c -> c.uppercase() }
            add(TodayWellnessTile("hrv", f.number(it, 0), status))
        }
        w.sleepSec?.let { add(TodayWellnessTile("sleep", f.durationShort(it.toDouble()), w.sleepScore?.toString())) }
        if (w.bodyBatteryHigh != null || w.bodyBatteryLow != null) {
            add(TodayWellnessTile("bodyBattery", w.bodyBatteryHigh?.toString() ?: TodayFormat.MISSING, w.bodyBatteryLow?.toString()))
        }
        w.stressAvg?.let { add(TodayWellnessTile("stress", it.toString(), null)) }
    }
    return if (tiles.isEmpty()) null else TodayWellnessSection(w.date, tiles)
}
