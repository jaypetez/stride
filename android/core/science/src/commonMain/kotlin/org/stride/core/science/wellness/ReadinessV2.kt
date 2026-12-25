package org.stride.core.science.wellness

import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.AcwrFlag
import org.stride.core.science.model.ReadinessLevel
import org.stride.core.science.model.RhrFlag
import org.stride.core.science.model.RhrTrend
import org.stride.core.science.model.WellnessDay
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.clamp
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.mean
import org.stride.core.science.util.toFixed
import org.stride.core.science.util.toFixedString

/*
 * Readiness v2: five separate signals, each against the runner's own normal band, joined by plain rules instead of a
 * score. It can only keep or ease training, never add to it. [readiness] (v1) is unchanged and still used by iOS.
 * Mirrors packages/core/src/science/readiness-v2.ts; every sentence is contract text (readiness-v2.json). Method,
 * sources and evidence: docs/science/daniels.md#readiness. General information, not medical advice.
 */

/** Engineering default: HRV and sleep need this many nights in the 30-day baseline before Stride calls a band normal. */
const val RECOVERY_MIN_BASELINE_NIGHTS = 14

/** The 7-day means need at least this many nights (Plews et al. 2014, for HRV; applied to sleep too). */
const val RECOVERY_MIN_RECENT_NIGHTS = 3

/** Engineering default: the HRV band is this many baseline SDs of ln(RMSSD) either side of the mean. */
const val HRV_LN_BAND_SD = 1.0

/** Engineering default: floor for the ln(RMSSD) SD (about 5%), so a very steady baseline does not flag noise. */
const val HRV_LN_SD_FLOOR = 0.05

/** Engineering default: the sleep band is this many baseline SDs either side of the mean night. */
const val SLEEP_BAND_SD = 1.5

/** Engineering default: the sleep band is never narrower than this many minutes either side. */
const val SLEEP_MIN_MARGIN_MIN = 45.0

/** Engineering default: a normal week of load is judged over up to this many weeks before the last 7 days. */
const val LOAD_BASELINE_WEEKS = 6

/** Engineering default: the load signal needs at least this many full weeks of history. */
const val LOAD_MIN_BASELINE_WEEKS = 4

/** Engineering default: a week of load is normal within at least this share of the mean week. */
const val LOAD_MIN_MARGIN_SHARE = 0.2

/** Engineering default: a week of load is normal within at least this many points (about an easy hour). */
const val LOAD_MIN_MARGIN = 50.0

/** Engineering default: days of earlier self-reports that make the runner's usual answers. */
const val SELF_REPORT_BASELINE_DAYS = 30

/** Engineering default: earlier self-reports needed before the runner's own usual answers replace the middle ones. */
const val SELF_REPORT_MIN_BASELINE = 7

/** Engineering default: upper edge of normal until then, points of 12 (three middle answers). */
const val SELF_REPORT_DEFAULT_HIGH = 6.0

/** Engineering default: the self-report band is never narrower than this many points. */
const val SELF_REPORT_MIN_MARGIN = 2.0

/** Engineering default: a total this bad eases today on its own (three "bad" answers). */
const val SELF_REPORT_CLEAR_TOTAL = 9

/** Engineering default: this many signals outside their band ease today. */
const val READINESS_EASE_SIGNALS = 2

/** Engineering default: signals with data needed before Stride says "ready". */
const val READINESS_MIN_JUDGED = 2

/** The lowest and highest answer of each self-report question. */
val SELF_REPORT_RANGE: IntRange = 1..5

/** One day's recovery readings; any may be missing. [sleepHours] is the night that ended on [date]. */
@Serializable
data class RecoveryDay(val date: String, val restingHr: Double? = null, val hrvMs: Double? = null, val sleepHours: Double? = null)

/**
 * The 10-second morning self-report, each answer 1-5: [energy] 1 = none at all, 5 = full of energy; [soreness] 1 = none,
 * 5 = very sore; [stress] 1 = calm, 5 = very stressed.
 */
