package org.stride.core.science.vdot

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.DailyLoad
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.jsString
import org.stride.core.science.util.toFixed
import org.stride.core.science.util.toFixedString

/*
 * PLAN-003: one authoritative "current VDOT" with provenance (DRF4 ch. 2, 5, 9, 10, 16). Mirrors
 * packages/core/src/science/vdot-resolver.ts; the window constants carry the same citations there. Every reason and
 * note string is part of the contract (contracts/science-golden/vdot-resolver.json).
 */

const val VDOT_MIN_DISTANCE_M = 1500.0
const val VDOT_MAX_DISTANCE_M = 44_300.0
const val VDOT_MIN_DURATION_SEC = 210.0
const val VDOT_MAX_DURATION_SEC = 18_000.0
const val VDOT_FRESH_MAX_DAYS = 56
const val VDOT_STALE_MAX_DAYS = 112
const val VDOT_MARATHON_GOAL_MIN_M = 42_195.0
const val VDOT_MARATHON_SOURCE_MIN_M = 9_900.0
const val VDOT_BREAK_MIN_DAYS = 6

/** Where a current VDOT came from, most trusted first. Mirrors vdot-resolver.ts#VdotSource. */
@Serializable
enum class VdotSource {
    @SerialName("race")
    RACE,

    @SerialName("time_trial")
    TIME_TRIAL,

    @SerialName("profile")
    PROFILE,

    @SerialName("training")
    TRAINING
}

/** Mirrors vdot-resolver.ts#VdotFreshness. */
@Serializable
enum class VdotFreshness {
    @SerialName("fresh")
    FRESH,

    @SerialName("stale")
    STALE,

    @SerialName("expired")
    EXPIRED
}

/** Why a candidate was not used. Mirrors vdot-resolver.ts#VdotRejection. */
@Serializable
enum class VdotRejection {
    @SerialName("not_a_race")
    NOT_A_RACE,

    @SerialName("untrusted_pace")
    UNTRUSTED_PACE,

    @SerialName("future")
    FUTURE,

    @SerialName("distance_out_of_range")
    DISTANCE_OUT_OF_RANGE,

    @SerialName("duration_out_of_range")
    DURATION_OUT_OF_RANGE,

    @SerialName("invalid_conditions")
    INVALID_CONDITIONS,

    @SerialName("shorter_than_10k_for_marathon")
    SHORTER_THAN_10K_FOR_MARATHON,

    @SerialName("time_trial_below_race")
    TIME_TRIAL_BELOW_RACE,

    @SerialName("lower_vdot")
    LOWER_VDOT,

    @SerialName("expired")
    EXPIRED,

    @SerialName("superseded")
    SUPERSEDED
}

/** A race result as the resolver reads it. Mirrors vdot-resolver.ts#VdotRaceInput. */
@Serializable
data class VdotRaceInput(
    val activityId: String,
    val date: String,
    val distance: Double,
    val movingTime: Double,
    val vdot: Double,
    val isRace: Boolean,
    val altitudeM: Double? = null,
    val tempC: Double? = null,
    val dewPointC: Double? = null
)

/** A time trial (distance and time). Mirrors packages/schemas/src/race.ts#TimeTrial. */
@Serializable
data class VdotTimeTrial(
    val id: String,
    val date: String,
    val distanceM: Double,
    val timeSec: Double,
    val altitudeM: Double? = null,
    val tempC: Double? = null,
    val dewPointC: Double? = null
)

/** The profile's VDOT and the day it was set. */
@Serializable
data class VdotProfileInput(val vdot: Double? = null, val updatedAt: String? = null)

/** The daily-load fields the break factor reads. Mirrors `Pick<DailyLoad, 'date' | 'durationSec'>`. */
@Serializable
data class TrainingDay(val date: String, val durationSec: Double)

/** The break-factor view of a daily load. */
fun DailyLoad.toTrainingDay(): TrainingDay = TrainingDay(date, durationSec)

