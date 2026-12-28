package org.stride.core.science.plan

import kotlin.math.abs
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.serialization.Serializable
import org.stride.core.science.model.Activity
import org.stride.core.science.model.AthleteProfile
import org.stride.core.science.model.IntensityLabel
import org.stride.core.science.model.PlanProgress
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanProgressEntry
import org.stride.core.science.model.PlanProgressOverride
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanProgressSummary
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.SportType
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.zones.PolarizedSeconds
import org.stride.core.science.zones.activityZoneSeconds

/*
 * Plan progress (PLAN-030): match completed activities to planned sessions. Mirrors
 * packages/core/src/coach/matching.ts (ported in PLAN-060).
 *
 * - A session can be matched by a run on its local date or one day either side (MATCH_WINDOW_DAYS). A race is
 *   run on its own day or not at all (#1280): it takes a run of its own local date only, a match made before that date
 *   is not kept, and marking it done before then has no effect.
 * - The closest pairing wins: the same day first, then the distance/duration closest to plan, then the closest
 *   intensity, then the earliest session.
 * - completed needs >= COMPLETED_MIN_RATIO of the planned distance or duration at the planned intensity or harder;
 *   anything else that matches is partial. A session whose day has ended with no match is missed; skipped is
 *   user-only.
 * - One activity fulfils at most one session and one session takes at most one activity; activities are
 *   deduplicated by id. Prior matches of pruned activities are kept. User overrides always win (but
 *   see the race above).
 *
 * The TS tie-breaks use `localeCompare` on dates, ISO instants and activity ids; those are ASCII here, so plain
 * `compareTo` orders them the same way.
 */

/** Days either side of a session's date that a run may still fulfil it. Engineering default from ENGINE-006 (#255). */
const val MATCH_WINDOW_DAYS = 1

/** Share of the planned distance or duration (whichever is higher) that counts as completed. Engineering default. */
const val COMPLETED_MIN_RATIO = 0.8

/** Least share of the planned distance or duration for a run to match the session at all. Engineering default. */
const val PARTIAL_MIN_RATIO = 0.4

/** Share of a session's time above easy at which it counts as moderate or hard. Engineering default. */
const val QUALITY_SHARE_MIN = 0.1

/** Credit a partial session gets in [summarizeProgress]'s adherence. Engineering default. */
const val PARTIAL_CREDIT = 0.5

/** Sport types that can fulfil a running session. Mirrors matching.ts#MATCHABLE_SPORTS. */
val MATCHABLE_SPORTS: Set<SportType> = setOf(SportType.RUN, SportType.TRAIL_RUN, SportType.TREADMILL_RUN)

/** The intensity ladder: 0 easy, 1 moderate, 2 hard. */
private const val EASY = 0
private const val MODERATE = 1
private const val HARD = 2

/** Step intensity -> ladder level (E and the recovery modes easy, M/T moderate, I/R hard). Mirrors matching.ts#STEP_LEVEL. */
val STEP_LEVEL: Map<StepIntensity, Int> = mapOf(
    StepIntensity.E to EASY,
    StepIntensity.JOG to EASY,
    StepIntensity.WALK to EASY,
    StepIntensity.REST to EASY,
    StepIntensity.M to MODERATE,
    StepIntensity.T to MODERATE,
    StepIntensity.I to HARD,
    StepIntensity.R to HARD
)

/** Intensity label -> ladder level (the label's step intensity). */
private val LABEL_LEVEL: Map<IntensityLabel, Int> = mapOf(
    IntensityLabel.E to EASY,
    IntensityLabel.M to MODERATE,
    IntensityLabel.T to MODERATE,
    IntensityLabel.I to HARD,
    IntensityLabel.R to HARD
)

/** Workout type -> ladder level, for sessions with no steps and no label. Mirrors matching.ts#TYPE_LEVEL. */
val TYPE_LEVEL: Map<WorkoutType, Int> = mapOf(
    WorkoutType.EASY to EASY,
    WorkoutType.LONG to EASY,
    WorkoutType.RECOVERY to EASY,
    WorkoutType.REST to EASY,
    WorkoutType.CROSS_TRAINING to EASY,
    WorkoutType.TEMPO to MODERATE,
    WorkoutType.THRESHOLD to MODERATE,
    WorkoutType.RACE to MODERATE,
    WorkoutType.INTERVAL to HARD,
    WorkoutType.REPETITION to HARD
)

