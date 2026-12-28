package org.stride.core.shared.race

import kotlin.time.Instant
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import org.stride.core.science.fuel.FuelIntake
import org.stride.core.science.fuel.FuelSchedule
import org.stride.core.shared.today.TodayFormat

@Serializable
enum class RaceClockPhase {
    /** No start time yet. */
    @SerialName("unset")
    UNSET,

    @SerialName("before")
    BEFORE,

    @SerialName("running")
    RUNNING,

    /** Long past the target: the screen stops counting. */
    @SerialName("over")
    OVER
}

/**
 * What the plan says for this moment, read from the phone's clock alone: nothing here knows where the runner is, so
 * the words say "by the plan", never "you are".
 */
@Serializable
data class RaceClock(
    val phase: RaceClockPhase,
    /** "1 h 12 min" until the start; only [RaceClockPhase.BEFORE]. */
    val toStartText: String? = null,
    /** "1:04:31" since the start; only [RaceClockPhase.RUNNING]. */
    val elapsedText: String? = null,
    /** The next serving, and "12 min" until it ("now" within the minute). Null when none is left. */
    val nextFuel: FuelIntake? = null,
    val nextFuelInText: String? = null,
    /** "45 min": when it is due on the race clock. */
    val nextFuelAtText: String? = null,
    /** The next split mark of the pacing plan by its own time. Null past the finish. */
    val nextSplit: RaceDaySplit? = null
)

object RaceClocks {
    /** Engineering default: an intake stays on screen this long after it was due. */
    const val FUEL_GRACE_SEC = 90

    /** Engineering default: the clock stops counting at this many times the target. */
    const val OVER_FACTOR = 2.0

    /** Engineering default: with no target, after this long. */
    const val OVER_WITHOUT_TARGET_SEC = 8 * 3600.0

    private const val MINUTE = 60

    /** When the race starts or started: the runner's tap, else the gun in the phone's [zone]. Null when neither is set or can be read. */
    fun startOf(inputs: RacePlanInputs, zone: TimeZone): Long? = runCatching {
        val tapped = inputs.startedAt
        if (tapped != null) {
            Instant.parse(tapped).epochSeconds
        } else {
            inputs.startTime?.let { LocalDateTime.parse("${inputs.raceDate}T$it").toInstant(zone).epochSeconds }
        }
    }.getOrNull()

    /**
     * [inputs] with the start put at [time] (HH:mm in [zone]), typed at [nowEpochSec]. A start that was tapped stays one, at the
     * last time the phone's clock showed [time]: the runner is racing, also past midnight (#1325). Else, and when [time] is
     * still to come on race day, it is the planned start.
     */
    fun startingAt(inputs: RacePlanInputs, time: String, nowEpochSec: Long, zone: TimeZone): RacePlanInputs {
        val planned = inputs.copy(startTime = time, startedAt = null)
        if (inputs.startedAt == null) return planned
        return runCatching {
            val typed = LocalTime.parse(time)
            val today = Instant.fromEpochSeconds(nowEpochSec).toLocalDateTime(zone).date
            listOf(LocalDate.parse(inputs.raceDate), today)
                .map { it.atTime(typed).toInstant(zone) }
                .filter { it.epochSeconds <= nowEpochSec }
                .maxOrNull()
        }.getOrNull()?.let { inputs.copy(startedAt = it.toString()) } ?: planned
    }

    /** The state at [nowEpochSec] of a race that started, or starts, at [startEpochSec]. */
    fun at(startEpochSec: Long?, nowEpochSec: Long, pacing: RaceDayModel?, fuel: FuelSchedule?): RaceClock {
        if (startEpochSec == null) return RaceClock(RaceClockPhase.UNSET)
        val elapsed = nowEpochSec - startEpochSec
        return when {
            elapsed < 0 -> RaceClock(RaceClockPhase.BEFORE, toStartText = untilStart(-elapsed))
            nowEpochSec >= overAt(startEpochSec, pacing) -> RaceClock(RaceClockPhase.OVER)
            else -> running(elapsed, pacing, fuel)
        }
    }

    /** The first second at which the clock of a race that started at [startEpochSec] has stopped. */
    fun overAt(startEpochSec: Long, pacing: RaceDayModel?): Long =
        startEpochSec + (pacing?.let { it.targetSec * OVER_FACTOR } ?: OVER_WITHOUT_TARGET_SEC).toLong() + 1

    private fun running(elapsed: Long, pacing: RaceDayModel?, fuel: FuelSchedule?): RaceClock {
        val intake = fuel?.intakes?.firstOrNull { it.atMin * MINUTE + FUEL_GRACE_SEC > elapsed }
        return RaceClock(
            phase = RaceClockPhase.RUNNING,
            elapsedText = TodayFormat.duration(elapsed.toDouble()),
            nextFuel = intake,
            nextFuelInText = intake?.let { until(it.atMin * MINUTE - elapsed) },
            nextFuelAtText = intake?.let { atText(it.atMin) },
            nextSplit = pacing?.splits?.firstOrNull { it.cumulativeSec > elapsed }
        )
    }

    /** A race minute as "45 min" or "2 h 10 min": beside split times, "0:45" would read as seconds. */
    fun atText(minute: Int): String = RaceText.minutes(minute)

    /** A length of time in the same words. */
    fun durationText(seconds: Double): String = RaceText.shortDuration(seconds)

    /** Whole minutes, rounded up: "in 1 min" is never late. */
    private fun until(seconds: Long): String = if (seconds <= 0) "now" else "${(seconds + MINUTE - 1) / MINUTE} min"

    private fun untilStart(seconds: Long): String {
        val minutes = (seconds + MINUTE - 1) / MINUTE
        return atText(minutes.toInt())
    }
}