/** Mirrors vdot-resolver.ts#ResolveVdotInput. */
@Serializable
data class ResolveVdotInput(
    val asOf: String,
    val races: List<VdotRaceInput> = emptyList(),
    val timeTrials: List<VdotTimeTrial> = emptyList(),
    val profile: VdotProfileInput? = null,
    val trainingVdot: Double? = null,
    val goalDistanceM: Double? = null,
    val dailyLoads: List<TrainingDay> = emptyList(),
    val crossTraining: Boolean = false
)

/** Mirrors vdot-resolver.ts#VdotCandidate. */
@Serializable
data class VdotCandidate(
    val source: VdotSource,
    val sourceRef: String,
    val date: String?,
    val ageDays: Int?,
    val distanceM: Double?,
    val timeSec: Double?,
    val raw: Double,
    val normalized: Double,
    val used: Boolean,
    val rejection: VdotRejection?,
    val reason: String
)

/** Mirrors vdot-resolver.ts#VdotResolverAdjustment `kind`. */
@Serializable
enum class VdotAdjustmentKind {
    @SerialName("altitude")
    ALTITUDE,

    @SerialName("heat")
    HEAT,

    @SerialName("detraining")
    DETRAINING
}

/** Mirrors vdot-resolver.ts#VdotResolverAdjustment. */
@Serializable
data class VdotResolverAdjustment(
    val kind: VdotAdjustmentKind,
    val applied: Boolean,
    val factor: Double? = null,
    val gapDays: Int? = null,
    val addedSec: Double? = null,
    val note: String
)

/** Mirrors vdot-resolver.ts#VdotResolution. */
@Serializable
data class VdotResolution(
    val vdot: Double?,
    val raw: Double?,
    val source: VdotSource?,
    val sourceRef: String?,
    val ageDays: Int?,
    val freshness: VdotFreshness?,
    val underestimate: Boolean,
    val adjustments: List<VdotResolverAdjustment>,
    val candidates: List<VdotCandidate>,
    val reasons: List<String>
)

private fun r1(x: Double): Double = toFixed(x, 1)

/** `fresh` up to 56 days, `stale` to 112, `expired` beyond. Mirrors vdot-resolver.ts#vdotFreshness. */
fun vdotFreshness(ageDays: Int): VdotFreshness = when {
    ageDays <= VDOT_FRESH_MAX_DAYS -> VdotFreshness.FRESH
    ageDays <= VDOT_STALE_MAX_DAYS -> VdotFreshness.STALE
    else -> VdotFreshness.EXPIRED
}

/** A candidate being judged: the mutable twin of [VdotCandidate] with the unrounded values. */
private class Work(
    val source: VdotSource,
    val sourceRef: String,
    val date: String?,
    val ageDays: Int?,
    val distanceM: Double?,
    val timeSec: Double?,
    raw: Double
) {
    var norm: Double = raw
    val rawFull: Double = raw
    var normalized: Double = r1(maxOf(0.0, raw))
    var used = false
    var rejection: VdotRejection? = null
    var reason = ""
    var conditions: List<VdotResolverAdjustment> = emptyList()

    fun reject(r: VdotRejection, why: String) {
        rejection = r
        reason = why
    }

    fun candidate() = VdotCandidate(
        source, sourceRef, date, ageDays, distanceM, timeSec, r1(maxOf(0.0, rawFull)), normalized, used, rejection, reason
    )
}

private data class Conditions(val altitudeM: Double?, val tempC: Double?, val dewPointC: Double?)

