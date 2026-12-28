package org.stride.core.shared.readiness

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.datetime.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.coach.QUALITY_TYPES
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.TodayAdaptation
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.formatFixed
import org.stride.core.science.wellness.ReadinessRule
import org.stride.core.science.wellness.ReadinessSignal
import org.stride.core.science.wellness.ReadinessSignalId
import org.stride.core.science.wellness.ReadinessSignalStatus
import org.stride.core.science.wellness.ReadinessV2
import org.stride.core.science.wellness.ReadinessV2Input
import org.stride.core.science.wellness.ReadinessVerdict
import org.stride.core.science.wellness.SelfReport
import org.stride.core.science.wellness.readinessV2
import org.stride.core.shared.today.stoppedToday

/**
 * One signal, ready to draw. [statusWord] is always there, so colour is never the only cue. [position] is the value's
 * place in the runner's normal band, 0 = lower edge, 1 = upper edge, held at the edges. A gauge that also shows values
 * outside the band draws [trackPosition] on a 0-1 track whose normal part runs from [ReadinessScreenModel.BAND_START] to
 * [ReadinessScreenModel.BAND_END]. All three are null while [enoughData] is false.
 */
@Serializable
data class ReadinessSignalModel(
    val id: ReadinessSignalId,
    val label: String,
    val status: ReadinessSignalStatus,
    val statusWord: String,
    /** "47 bpm"; null without a reading. */
    val value: String? = null,
    /** "45 to 52 bpm"; null until the normal band is known. */
    val normal: String? = null,
    val position: Double? = null,
    val trackPosition: Double? = null,
    val enoughData: Boolean,
    /** Readings so far of those needed ("9 of 14"), while the band is being learned; else null. */
    val progress: String? = null,
    val sentence: String
)

@Serializable
enum class SessionChangeKind(val word: String) {
    /** Nothing was planned. */
    @SerialName("none")
    NONE("No session today"),

    @SerialName("kept")
    KEPT("Kept as planned"),

    @SerialName("eased")
    EASED("Made easier"),

    @SerialName("moved")
    MOVED("Moved"),

    @SerialName("rest")
    REST("Rest instead"),

    /** The safety layer stopped coaching. */
    @SerialName("stopped")
    STOPPED("Stopped")
}

/** What happened to today's session. [byReadiness] is false when another rule (a break) changed it. */
@Serializable
data class SessionChange(
    val kind: SessionChangeKind,
    val word: String,
    val sentence: String,
    /** The planned session's title, and today's after the change. */
    val planned: String? = null,
    val today: String? = null,
    /** The day it moved to (YYYY-MM-DD). */
    val movedTo: String? = null,
    val byReadiness: Boolean = false
)

/** What the runner's own answers are called among the signals. */
const val SELF_REPORT_LABEL = "How you feel"

/** The Today card and the full readiness page. */
@Serializable
data class ReadinessScreenModel(
    val date: String,
    val verdict: ReadinessVerdict,
    /** "Ready", "Take care", "Ease off", "Waiting for today's reading" or "Not enough data yet". */
    val word: String,
    val headline: String,
    /** Why, most important first. */
    val reasons: List<String>,
    /** Always all five: those outside the runner's normal range first, then in display order. */
    val signals: List<ReadinessSignalModel>,
    val change: SessionChange,
    /** Today's answers, to show in the check-in; null when not answered. */
    val selfReport: SelfReport? = null,
    /** Nothing was measured today yet (the watch has not synced): neutral, and no all-clear from older readings. */
    val waitingForToday: Boolean = false
) {
    companion object {
        const val BAND_START = 1.0 / 3
        const val BAND_END = 2.0 / 3
        const val HOW_IT_WORKS =
            "Each signal is compared with your own normal range. A clearly raised resting heart rate is enough on its own to " +
                "make today easier. So are illness, clearly bad answers about how you feel, any two signals outside your range, " +
                "or poor form together with a high load ratio. Any other single signal only informs you. " +
                "Readiness never adds training."
        const val DISCLAIMER = "General information, not medical advice."
    }
}