/**
 * The ladder level of a split of time: hard when the hard share is at least [QUALITY_SHARE_MIN], else moderate when
 * the moderate + hard share is, else easy. No time at all is easy. Mirrors matching.ts#intensityLevelOf.
 */
fun intensityLevelOf(split: PolarizedSeconds): Int {
    val total = split.easy + split.moderate + split.hard
    return when {
        total <= 0 -> EASY
        split.hard / total >= QUALITY_SHARE_MIN -> HARD
        (split.moderate + split.hard) / total >= QUALITY_SHARE_MIN -> MODERATE
        else -> EASY
    }
}

/**
 * The planned intensity of a session: from its steps (time per step intensity) when it has any, else its label,
 * else its workout type. Mirrors matching.ts#plannedIntensityLevel.
 */
fun plannedIntensityLevel(session: WorkoutSuggestion): Int {
    val steps = session.steps
    if (!steps.isNullOrEmpty()) {
        var easy = 0.0
        var moderate = 0.0
        var hard = 0.0
        for ((intensity, amount) in sessionTotals(steps).byIntensity) {
            when (STEP_LEVEL.getValue(intensity)) {
                HARD -> hard += amount.durationSec
                MODERATE -> moderate += amount.durationSec
                else -> easy += amount.durationSec
            }
        }
        if (easy + moderate + hard > 0) return intensityLevelOf(PolarizedSeconds(easy, moderate, hard))
    }
    session.label?.let { return LABEL_LEVEL.getValue(it) }
    return TYPE_LEVEL.getValue(session.type)
}

/** The actual intensity of an activity, from its easy/moderate/hard seconds. Mirrors matching.ts#activityIntensityLevel. */
fun activityIntensityLevel(activity: Activity, profile: AthleteProfile): Int = intensityLevelOf(activityZoneSeconds(activity, profile))

/** A session key: `<date>.<index within the day>`, e.g. `2026-07-06.0`. Mirrors matching.ts#sessionKey. */
fun sessionKey(date: String, index: Int): String = "$date.$index"

/** One matchable planned session. Mirrors matching.ts#PlannedSession. */
@Serializable
data class PlannedSession(val key: String, val date: String, val index: Int, val session: WorkoutSuggestion)

/**
 * The plan's matchable sessions, by date then index: every dated session that is not a rest day. Mirrors
 * matching.ts#planSessions.
 */
fun planSessions(plan: TrainingPlan): List<PlannedSession> {
    val out = mutableListOf<PlannedSession>()
    for (week in plan.weeks) {
        for (day in week.days) {
            day.sessions.forEachIndexed { index, session ->
                val date = session.date ?: day.date
                if (date.isNullOrEmpty() || session.type == WorkoutType.REST) return@forEachIndexed
                val key = DateKeys.toDateKey(date)
                out += PlannedSession(sessionKey(key, index), key, index, session)
            }
        }
    }
    return out.sortedWith(compareBy<PlannedSession> { it.date }.thenBy { it.index })
}

/** The compact facts about an activity the matcher uses. Mirrors matching.ts#ActivityFacts. */
data class ActivityFacts(
    val id: String,
    /** Local date (YYYY-MM-DD). */
    val date: String,
    val startDate: String,
    val distanceM: Double,
    val durationSec: Double,
    /** Average pace (s/km, whole seconds); null with no distance. */
    val paceSecPerKm: Double?,
    val level: Int
)

/** Mirrors matching.ts#activityFacts. */
fun activityFacts(activity: Activity, profile: AthleteProfile): ActivityFacts {
    val distanceM = jsRound(activity.distance)
    val durationSec = jsRound(activity.movingTime)
    return ActivityFacts(
        id = activity.id,
        date = DateKeys.toDateKey(activity.startDateLocal ?: activity.startDate),
        startDate = activity.startDate,
        distanceM = distanceM,
        durationSec = durationSec,
        paceSecPerKm = if (distanceM > 0 && durationSec > 0) jsRound(durationSec / (distanceM / 1000)) else null,
        level = activityIntensityLevel(activity, profile)
    )
}