@Serializable
data class SelfReport(val date: String, val energy: Int, val soreness: Int, val stress: Int)

/** One day's TOTAL training load (every sport). Days left out count as 0. */
@Serializable
data class LoadDay(val date: String, val load: Double)

@Serializable
enum class ReadinessSignalId {
    @SerialName("resting_hr")
    RESTING_HR,

    @SerialName("hrv")
    HRV,

    @SerialName("sleep")
    SLEEP,

    @SerialName("load")
    LOAD,

    @SerialName("self_report")
    SELF_REPORT
}

/** [STRAINED] = outside the runner's normal band on the side that asks for care. */
@Serializable
enum class ReadinessSignalStatus {
    @SerialName("normal")
    NORMAL,

    @SerialName("strained")
    STRAINED,

    @SerialName("no_data")
    NO_DATA
}

/**
 * One signal. [word] is the status in words; [value] is bpm, ms, hours, load points or self-report points (0-12), null
 * without data; [bandLow]..[bandHigh] is the runner's normal band in the same unit; [position] is where the value lies in
 * the band, 0 = lower edge, 1 = upper edge (held at the edges); [readings] of [needed] make the baseline.
 */
@Serializable
data class ReadinessSignal(
    val id: ReadinessSignalId,
    val status: ReadinessSignalStatus,
    val word: String,
    val value: Double? = null,
    val bandLow: Double? = null,
    val bandHigh: Double? = null,
    val position: Double? = null,
    val readings: Int,
    val needed: Int,
    val sentence: String
)

/** [READY]: go as planned. [WATCH]: keep the session, listen to your body. [EASE]: go easier today. */
@Serializable
enum class ReadinessVerdict {
    @SerialName("ready")
    READY,

    @SerialName("watch")
    WATCH,

    @SerialName("ease")
    EASE,

    @SerialName("unknown")
    UNKNOWN
}

/** The rule that gave the verdict, in the order they are tried. */
@Serializable
enum class ReadinessRule {
    @SerialName("illness")
    ILLNESS,

    @SerialName("self_report")
    SELF_REPORT,

    @SerialName("several_signals")
    SEVERAL_SIGNALS,

    @SerialName("resting_hr")
    RESTING_HR,

    @SerialName("form_and_load")
    FORM_AND_LOAD,

    @SerialName("one_signal")
    ONE_SIGNAL,

    @SerialName("no_reading_today")
    NO_READING_TODAY,

    @SerialName("all_normal")
    ALL_NORMAL,

    @SerialName("not_enough_data")
    NOT_ENOUGH_DATA
}

/**
 * The verdict for [asOf]. [level] is what the plan rules read (ready = high, watch = moderate, ease = low, which defers
 * or eases); [signals] is always all five in display order; [reasons] are plain sentences, most important first.
 * [backOff]: [readiness] (v1) is low too, by a raised resting HR or by a poor form together with a high load ratio; the
 * day always eases, and a suggested run gets v1's shortest one.
 */
@Serializable
data class ReadinessV2(
    val asOf: String,
    val verdict: ReadinessVerdict,
    val level: ReadinessLevel,
    val rule: ReadinessRule,
    val headline: String,
    val reasons: List<String>,
    val signals: List<ReadinessSignal>,
    val judged: Int,
    val strained: Int,
    val backOff: Boolean
)

/** Form (TSB) and the load ratio (ACWR) on the day, from total load, as [readiness] (v1) reads them. */
@Serializable
data class ReadinessForm(val tsb: Double? = null, val acwrFlag: AcwrFlag? = null)

/** What readiness v2 reads. [loads] is TOTAL load; only days before [asOf] count. */
@Serializable
data class ReadinessV2Input(
    val asOf: String,
    val days: List<RecoveryDay>,
    val loads: List<LoadDay>,
    val selfReports: List<SelfReport> = emptyList(),
    val illness: IllnessKind = IllnessKind.NONE,
    val form: ReadinessForm? = null
)