/**
 * The readiness screen from [input]. With a plan, [adaptation] is today's adapted session and carries any illness
 * check-in; without one, [suggested] is the next workout before readiness and [eased] after it.
 */
fun readinessScreen(
    input: ReadinessV2Input,
    adaptation: TodayAdaptation? = null,
    suggested: WorkoutSuggestion? = null,
    eased: WorkoutSuggestion? = null
): ReadinessScreenModel {
    val date = DateKeys.toDateKey(input.asOf)
    val current = adaptation?.takeIf { it.date == date }
    // The input follows the check-in's hold day by day; the plan's view only names the illness.
    val illness = input.illness.takeIf { it != IllnessKind.NONE } ?: current?.illness ?: IllnessKind.NONE
    val r = readinessV2(input.copy(illness = illness))
    val waiting = r.rule == ReadinessRule.NO_READING_TODAY
    val signals = r.signals.map { signalModel(it, input) }.sortedByDescending { it.status == ReadinessSignalStatus.STRAINED }
    return ReadinessScreenModel(
        date = date,
        verdict = r.verdict,
        word = when (r.verdict) {
            ReadinessVerdict.READY -> "Ready"
            ReadinessVerdict.WATCH -> "Take care"
            ReadinessVerdict.EASE -> "Ease off"
            ReadinessVerdict.UNKNOWN -> if (waiting) "Waiting for today's reading" else "Not enough data yet"
        },
        headline = namedHeadline(r, signals),
        reasons = r.reasons,
        signals = signals,
        change = when {
            current != null -> planChange(current, r.verdict)
            illness == IllnessKind.CARDIAC -> change(SessionChangeKind.STOPPED, stoppedToday(date).reasons.first(), null, null)
            else -> suggestionChange(suggested, eased)
        },
        selfReport = input.selfReports.lastOrNull { DateKeys.toDateKey(it.date) == date },
        waitingForToday = waiting
    )
}

/** [r]'s headline with the signals that are out by name, and the only one with its value and range. */
private fun namedHeadline(r: ReadinessV2, signals: List<ReadinessSignalModel>): String {
    val out = signals.filter { it.status == ReadinessSignalStatus.STRAINED }
    val advice = r.headline.substringAfter(". ")
    return when (r.rule) {
        ReadinessRule.ONE_SIGNAL -> "${outOfRange(out.first())} $advice"

        ReadinessRule.SEVERAL_SIGNALS -> {
            val names = out.map { shortName(it.id) }
            val all = "${names.dropLast(1).joinToString(", ")} and ${names.last()}"
            "Outside your normal range: $all. $advice"
        }

        else -> r.headline
    }
}

private fun shortName(id: ReadinessSignalId): String = when (id) {
    ReadinessSignalId.RESTING_HR -> "resting heart rate"
    ReadinessSignalId.HRV -> "HRV"
    ReadinessSignalId.SLEEP -> "sleep"
    ReadinessSignalId.LOAD -> "recent training load"
    ReadinessSignalId.SELF_REPORT -> "how you feel"
}

/** Only sleep and HRV are strained when low; the others when high. */
private fun outOfRange(s: ReadinessSignalModel): String = when (s.id) {
    ReadinessSignalId.RESTING_HR -> "Your resting heart rate is ${s.value}, above your normal ${s.normal}."
    ReadinessSignalId.HRV -> "Your HRV is ${s.value}, below your normal ${s.normal}."
    ReadinessSignalId.SLEEP -> "Your sleep is ${s.value}, less than your normal ${s.normal}."
    ReadinessSignalId.LOAD -> "Your training load of the last 7 days is ${s.value}, above your normal ${s.normal}."
    ReadinessSignalId.SELF_REPORT -> s.sentence
}