/**
 * How much of a session a run covered: the higher of actual / planned distance and actual / planned duration. A
 * session with neither target counts any run as fully covered (1). Mirrors matching.ts#coverageRatio.
 */
fun coverageRatio(session: WorkoutSuggestion, distanceM: Double, durationSec: Double): Double {
    val ratios = buildList {
        session.targetDistanceM?.takeIf { it > 0 }?.let { add(distanceM / it) }
        session.targetDurationSec?.takeIf { it > 0 }?.let { add(durationSec / it) }
    }
    return ratios.maxOrNull() ?: 1.0
}

/** The result of pairing one activity with one session. Mirrors matching.ts#SessionMatch. */
@Serializable
data class SessionMatch(
    val key: String,
    /** completed or partial. */
    val status: PlanSessionStatus,
    /** [coverageRatio] of the pair. */
    val ratio: Double,
    /** Days between the run and the session (0 or 1). */
    val dayGap: Int,
    val plannedLevel: Int,
    val actualLevel: Int
)

private class Candidate(val planned: PlannedSession, val facts: ActivityFacts, val match: SessionMatch)

private fun PlannedSession.isRace(): Boolean = session.type == WorkoutType.RACE

/** Score one activity against one session; null when it cannot fulfil it. */
private fun pairActivity(facts: ActivityFacts, planned: PlannedSession): SessionMatch? {
    val dayGap = abs(DateKeys.daysBetween(planned.date, facts.date))
    // A jog on the day before a race is not the race (#1280).
    if (dayGap > (if (planned.isRace()) 0 else MATCH_WINDOW_DAYS)) return null
    val ratio = coverageRatio(planned.session, facts.distanceM, facts.durationSec)
    if (ratio < PARTIAL_MIN_RATIO) return null
    val plannedLevel = plannedIntensityLevel(planned.session)
    // A race run to the end, on its day, is done whatever its heart rate or pace says (#1164).
    val finished = planned.isRace() &&
        facts.distanceM >= COMPLETED_MIN_RATIO * (planned.session.targetDistanceM ?: Double.POSITIVE_INFINITY)
    val hardEnough = finished || facts.level >= plannedLevel
    val status = if (ratio >= COMPLETED_MIN_RATIO && hardEnough) PlanSessionStatus.COMPLETED else PlanSessionStatus.PARTIAL
    return SessionMatch(planned.key, status, ratio, dayGap, plannedLevel, facts.level)
}

private fun sign(d: Double): Int = if (d < 0) {
    -1
} else if (d > 0) {
    1
} else {
    0
}

/**
 * Tie-break order of candidate pairs: same day first, then coverage closest to 100%, then the closest intensity,
 * then the earliest session, then the earliest activity.
 */
private val PAIR_ORDER: Comparator<Candidate> = Comparator { a, b ->
    val byGap = a.match.dayGap - b.match.dayGap
    if (byGap != 0) return@Comparator byGap
    val byRatio = sign(abs(1 - a.match.ratio) - abs(1 - b.match.ratio))
    if (byRatio != 0) return@Comparator byRatio
    val byLevel = abs(a.match.plannedLevel - a.match.actualLevel) - abs(b.match.plannedLevel - b.match.actualLevel)
    if (byLevel != 0) return@Comparator byLevel
    compareValuesBy(a, b, { it.planned.date }, { it.planned.index }, { it.facts.startDate }, { it.facts.id })
}

/**
 * The session one activity fulfils among [sessions], or null: the same rules and tie-breaks as [matchPlan], for one
 * running activity on its own. Mirrors matching.ts#matchActivityToSession.
 */
fun matchActivityToSession(activity: Activity, sessions: List<PlannedSession>, profile: AthleteProfile): SessionMatch? {
    if (activity.sportType !in MATCHABLE_SPORTS) return null
    val facts = activityFacts(activity, profile)
    return sessions.mapNotNull { planned -> pairActivity(facts, planned)?.let { Candidate(planned, facts, it) } }
        .sortedWith(PAIR_ORDER)
        .firstOrNull()?.match
}