@Suppress("LongParameterList") // mirrors vdot-resolver.ts#performance
private fun performance(
    source: VdotSource,
    ref: String,
    date: String,
    distanceM: Double,
    timeSec: Double,
    raw: Double,
    asOfKey: String,
    conditions: Conditions
): Work {
    val ageDays = DateKeys.daysBetween(date, asOfKey)
    val w = Work(source, ref, date, ageDays, distanceM, timeSec, raw)
    when {
        ageDays < 0 -> w.reject(VdotRejection.FUTURE, "Dated $date, after the reference day.")

        !(distanceM >= VDOT_MIN_DISTANCE_M && distanceM <= VDOT_MAX_DISTANCE_M) -> w.reject(
            VdotRejection.DISTANCE_OUT_OF_RANGE,
            "${jsString(jsRound(distanceM))} m is outside ${jsString(VDOT_MIN_DISTANCE_M)}-${jsString(VDOT_MAX_DISTANCE_M)} m."
        )

        !(timeSec >= VDOT_MIN_DURATION_SEC && timeSec <= VDOT_MAX_DURATION_SEC) -> w.reject(
            VdotRejection.DURATION_OUT_OF_RANGE,
            "${toFixedString(timeSec / 60, 1)} min is outside " +
                "${jsString(VDOT_MIN_DURATION_SEC / 60)}-${jsString(VDOT_MAX_DURATION_SEC / 60)} min."
        )

        !(raw > 0) -> w.reject(VdotRejection.UNTRUSTED_PACE, "No VDOT: the pace cannot be trusted (treadmill or manual).")

        else -> try {
            val n = normalizeVdotForConditions(
                raw,
                VdotConditions(conditions.altitudeM, conditions.tempC, conditions.dewPointC, distanceM)
            )
            w.norm = n.normalized
            w.normalized = r1(n.normalized)
            w.conditions = n.adjustments.map {
                val kind = if (it.kind == VdotConditionKind.ALTITUDE) VdotAdjustmentKind.ALTITUDE else VdotAdjustmentKind.HEAT
                VdotResolverAdjustment(kind = kind, applied = it.applied, addedSec = it.addedSec, note = it.note)
            }
        } catch (e: IllegalArgumentException) {
            w.reject(VdotRejection.INVALID_CONDITIONS, e.message ?: e.toString())
        }
    }
    return w
}

/** Highest normalised VDOT first; ties go to the newer, then to a race over a time trial, then by ref. */
private val byStrength: Comparator<Work> = Comparator { a, b ->
    when {
        b.norm != a.norm -> b.norm.compareTo(a.norm)
        (a.date ?: "") != (b.date ?: "") -> (b.date ?: "").compareTo(a.date ?: "")
        a.source != b.source -> if (a.source == VdotSource.RACE) -1 else 1
        else -> a.sourceRef.compareTo(b.sourceRef)
    }
}

/** Most recent first; ties go to the higher normalised VDOT. */
private val byRecency: Comparator<Work> = Comparator { a, b ->
    val da = a.date ?: ""
    val db = b.date ?: ""
    if (da != db) db.compareTo(da) else byStrength.compare(a, b)
}

private fun marathonFilter(pool: List<Work>, goalDistanceM: Double?): List<Work> {
    if (goalDistanceM == null || goalDistanceM < VDOT_MARATHON_GOAL_MIN_M) return pool
    fun short(w: Work) = w.distanceM != null && w.distanceM < VDOT_MARATHON_SOURCE_MIN_M
    if (pool.none { it.distanceM != null && !short(it) }) return pool
    for (w in pool) {
        if (short(w)) {
            w.reject(
                VdotRejection.SHORTER_THAN_10K_FOR_MARATHON,
                "A marathon goal uses races of at least 10 km when there are any (DRF4 ch. 16)."
            )
        }
    }
    return pool.filter { !short(it) }
}

/**
 * Longest run of whole days with no logged training after [fromKey] (exclusive) and before [asOfKey], counted from the
 * first day the series covers; [fromKey] null: only the ongoing gap. Mirrors vdot-resolver.ts#longestTrainingGapDays.
 */
fun longestTrainingGapDays(dailyLoads: List<TrainingDay>, fromKey: String?, asOfKey: String): Int {
    val active = dailyLoads.filter { it.durationSec > 0 }.map { DateKeys.toDateKey(it.date) }.toSet()
    val first = active.minOrNull() ?: return 0
    val today = DateKeys.toDateKey(asOfKey)
    if (fromKey == null) {
        if (today in active) return 0
        var gap = 0
        var k = DateKeys.addDays(today, -1)
        while (k >= first && k !in active) {
            gap++
            k = DateKeys.addDays(k, -1)
        }
        return gap
    }
    var k = maxOf(DateKeys.addDays(fromKey, 1), first)
    var longest = 0
    var run = 0
    while (k < today) {
        if (k in active) {
            run = 0
        } else {
            run++
            if (run > longest) longest = run
        }
        k = DateKeys.addDays(k, 1)
    }
    return longest
}