// --- Signals ---

private fun signalModel(s: ReadinessSignal, input: ReadinessV2Input): ReadinessSignalModel {
    val enough = s.status != ReadinessSignalStatus.NO_DATA
    val low = s.bandLow
    val high = s.bandHigh
    val band = if (low != null && high != null) low..high else null
    return ReadinessSignalModel(
        id = s.id,
        label = when (s.id) {
            ReadinessSignalId.RESTING_HR -> "Resting heart rate"
            ReadinessSignalId.HRV -> "Heart rate variability (HRV)"
            ReadinessSignalId.SLEEP -> "Sleep"
            ReadinessSignalId.LOAD -> "Recent training load"
            ReadinessSignalId.SELF_REPORT -> SELF_REPORT_LABEL
        },
        status = s.status,
        statusWord = s.word,
        value = s.value?.let { valueText(s.id, if (s.id == ReadinessSignalId.SLEEP) exactSleep(it, input) else it) },
        normal = band?.let { bandText(s.id, it.start, it.endInclusive) },
        position = s.position,
        trackPosition = s.value?.let { v -> band?.let { trackPosition(v, it.start, it.endInclusive) } },
        enoughData = enough,
        progress = if (!enough && s.id != ReadinessSignalId.SELF_REPORT && s.readings < s.needed) "${s.readings} of ${s.needed}" else null,
        sentence = s.sentence
    )
}

/** The signal's hours are rounded to 0.01 h, which can be a minute off: last night's own value when that is the one shown. */
private fun exactSleep(hours: Double, input: ReadinessV2Input): Double {
    val asOf = DateKeys.toDateKey(input.asOf)
    val lastNight = input.days.lastOrNull { it.date == asOf }?.sleepHours ?: return hours
    return if (abs(lastNight - hours) <= SLEEP_ROUNDING) lastNight else hours
}

private fun valueText(id: ReadinessSignalId, v: Double): String = when (id) {
    ReadinessSignalId.RESTING_HR -> "${formatFixed(v, if (v % 1.0 == 0.0) 0 else 1)} bpm"
    ReadinessSignalId.HRV -> "${formatFixed(v, 0)} ms"
    ReadinessSignalId.SLEEP -> hours(v)
    ReadinessSignalId.LOAD -> formatFixed(v, 0)
    ReadinessSignalId.SELF_REPORT -> "${formatFixed(v, 0)} of 12 (lower is better)"
}

private fun bandText(id: ReadinessSignalId, low: Double, high: Double): String = when (id) {
    ReadinessSignalId.RESTING_HR -> "${formatFixed(low, 0)} to ${formatFixed(high, 0)} bpm"
    ReadinessSignalId.HRV -> "${formatFixed(low, 0)} to ${formatFixed(high, 0)} ms"
    ReadinessSignalId.SLEEP -> "${hours(low)} to ${hours(high)}"
    ReadinessSignalId.LOAD -> "${formatFixed(low, 0)} to ${formatFixed(high, 0)} a week"
    ReadinessSignalId.SELF_REPORT -> "${formatFixed(low, 0)} to ${formatFixed(high, 0)} of 12"
}

private fun hours(h: Double): String {
    val min = (h * MINUTES_PER_HOUR).roundToInt()
    return "${min / MINUTES_PER_HOUR} h ${min % MINUTES_PER_HOUR} min"
}

/** The band fills the middle third; a value one band width outside it reaches the end of the track. */
private fun trackPosition(value: Double, low: Double, high: Double): Double {
    if (high <= low) return HALF
    val raw = ((value - low) / (high - low) + 1) / 3
    return floor(raw.coerceIn(0.0, 1.0) * TRACK_STEPS + HALF) / TRACK_STEPS
}

// --- The session ---

private fun List<WorkoutSuggestion>?.sessions(): List<WorkoutSuggestion> = orEmpty().filter { it.type != WorkoutType.REST }