/**
 * A race was marked done before its day (#1280), as [asOfDate] or the mark's own time tells. `setAt` can be in UTC: the race's
 * day starts nowhere before 10:00 UTC on the day before (UTC+14), so a mark from before then is surely early.
 * Mirrors matching.ts#markedDoneEarly.
 */
private fun PlannedSession.markedDoneEarly(override: PlanProgressOverride, asOfDate: String): Boolean {
    if (!isRace() || override.action != PlanProgressAction.DONE) return false
    return asOfDate < date || override.setAt < "${DateKeys.addDays(date, -1)}T10:00"
}

/**
 * Whether [override] marks a race of [plan] done before its day, as of [asOf] (ISO). [matchPlan] drops such a mark, so callers
 * refuse it before it replaces the runner's saved mark. Mirrors matching.ts#markedTooEarly.
 */
fun markedTooEarly(plan: TrainingPlan, override: PlanProgressOverride, asOf: String): Boolean =
    planSessions(plan).firstOrNull { it.key == override.key }?.markedDoneEarly(override, DateKeys.toDateKey(asOf)) == true

/** Options of [matchPlan]. Mirrors matching.ts#MatchPlanOptions. */
@Serializable
data class MatchPlanOptions(
    /** The athlete's anchors, for each activity's intensity. Default: no anchors (all easy). */
    val profile: AthleteProfile? = null,
    /** The stored progress, so matches of already-pruned activities are kept. */
    val prior: PlanProgress? = null,
    /** Activities deleted upstream: their kept matches are dropped. */
    val removedActivityIds: List<String>? = null
)

private fun isReleased(action: PlanProgressAction?) = action == PlanProgressAction.SKIPPED || action == PlanProgressAction.UNLINK

/**
 * Match a plan's sessions to activities as of [asOf] (ISO). [overrides] are the user's; one per key (the latest
 * setAt wins) and only keys of this plan count. Deterministic, and feeding the output back as `prior` with the same
 * activities gives it again. Mirrors matching.ts#matchPlan.
 */
