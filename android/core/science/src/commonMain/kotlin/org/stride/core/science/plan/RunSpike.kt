package org.stride.core.science.plan

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.model.Units
import org.stride.core.science.util.DateKeys
import org.stride.core.science.util.jsRound
import org.stride.core.science.util.toFixedString

/*
 * The single-run spike as information about a run already done or planned: how it compares with the longest run of the 30
 * days before it. The plan's own cap (LoadGuardrail.kt) uses the same limit; this only informs. Mirrors
 * packages/core/src/coach/run-spike.ts; sentences are contract text (docs/science/daniels.md#run-spike).
 */

/** Engineering default: runs needed in the 30 days before, else there is nothing to compare with. */
const val RUN_SPIKE_MIN_RUNS = 3

/** Above this multiple of the longest run: Frandsen et al. 2025's "moderate" spike (+30%). */
const val RUN_SPIKE_MODERATE_RATIO = 1.3

/** Above this multiple: their "large" spike (more than double). */
const val RUN_SPIKE_LARGE_RATIO = 2.0

/** What the evidence is, and is not. */
const val RUN_SPIKE_EVIDENCE =
    "From one large study that followed about 5,200 runners (Frandsen 2025). Injuries were more common after a run more " +
        "than 10% longer than the longest of the 30 days before. It shows a link, not a cause, and it has better support " +
        "than weekly load ratios."

private const val M_PER_MILE = 1609.344

@Serializable
data class RunDistance(val date: String, val distanceM: Double)

@Serializable
enum class RunSpikeStatus(val word: String) {
    @SerialName("usual")
    USUAL("Usual"),

    @SerialName("longer")
    LONGER("Longer than usual"),

    @SerialName("much_longer")
    MUCH_LONGER("Much longer than usual"),

    @SerialName("double")
    DOUBLE("More than double"),

    @SerialName("no_data")
    NO_DATA("Not enough data yet");

    /** True when the run is a spike. */
    val isSpike: Boolean get() = this == LONGER || this == MUCH_LONGER || this == DOUBLE
}

/**
 * One run against the runs of the 30 days before it. [longestM] on [longestDate] is the longest of them; longer than
 * [limitM] is a spike; [percentLonger] is negative for a shorter run; [runs] counts the earlier runs.
 */
@Serializable
data class RunSpike(
    val date: String,
    val distanceM: Double,
    val status: RunSpikeStatus,
    val word: String,
    val longestM: Double? = null,
    val longestDate: String? = null,
    val limitM: Double? = null,
    val percentLonger: Int? = null,
    val runs: Int,
    val sentence: String
)

/** What to do after a spike, at the end of its sentence. */
private const val SPIKE_ADVICE = ", so keep the next days easy"

private fun distanceText(m: Double, units: Units): String =
    if (units == Units.IMPERIAL) "${toFixedString(m / M_PER_MILE, 1)} mi" else "${toFixedString(m / 1000, 1)} km"

private fun spikeStatus(distanceM: Double, longestM: Double, limitM: Double): RunSpikeStatus {
    val ratio = distanceM / longestM
    return when {
        distanceM <= limitM + SINGLE_RUN_SPIKE_TOLERANCE_M -> RunSpikeStatus.USUAL
        ratio > RUN_SPIKE_LARGE_RATIO -> RunSpikeStatus.DOUBLE
        ratio > RUN_SPIKE_MODERATE_RATIO -> RunSpikeStatus.MUCH_LONGER
        else -> RunSpikeStatus.LONGER
    }
}

/**
 * Compares [run] with the runs of the 30 days before its day. Informational: it never changes a plan. While a check-in
 * rests today ([resting]) the sentence says nothing about the days to come. Mirrors run-spike.ts#runSpike.
 */
fun runSpike(run: RunDistance, history: List<RunDistance>, units: Units = Units.METRIC, resting: Boolean = false): RunSpike {
    val date = DateKeys.toDateKey(run.date)
    val from = DateKeys.addDays(date, -SINGLE_RUN_SPIKE_WINDOW_DAYS)
    val prior = history.map { it.copy(date = DateKeys.toDateKey(it.date)) }
        .filter { it.distanceM > 0 && it.date >= from && it.date < date }
    val n = prior.size
    if (n < RUN_SPIKE_MIN_RUNS) {
        return RunSpike(
            date = date,
            distanceM = run.distanceM,
            status = RunSpikeStatus.NO_DATA,
            word = RunSpikeStatus.NO_DATA.word,
            runs = n,
            sentence = "Only $n run${if (n == 1) "" else "s"} in the 30 days before (needs $RUN_SPIKE_MIN_RUNS), so there is " +
                "nothing to compare this run with yet."
        )
    }
    // The latest of equally long runs.
    val longest = prior.maxWith(compareBy({ it.distanceM }, { it.date }))
    val limitM = singleRunLimitM(longest.distanceM)
    val ratio = run.distanceM / longest.distanceM
    val status = spikeStatus(run.distanceM, longest.distanceM, limitM)
    val percent = jsRound((ratio - 1) * 100).toInt()
    val what = "This run of ${distanceText(run.distanceM, units)} is"
    val than = "your longest of the 30 days before (${distanceText(longest.distanceM, units)})"
    return RunSpike(
        date = date,
        distanceM = run.distanceM,
        status = status,
        word = status.word,
        longestM = longest.distanceM,
        longestDate = longest.date,
        limitM = limitM,
        percentLonger = percent,
        runs = n,
        sentence = when {
            status.isSpike ->
                "$what $percent% longer than $than. Runs like this were followed by more injuries in a large study" +
                    "${if (resting) "" else SPIKE_ADVICE}."

            ratio > 1 -> "$what about as long as $than."

            else -> "$what no longer than $than."
        }
    )
}

/**
 * The longest-run check of the last [days] days: the biggest spike, else the longest run that has nothing to compare it with yet
 * ([RunSpikeStatus.NO_DATA]), which is no all-clear. Null only when every run was as long as usual, or none was run. Mirrors
 * run-spike.ts#longestRunCheck.
 */
fun longestRunCheck(
    runs: List<RunDistance>,
    asOf: String,
    units: Units = Units.METRIC,
    days: Int = 7,
    resting: Boolean = false
): RunSpike? {
    recentRunSpike(runs, asOf, units, days, resting)?.let { return it }
    val end = DateKeys.toDateKey(asOf)
    val from = DateKeys.addDays(end, -(days - 1))
    return runs.filter { it.distanceM > 0 && DateKeys.toDateKey(it.date) in from..end }
        .map { runSpike(it, runs, units, resting) }
        .filter { it.status == RunSpikeStatus.NO_DATA }
        .maxByOrNull { it.distanceM }
}

/** The biggest spike among the runs of the last [days] days, or null when none was one. Mirrors run-spike.ts#recentRunSpike. */
fun recentRunSpike(
    runs: List<RunDistance>,
    asOf: String,
    units: Units = Units.METRIC,
    days: Int = 7,
    resting: Boolean = false
): RunSpike? {
    val end = DateKeys.toDateKey(asOf)
    val from = DateKeys.addDays(end, -(days - 1))
    return runs.filter { DateKeys.toDateKey(it.date) in from..end }
        .map { runSpike(it, runs, units, resting) }
        .filter { it.status.isSpike }
        .maxByOrNull { it.percentLonger ?: 0 }
}