private fun titles(sessions: List<WorkoutSuggestion>): String? = sessions.joinToString(" + ") { it.title }.ifEmpty { null }

/**
 * What the runner sees of a session. After a break the engine notes the lower fitness on every session ahead, also on a
 * race that keeps its distance and pace: that race did not change.
 */
private fun WorkoutSuggestion.asShown() =
    copy(rationale = "", targetTss = null, vdot = null, thresholdSpeedMps = null, libraryId = null, source = null)

private fun change(
    kind: SessionChangeKind,
    sentence: String,
    planned: String?,
    today: String?,
    movedTo: String? = null,
    by: Boolean = true
) = SessionChange(kind, kind.word, sentence, planned, today, movedTo, by)

private fun weekday(date: String): String = LocalDate.parse(date).dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }

private fun planChange(a: TodayAdaptation, verdict: ReadinessVerdict): SessionChange {
    val before = a.planned.sessions()
    val after = a.today.sessions()
    val planned = titles(before)
    val today = titles(after)
    val deferred = a.deferred
    val movedTo = deferred?.to
    val by = deferred != null || a.deload || a.illness != IllnessKind.NONE
    return when {
        a.halted -> change(SessionChangeKind.STOPPED, a.reasons.firstOrNull() ?: "Do not train today.", planned, null)

        before.isEmpty() -> change(SessionChangeKind.NONE, NOTHING_PLANNED, null, today, by = false)

        movedTo != null -> {
            val instead = if (today == null) "Today is a rest day instead." else "Today: $today instead."
            change(SessionChangeKind.MOVED, "${deferred.title} moved to ${weekday(movedTo)}. $instead", planned, today, movedTo)
        }

        after.map { it.asShown() } == before.map { it.asShown() } -> kept(before, planned, verdict)

        after.isEmpty() -> change(SessionChangeKind.REST, "$planned became a rest day.", planned, null, by = by)

        else -> {
            val why = if (by) "" else " Your plan changed after a break, not because of readiness."
            change(SessionChangeKind.EASED, "$planned became $today.$why", planned, today, by = by)
        }
    }
}

private fun kept(before: List<WorkoutSuggestion>, planned: String?, verdict: ReadinessVerdict): SessionChange {
    val hard = before.any { it.type in QUALITY_TYPES || it.type == WorkoutType.LONG || it.type == WorkoutType.RACE }
    val sentence = when {
        verdict == ReadinessVerdict.WATCH -> "$planned stays as planned. Ease off if it feels harder than it should."
        verdict == ReadinessVerdict.EASE && hard -> "$planned stays in your plan today. Go easier than planned if you still feel this way."
        verdict == ReadinessVerdict.EASE -> "$planned is already easy, so it stays. Keep it relaxed."
        else -> "$planned stays as planned."
    }
    return change(SessionChangeKind.KEPT, sentence, planned, planned, by = false)
}

private fun suggestionChange(suggested: WorkoutSuggestion?, eased: WorkoutSuggestion?): SessionChange {
    val before = listOfNotNull(suggested).sessions()
    val after = listOfNotNull(eased ?: suggested).sessions()
    val planned = titles(before)
    val today = titles(after)
    return when {
        before.isEmpty() -> change(SessionChangeKind.NONE, NOTHING_PLANNED, null, today, by = false)
        after.isEmpty() -> change(SessionChangeKind.REST, "$planned became a rest day.", planned, null)
        before == after -> change(SessionChangeKind.KEPT, "$planned stays as suggested.", planned, today, by = false)
        else -> change(SessionChangeKind.EASED, "$planned became $today.", planned, today)
    }
}

private const val NOTHING_PLANNED = "Nothing is planned today, so there is nothing to change."
private const val MINUTES_PER_HOUR = 60
private const val TRACK_STEPS = 1000.0
private const val HALF = 0.5
private const val SLEEP_ROUNDING = 0.0051