// --- Helpers ---

private const val NO_DATA_WORD = "Not enough data yet"
private const val NO_READING_TODAY =
    "Stride has no resting heart rate, HRV or sleep from today. Your readiness updates when today's data comes in."

private fun r1(x: Double): Double = toFixed(x, 1)
private fun r2(x: Double): Double = toFixed(x, 2)
private fun popSd(xs: List<Double>, m: Double): Double = sqrt(mean(xs.map { (it - m) * (it - m) }))
private fun plural(n: Int, one: String): String = "$n $one${if (n == 1) "" else "s"}"

/** 6.67 -> "6 h 40 min". */
private fun hoursText(hours: Double): String {
    val min = jsRound(hours * 60)
    return "${floor(min / 60).toInt()} h ${(min % 60).toInt()} min"
}

private fun noData(
    id: ReadinessSignalId,
    sentence: String,
    readings: Int,
    needed: Int,
    value: Double? = null,
    word: String = NO_DATA_WORD
) = ReadinessSignal(id, ReadinessSignalStatus.NO_DATA, word, value, readings = readings, needed = needed, sentence = sentence)

private fun statusOf(strained: Boolean) = if (strained) ReadinessSignalStatus.STRAINED else ReadinessSignalStatus.NORMAL

/** [value]'s place in the band, 0-1. */
private fun positionIn(value: Double, low: Double, high: Double): Double =
    if (high > low) r2(clamp((value - low) / (high - low), 0.0, 1.0)) else 0.5

private data class Reading(val date: String, val value: Double)

/** Positive readings of one field by date (last entry of a date wins), ascending. */
private fun readingsOf(days: List<RecoveryDay>, pick: (RecoveryDay) -> Double?): List<Reading> {
    val byDate = LinkedHashMap<String, Double>()
    for (d in days) {
        val v = pick(d)
        if (v != null && v > 0) byDate[DateKeys.toDateKey(d.date)] = v
    }
    return byDate.map { (date, value) -> Reading(date, value) }.sortedBy { it.date }
}

private class Windows(val recent: List<Reading>, val base: List<Double>)

/** The last 7 days, and the 30 days before them: a bad week never drags its own baseline. */
private fun windows(rows: List<Reading>, asOf: String): Windows {
    val recentStart = DateKeys.addDays(asOf, -(RHR_RECENT_DAYS - 1))
    val baseStart = DateKeys.addDays(recentStart, -RHR_BASELINE_DAYS)
    return Windows(
        recent = rows.filter { it.date in recentStart..asOf },
        base = rows.filter { it.date >= baseStart && it.date < recentStart }.map { it.value }
    )
}

// --- Signals ---

private fun rhrTrend(days: List<RecoveryDay>, asOf: String): RhrTrend =
    restingHrTrend(readingsOf(days) { it.restingHr }.map { WellnessDay(it.date, it.value) }, asOf)

private fun restingHrSignal(t: RhrTrend): ReadinessSignal {
    val low = t.bandLow
    val high = t.bandHigh
    if (t.flag == RhrFlag.INSUFFICIENT_DATA || low == null || high == null) {
        return noData(ReadinessSignalId.RESTING_HR, t.reason, t.baselineCount, RHR_MIN_BASELINE_READINGS, t.latest)
    }
    val latest = t.latest ?: high // never null once judged
    // The number that decided: the latest reading, or the 7-day mean when only that is raised.
    val raised = t.flag == RhrFlag.ELEVATED
    val value = if (raised && latest <= high) t.mean7 ?: latest else latest
    return ReadinessSignal(
        id = ReadinessSignalId.RESTING_HR,
        status = statusOf(raised),
        word = if (raised) "Raised" else "Normal",
        value = value,
        bandLow = low,
        bandHigh = high,
        position = positionIn(value, low, high),
        readings = t.baselineCount,
        needed = RHR_MIN_BASELINE_READINGS,
        sentence = t.reason
    )
}