@Suppress("CyclomaticComplexMethod", "LongMethod") // mirrors the TS function step for step
fun matchPlan(
    plan: TrainingPlan,
    activities: List<Activity>,
    overrides: List<PlanProgressOverride>,
    asOf: String,
    options: MatchPlanOptions = MatchPlanOptions()
): PlanProgress {
    val profile = options.profile ?: AthleteProfile()
    val asOfDate = DateKeys.toDateKey(asOf)
    val sessions = planSessions(plan)
    val keys = sessions.map { it.key }.toSet()

    val overrideByKey = LinkedHashMap<String, PlanProgressOverride>()
    for (o in overrides.sortedBy { it.setAt }) {
        if (o.key in keys) overrideByKey[o.key] = o
    }
    // Dropped, not only passed over: it must not take effect by itself on the race's day.
    for (s in sessions) {
        if (overrideByKey[s.key]?.let { s.markedDoneEarly(it, asOfDate) } == true) overrideByKey.remove(s.key)
    }
    val races = sessions.filter { it.isRace() }.associate { it.key to it.date }

    // A race's match dated before the race was some other run's.
    fun matchedEarly(e: PlanProgressEntry): Boolean = e.matchedAt?.let { DateKeys.toDateKey(it) < races[e.key].orEmpty() } == true

    // Deduplicate by id (the last copy wins) and keep running activities only.
    val byId = LinkedHashMap<String, Activity>()
    for (a in activities) if (a.sportType in MATCHABLE_SPORTS) byId[a.id] = a
    val removed = options.removedActivityIds.orEmpty().toSet()

    val prior = options.prior?.takeIf { it.planId == plan.id }
    val priorByKey = prior?.entries.orEmpty().associateBy { it.key }

    // Kept matches: the activity is gone from the input (pruned) but was not deleted upstream, and no skip/unlink
    // override has released the session.
    val kept = LinkedHashMap<String, PlanProgressEntry>()
    for (e in prior?.entries.orEmpty()) {
        val id = e.activityId ?: continue
        val pruned = id !in byId && id !in removed && !matchedEarly(e)
        if (e.key in keys && pruned && !isReleased(overrideByKey[e.key]?.action)) kept[e.key] = e
    }

    val eligible = sessions.filter { it.key !in kept && !isReleased(overrideByKey[it.key]?.action) }
    val facts = byId.values.map { activityFacts(it, profile) }
    val pairs = facts.flatMap { f -> eligible.mapNotNull { planned -> pairActivity(f, planned)?.let { Candidate(planned, f, it) } } }
        .sortedWith(PAIR_ORDER)

    val matched = LinkedHashMap<String, Candidate>()
    val usedActivities = mutableSetOf<String>()
    for (p in pairs) {
        if (p.planned.key in matched || p.facts.id in usedActivities) continue
        matched[p.planned.key] = p
        usedActivities += p.facts.id
    }

    val entries = mutableListOf<PlanProgressEntry>()
    for (s in sessions) {
        val action = overrideByKey[s.key]?.action
        val base = PlanProgressEntry(
            key = s.key,
            date = s.date,
            index = s.index,
            status = PlanSessionStatus.MISSED,
            source = PlanProgressSource.MATCHER
        )
        if (action == PlanProgressAction.SKIPPED) {
            entries += base.copy(status = PlanSessionStatus.SKIPPED, source = PlanProgressSource.USER)
            continue
        }
        val hit = matched[s.key]
        val entry = kept[s.key] ?: hit?.let { h ->
            val previous = priorByKey[s.key]?.takeUnless(::matchedEarly)
            val previousMatchedAt = previous?.matchedAt?.takeIf { previous.activityId == h.facts.id && it.isNotEmpty() }
            base.copy(
                status = h.match.status,
                activityId = h.facts.id,
                actualDistanceM = h.facts.distanceM,
                actualDurationSec = h.facts.durationSec,
                actualPaceSecPerKm = h.facts.paceSecPerKm,
                matchedAt = previousMatchedAt ?: asOf,
                source = PlanProgressSource.MATCHER
            )
        }
        when {
            action == PlanProgressAction.DONE ->
                entries += (entry ?: base).copy(status = PlanSessionStatus.COMPLETED, source = PlanProgressSource.USER)

            entry != null -> entries += entry

            s.date < asOfDate -> entries += base
        }
    }

    return PlanProgress(
        planId = plan.id,
        updatedAt = asOf,
        entries = entries,
        overrides = overrideByKey.values.sortedBy { it.key }
    )
}

/**
 * Session counts for [progress] against [plan] as of [asOf]. pending is every matchable session with no decided
 * status yet. Adherence is (completed + PARTIAL_CREDIT x partial) / decided sessions, as a whole percent.
 * Mirrors matching.ts#summarizeProgress.
 */
fun summarizeProgress(plan: TrainingPlan, progress: PlanProgress?, asOf: String): PlanProgressSummary {
    val sessions = planSessions(plan)
    val keys = sessions.map { it.key }.toSet()
    val entries = if (progress?.planId == plan.id) progress.entries.filter { it.key in keys } else emptyList()
    fun count(status: PlanSessionStatus) = entries.count { it.status == status }
    val completed = count(PlanSessionStatus.COMPLETED)
    val partial = count(PlanSessionStatus.PARTIAL)
    val missed = count(PlanSessionStatus.MISSED)
    val skipped = count(PlanSessionStatus.SKIPPED)
    val decided = completed + partial + missed + skipped
    return PlanProgressSummary(
        planId = plan.id,
        asOf = DateKeys.toDateKey(asOf),
        total = sessions.size,
        completed = completed,
        partial = partial,
        missed = missed,
        skipped = skipped,
        pending = sessions.size - decided,
        adherencePct = if (decided > 0) jsRound(100 * (completed + PARTIAL_CREDIT * partial) / decided) else null
    )
}

/** The Monday on or before [date] (YYYY-MM-DD). Mirrors matching.ts#mondayOnOrBefore. */
fun mondayOnOrBefore(date: String): String {
    val key = DateKeys.toDateKey(date)
    val weekday = LocalDate.parse(key).dayOfWeek.isoDayNumber // 1 = Monday ... 7 = Sunday
    return DateKeys.addDays(key, -(weekday - 1))
}