private fun candidateOrder(a: VdotCandidate, b: VdotCandidate): Int = when {
    a.used != b.used -> if (a.used) -1 else 1
    b.normalized != a.normalized -> b.normalized.compareTo(a.normalized)
    else -> a.sourceRef.compareTo(b.sourceRef)
}

private fun sourceName(s: VdotSource?): String = when (s) {
    VdotSource.RACE -> "race"
    VdotSource.TIME_TRIAL -> "time_trial"
    VdotSource.PROFILE -> "profile"
    VdotSource.TRAINING -> "training"
    null -> "none"
}

private fun scalarCandidate(source: VdotSource, ref: String, date: String?, ageDays: Int?, v: Double, why: String): Work {
    val w = Work(source, ref, date, ageDays, null, null, v)
    if (!(v > 0)) w.reject(VdotRejection.UNTRUSTED_PACE, why)
    return w
}

/**
 * Resolve the athlete's current VDOT (PLAN-003): in-window races and time trials (highest normalised wins), else the
 * profile, else the most recent expired source, else the training estimate; then the Table 9.1 break factor for the
 * longest gap since the source. Mirrors vdot-resolver.ts#resolveCurrentVdot.
 */
@Suppress("CyclomaticComplexMethod", "LongMethod")
fun resolveCurrentVdot(input: ResolveVdotInput): VdotResolution {
    val asOfKey = DateKeys.toDateKey(input.asOf)
    val perf = mutableListOf<Work>()
    for (r in input.races) {
        val w = performance(
            VdotSource.RACE,
            r.activityId,
            DateKeys.toDateKey(r.date),
            r.distance,
            r.movingTime,
            r.vdot,
            asOfKey,
            Conditions(r.altitudeM, r.tempC, r.dewPointC)
        )
        if (!r.isRace && w.rejection == null) w.reject(VdotRejection.NOT_A_RACE, "Not a race (scorer verdict or your override).")
        perf += w
    }
    for (t in input.timeTrials) {
        perf += performance(
            VdotSource.TIME_TRIAL,
            t.id,
            DateKeys.toDateKey(t.date),
            t.distanceM,
            t.timeSec,
            vdotFromEffort(t.distanceM, t.timeSec),
            asOfKey,
            Conditions(t.altitudeM, t.tempC, t.dewPointC)
        )
    }

    val others = mutableListOf<Work>()
    val pv = input.profile?.vdot
    val profile = pv?.let {
        val date = input.profile.updatedAt?.takeIf { s -> s.isNotEmpty() }?.let(DateKeys::toDateKey)
        val ageDays = date?.let { d -> DateKeys.daysBetween(d, asOfKey) }
        scalarCandidate(VdotSource.PROFILE, "profile", date, ageDays, it, "The profile VDOT is not a positive number.").also { w ->
            // The stamp is a UTC instant, the reference day a local one: up to a day ahead is today (#1154).
            if (w.rejection == null && ageDays != null && ageDays < -1) {
                w.reject(VdotRejection.FUTURE, "Dated $date, after the reference day.")
            }
        }
    }
    profile?.let { others += it }
    val training = input.trainingVdot?.let {
        scalarCandidate(VdotSource.TRAINING, "training", null, null, it, "The training estimate is not positive.")
    }
    training?.let { others += it }

    val valid = perf.filter { it.rejection == null }
    val inWindow = valid.filter { (it.ageDays ?: 0) <= VDOT_STALE_MAX_DAYS }
    val expired = valid.filter { (it.ageDays ?: 0) > VDOT_STALE_MAX_DAYS }
    val reasons = mutableListOf<String>()
    var chosen: Work? = null

    val profileUsable = profile != null && profile.rejection == null
    val profileExpired = profileUsable && profile?.ageDays != null && profile.ageDays > VDOT_STALE_MAX_DAYS

    if (inWindow.isNotEmpty()) {
        val pool = marathonFilter(inWindow, input.goalDistanceM).sortedWith(byStrength)
        val best = pool[0]
        chosen = best
        for (w in pool.drop(1)) {
            if (w.source == VdotSource.TIME_TRIAL && best.source == VdotSource.RACE) {
                w.reject(VdotRejection.TIME_TRIAL_BELOW_RACE, "A time trial never lowers an in-window race VDOT.")
            } else {
                w.reject(VdotRejection.LOWER_VDOT, "Lower than the chosen ${jsString(best.normalized)}.")
            }
        }
    } else if (profileUsable && !profileExpired) {
        chosen = profile
    } else {
        val pool = marathonFilter(expired + listOfNotNull(profile?.takeIf { profileUsable }), input.goalDistanceM)
            .sortedWith(byRecency)
        if (pool.isNotEmpty()) {
            chosen = pool[0]
            for (w in pool.drop(1)) w.reject(VdotRejection.EXPIRED, "Older than the most recent expired source.")
            reasons += "No source in the last $VDOT_STALE_MAX_DAYS days: make a conservative estimate (DRF4 ch. 16), " +
                "and race or run a time trial to update it."
        } else if (training != null && training.rejection == null) {
            chosen = training
            reasons += "Estimated from training runs (whole-run average pace), so it underestimates: race or run a time " +
                "trial for a better value."
        }
    }

    for (w in perf + others) {
        if (w === chosen || w.rejection != null) continue
        if ((w.ageDays ?: 0) > VDOT_STALE_MAX_DAYS && w.source != VdotSource.TRAINING) {
            w.reject(VdotRejection.EXPIRED, "Older than $VDOT_STALE_MAX_DAYS days and a more recent source exists.")
        } else {
            w.reject(VdotRejection.SUPERSEDED, "A more trusted source (${sourceName(chosen?.source)}) was used.")
        }
    }

    val all = perf + others
    if (chosen == null) {
        reasons += "No race, time trial, profile value or training estimate: no current VDOT."
        return VdotResolution(
            null, null, null, null, null, null, false, emptyList(),
            all.map { it.candidate() }.sortedWith(::candidateOrder), reasons
        )
    }

    chosen.used = true
    chosen.reason = "Chosen: ${sourceName(chosen.source)}."
    val adjustments = chosen.conditions.toMutableList()
    var vdot = chosen.norm
    if (input.dailyLoads.isNotEmpty()) {
        val gapDays = longestTrainingGapDays(input.dailyLoads, chosen.date, asOfKey)
        if (gapDays >= VDOT_BREAK_MIN_DAYS) {
            val factor = detrainingFactor(gapDays.toDouble(), input.crossTraining)
            vdot *= factor
            val withCross = if (input.crossTraining) ", with cross-training" else ""
            adjustments += VdotResolverAdjustment(
                kind = VdotAdjustmentKind.DETRAINING,
                applied = factor < 1,
                factor = factor,
                gapDays = gapDays,
                note = "$gapDays days without training: VDOT x ${jsString(factor)} (DRF4 Table 9.1$withCross)."
            )
        }
    }

    val age = chosen.ageDays
    val freshness = when {
        chosen.source == VdotSource.TRAINING -> VdotFreshness.FRESH
        age == null -> VdotFreshness.STALE
        else -> vdotFreshness(age)
    }
    if (chosen.source == VdotSource.PROFILE && age == null) reasons += "The profile VDOT has no date, so it counts as stale."

    return VdotResolution(
        vdot = r1(vdot),
        raw = r1(chosen.rawFull),
        source = chosen.source,
        sourceRef = chosen.sourceRef,
        ageDays = age,
        freshness = freshness,
        underestimate = chosen.source == VdotSource.TRAINING,
        adjustments = adjustments,
        candidates = all.map { it.candidate() }.sortedWith(::candidateOrder),
        reasons = reasons
    )
}