private fun hrvSignal(days: List<RecoveryDay>, asOf: String): ReadinessSignal {
    val w = windows(readingsOf(days) { it.hrvMs }, asOf)
    val need = RECOVERY_MIN_BASELINE_NIGHTS
    if (w.recent.size < RECOVERY_MIN_RECENT_NIGHTS) {
        val s = "HRV needs $RECOVERY_MIN_RECENT_NIGHTS nights in the last $RHR_RECENT_DAYS days; there " +
            "${if (w.recent.size == 1) "is" else "are"} ${w.recent.size} so far."
        return noData(ReadinessSignalId.HRV, s, w.base.size, need)
    }
    // RMSSD is skewed, so averages and spread are taken on its logarithm.
    val now = mean(w.recent.map { ln(it.value) })
    val value = r1(exp(now))
    if (w.base.size < need) {
        val s = "Stride is still learning your normal HRV: ${plural(w.base.size, "night")} of the $need it needs."
        return noData(ReadinessSignalId.HRV, s, w.base.size, need, value)
    }
    val logs = w.base.map { ln(it) }
    val centre = mean(logs)
    val margin = HRV_LN_BAND_SD * max(popSd(logs, centre), HRV_LN_SD_FLOOR)
    val low = centre - margin
    val high = centre + margin
    val band = "${toFixedString(exp(low), 0)}-${toFixedString(exp(high), 0)} ms"
    val what = "Your $RHR_RECENT_DAYS-day HRV of ${toFixedString(exp(now), 0)} ms is"
    return ReadinessSignal(
        id = ReadinessSignalId.HRV,
        status = statusOf(now < low),
        word = when {
            now < low -> "Low"
            now > high -> "Above normal"
            else -> "Normal"
        },
        value = value,
        bandLow = r1(exp(low)),
        bandHigh = r1(exp(high)),
        position = positionIn(now, low, high),
        readings = w.base.size,
        needed = need,
        sentence = when {
            now < low -> "$what below your normal range of $band, a possible sign of stress or incomplete recovery."
            now > high -> "$what above your normal range of $band. That does not ask for a change."
            else -> "$what within your normal range of $band."
        }
    )
}

private fun sleepSignal(days: List<RecoveryDay>, asOf: String): ReadinessSignal {
    val w = windows(readingsOf(days) { it.sleepHours }, asOf)
    val need = RECOVERY_MIN_BASELINE_NIGHTS
    val last = w.recent.firstOrNull { it.date == asOf }?.value
    val week = if (w.recent.size >= RECOVERY_MIN_RECENT_NIGHTS) mean(w.recent.map { it.value }) else null
    if (last == null && week == null) return noData(ReadinessSignalId.SLEEP, "Last night's sleep is not in yet.", w.base.size, need)
    if (w.base.size < need) {
        val s = "Stride is still learning your normal sleep: ${plural(w.base.size, "night")} of the $need it needs."
        return noData(ReadinessSignalId.SLEEP, s, w.base.size, need, last?.let(::r2))
    }
    val centre = mean(w.base)
    val margin = max(SLEEP_BAND_SD * popSd(w.base, centre), SLEEP_MIN_MARGIN_MIN / 60)
    val low = max(0.0, centre - margin)
    val high = centre + margin
    val lastShort = last != null && last < low
    val weekShort = week != null && week < low
    // The number that decided: last night, unless only the week is short or last night is missing.
    val byWeek = last == null || (weekShort && !lastShort)
    val value = (if (byWeek) week else last) ?: centre // one of them is known here
    val strained = lastShort || weekShort
    val band = "${hoursText(low)} to ${hoursText(high)}"
    val what = if (byWeek) {
        "You slept ${hoursText(value)} a night over the last $RHR_RECENT_DAYS days"
    } else {
        "You slept ${hoursText(value)} last night"
    }
    val (word, verdict) = when {
        strained -> "Short" to "less than your normal $band"
        value > high -> "Longer than usual" to "more than your normal $band"
        else -> "Normal" to "within your normal $band"
    }
    return ReadinessSignal(
        id = ReadinessSignalId.SLEEP,
        status = statusOf(strained),
        word = word,
        value = r2(value),
        bandLow = r2(low),
        bandHigh = r2(high),
        position = positionIn(value, low, high),
        readings = w.base.size,
        needed = need,
        sentence = "$what, $verdict."
    )
}

/**
 * The last 7 finished days of total load against the runner's own earlier weeks. The only load input: form (TSB) and
 * the load ratio (ACWR) are other views of the same series, so neither is read.
 */
private fun loadSignal(loads: List<LoadDay>, asOf: String): ReadinessSignal {
    val byDate = HashMap<String, Double>()
    for (l in loads) {
        val d = DateKeys.toDateKey(l.date)
        if (d < asOf && l.load > 0) byDate[d] = (byDate[d] ?: 0.0) + l.load
    }
    val first = byDate.keys.minOrNull()

    // Load of the 7 days ending 7 * k + 1 days before asOf (k = 0: the last 7 days).
    fun week(k: Int): Double = (1..7).sumOf { byDate[DateKeys.addDays(asOf, -(7 * k + it))] ?: 0.0 }
    val weeks = (1..LOAD_BASELINE_WEEKS).filter { k -> first != null && first <= DateKeys.addDays(asOf, -7 * (k + 1)) }.map(::week)
    val now = week(0)
    val need = LOAD_MIN_BASELINE_WEEKS
    if (weeks.size < need) {
        val s = "Stride is still learning your normal week of training: ${plural(weeks.size, "full week")} of the $need it needs."
        return noData(ReadinessSignalId.LOAD, s, weeks.size, need, if (first == null) null else r1(now))
    }
    val centre = mean(weeks)
    val margin = maxOf(popSd(weeks, centre), LOAD_MIN_MARGIN_SHARE * centre, LOAD_MIN_MARGIN)
    val low = max(0.0, centre - margin)
    val high = centre + margin
    val (word, where) = when {
        now > high -> "High" to "above"
        now < low -> "Lighter than usual" to "below"
        else -> "Normal" to "within"
    }
    return ReadinessSignal(
        id = ReadinessSignalId.LOAD,
        status = statusOf(now > high),
        word = word,
        value = r1(now),
        bandLow = r1(low),
        bandHigh = r1(high),
        position = positionIn(now, low, high),
        readings = weeks.size,
        needed = need,
        sentence = "Your training load over the last 7 days is ${toFixedString(now, 0)}, $where your normal week of " +
            "${toFixedString(low, 0)}-${toFixedString(high, 0)}."
    )
}

/** 0 (best) to 12 (worst): the three answers on one scale. */
fun selfReportStrain(r: SelfReport): Int {
    fun answer(x: Int) = x.coerceIn(SELF_REPORT_RANGE)
    return 5 - answer(r.energy) + (answer(r.soreness) - 1) + (answer(r.stress) - 1)
}

/** True when the answers alone ask for an easier day: no energy, very sore, or bad all round. */
fun selfReportIsClear(r: SelfReport): Boolean = r.energy <= 1 || r.soreness >= 5 || selfReportStrain(r) >= SELF_REPORT_CLEAR_TOTAL

private class SelfSignal(val signal: ReadinessSignal, val clear: Boolean)

private fun selfReportSignal(reports: List<SelfReport>, asOf: String): SelfSignal {
    val byDate = LinkedHashMap<String, SelfReport>()
    for (r in reports) byDate[DateKeys.toDateKey(r.date)] = r
    val from = DateKeys.addDays(asOf, -SELF_REPORT_BASELINE_DAYS)
    val base = byDate.filterKeys { it >= from && it < asOf }.values.map { selfReportStrain(it).toDouble() }
    val need = SELF_REPORT_MIN_BASELINE
    val today = byDate[asOf]
    if (today == null) {
        val s = "You have not said how you feel today. It is optional and takes 10 seconds."
        return SelfSignal(noData(ReadinessSignalId.SELF_REPORT, s, base.size, need, word = "Not answered"), clear = false)
    }
    val own = base.size >= need
    val centre = mean(base)
    val margin = max(popSd(base, centre), SELF_REPORT_MIN_MARGIN)
    val low = if (own) max(0.0, centre - margin) else 0.0
    val high = if (own) centre + margin else SELF_REPORT_DEFAULT_HIGH
    val value = selfReportStrain(today).toDouble()
    val clear = selfReportIsClear(today)
    val (word, feel) = when {
        clear -> "Run down" to "run down"
        value > high -> if (own) "Worse than usual" to "worse than you usually do" else "Below par" to "below par"
        else -> "Normal" to if (own) "about as usual" else "fine"
    }
    val signal = ReadinessSignal(
        id = ReadinessSignalId.SELF_REPORT,
        status = statusOf(clear || value > high),
        word = word,
        value = value,
        bandLow = r1(low),
        bandHigh = r1(high),
        position = positionIn(value, low, high),
        readings = base.size,
        needed = need,
        sentence = "You feel $feel today: energy ${today.energy} of 5, soreness ${today.soreness} of 5, stress ${today.stress} of 5."
    )
    return SelfSignal(signal, clear)
}

// --- The rules ---

private val ReadinessVerdict.level: ReadinessLevel
    get() = when (this) {
        ReadinessVerdict.READY -> ReadinessLevel.HIGH
        ReadinessVerdict.WATCH -> ReadinessLevel.MODERATE
        ReadinessVerdict.EASE -> ReadinessLevel.LOW
        ReadinessVerdict.UNKNOWN -> ReadinessLevel.UNKNOWN
    }

private fun illnessHeadline(illness: IllnessKind): String = when (illness) {
    IllnessKind.CARDIAC -> "Do not train today. These symptoms need a clinician first."
    IllnessKind.SYSTEMIC -> "You are ill. Rest until you are better."
    IllnessKind.ABOVE_NECK, IllnessKind.NONE -> "You have a cold. Easy running at most today."
}

private class Decision(
    val verdict: ReadinessVerdict,
    val rule: ReadinessRule,
    val headline: String,
    val why: List<ReadinessSignal>,
    /** Sentences that come before the signals'. */
    val first: List<String> = emptyList()
)

/** Measured on [asOf] itself; a night's sleep and HRV carry the date the night ended. */
private fun measuredOn(days: List<RecoveryDay>, asOf: String): Boolean =
    listOf(readingsOf(days) { it.restingHr }, readingsOf(days) { it.hrvMs }, readingsOf(days) { it.sleepHours })
        .any { readings -> readings.any { it.date == asOf } }

/** Nothing is out, but only because of a resting HR, HRV or sleep from earlier days. */
private fun onlyOlderReadings(judged: List<ReadinessSignal>, days: List<RecoveryDay>, asOf: String): Boolean =
    judged.any { it.id != ReadinessSignalId.LOAD && it.id != ReadinessSignalId.SELF_REPORT } && !measuredOn(days, asOf)

/**
 * Readiness v2 as of [ReadinessV2Input.asOf]. The first rule that applies decides:
 *
 * 1. Any illness reported: ease (the illness rules decide the session).
 * 2. The self-report alone is clearly bad ([selfReportIsClear]): ease.
 * 3. [READINESS_EASE_SIGNALS] or more signals outside their band: ease.
 * 4. [readiness] (v1) is low: ease, so v2 is never less careful than v1. By v1's own limits that is a raised resting HR
 *    on its own (it can be a sign of illness), or with a normal resting HR a poor form (TSB) together with a high load
 *    ratio (ACWR). Either of those two alone is not enough.
 * 5. Exactly one other signal: watch. The session stays; one odd reading is often noise.
 * 6. Nothing outside, but the resting HR, HRV or sleep that says so is all from earlier days: unknown. Old readings can
 *    still ask for care (rules 3 to 5), they never give the all-clear.
 * 7. Nothing outside, [READINESS_MIN_JUDGED] signals judged and one of them not load: ready. Without any known resting HR,
 *    HRV or sleep (no wearable), how the runner feels is enough.
 * 8. Else unknown: the plan stays as it is.
 *
 * Mirrors readiness-v2.ts#readinessV2.
 */
fun readinessV2(input: ReadinessV2Input): ReadinessV2 {
    val asOf = DateKeys.toDateKey(input.asOf)
    val self = selfReportSignal(input.selfReports, asOf)
    val trend = rhrTrend(input.days, asOf)
    val v1 = readiness(trend, input.form?.tsb, input.form?.acwrFlag)
    val backOff = isLowReadiness(v1)
    val signals = listOf(
        restingHrSignal(trend),
        hrvSignal(input.days, asOf),
        sleepSignal(input.days, asOf),
        loadSignal(input.loads, asOf),
        self.signal
    )
    val judged = signals.filter { it.status != ReadinessSignalStatus.NO_DATA }
    val strained = signals.filter { it.status == ReadinessSignalStatus.STRAINED }
    val d = when {
        input.illness != IllnessKind.NONE ->
            Decision(ReadinessVerdict.EASE, ReadinessRule.ILLNESS, illnessHeadline(input.illness), strained)

        self.clear -> Decision(
            ReadinessVerdict.EASE,
            ReadinessRule.SELF_REPORT,
            "You feel run down. Take it easy today.",
            listOf(self.signal) + strained.filter { it.id != ReadinessSignalId.SELF_REPORT }
        )

        strained.size >= READINESS_EASE_SIGNALS -> Decision(
            ReadinessVerdict.EASE,
            ReadinessRule.SEVERAL_SIGNALS,
            "${strained.size} signals are outside your normal range. Take it easy today.",
            strained
        )

        trend.flag == RhrFlag.ELEVATED -> Decision(
            ReadinessVerdict.EASE,
            ReadinessRule.RESTING_HR,
            "Your resting heart rate is clearly raised. Take it easy today.",
            strained
        )

        // v1's sentences for the two; its first one is about the (normal) resting HR.
        backOff -> Decision(
            ReadinessVerdict.EASE,
            ReadinessRule.FORM_AND_LOAD,
            "Your form and your load ratio are both poor. Take it easy today.",
            strained,
            first = v1.reasons.drop(1)
        )

        strained.size == 1 -> Decision(
            ReadinessVerdict.WATCH,
            ReadinessRule.ONE_SIGNAL,
            "One signal is outside your normal range. Keep your plan, and ease off if it feels hard.",
            strained
        )

        judged.size >= READINESS_MIN_JUDGED && judged.any { it.id != ReadinessSignalId.LOAD } ->
            if (onlyOlderReadings(judged, input.days, asOf)) {
                Decision(
                    ReadinessVerdict.UNKNOWN,
                    ReadinessRule.NO_READING_TODAY,
                    "No reading from today yet. Your plan stays as it is.",
                    emptyList(),
                    first = listOf(NO_READING_TODAY)
                )
            } else {
                Decision(ReadinessVerdict.READY, ReadinessRule.ALL_NORMAL, "Your signals look normal. Train as planned.", judged)
            }

        else -> Decision(
            ReadinessVerdict.UNKNOWN,
            ReadinessRule.NOT_ENOUGH_DATA,
            "Not enough data yet to judge your readiness. Your plan stays as it is.",
            signals.filter { it.status == ReadinessSignalStatus.NO_DATA }
        )
    }
    return ReadinessV2(
        asOf = asOf,
        verdict = d.verdict,
        level = d.verdict.level,
        rule = d.rule,
        headline = d.headline,
        reasons = d.first + d.why.map { it.sentence },
        signals = signals,
        judged = judged.size,
        strained = strained.size,
        backOff = backOff
    )
}
