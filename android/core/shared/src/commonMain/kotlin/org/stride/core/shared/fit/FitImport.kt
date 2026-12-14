package org.stride.core.shared.fit

import kotlin.math.abs
import kotlin.math.max
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.SportType

/** A FIT file imported by hand (IOS-034): the summary to store as an activity, with the file's laps and streams. */
class ImportedFit(val activity: Activity, val fit: FitActivity)

/**
 * FIT files imported from the Files app or the share sheet (IOS-034): the activity an imported file is stored as, its
 * id, and when two recordings are the same run, so an import never duplicates a Garmin activity or an earlier import.
 * The apps only read the file (FIT SDK) and store the rows. Pure: no I/O, never throws.
 */
object FitImport {
    /** Two recordings of one run start within this many seconds of each other... */
    const val SAME_START_TOLERANCE_SEC = 120L

    /** ...and their distances differ by at most this fraction of the longer one... */
    const val SAME_DISTANCE_FRACTION = 0.05

    /** ...or by this many metres, whichever is more (a short run, GPS against a footpod). */
    const val SAME_DISTANCE_MIN_M = 100.0

    /**
     * Cadence of a file without a session sport is read as a run's: an imported file is stored as a run unless it
     * says otherwise. Pass it to [FitActivityMapper.map] with the imported id to get the same laps and streams.
     */
    const val FALLBACK_IS_RUN = true

    /** FIT `sport` enum values Stride names; any other value is [SportType.OTHER]. */
    private val sports = mapOf(
        FitActivityMapper.SPORT_RUNNING to SportType.RUN,
        2 to SportType.CYCLE,
        5 to SportType.SWIM,
        11 to SportType.WALK,
        17 to SportType.HIKE
    )

    /**
     * The id an imported file is stored under: minus its start (Unix seconds). Negative, so it never collides with a
     * Garmin activity id, and the same for every import of one file, so importing it again updates the same row.
     */
    fun importId(startEpochSec: Long): Long = -startEpochSec

    /** The activity and laps and streams of an imported file, or null when no record has a usable timestamp. */
    fun read(messages: FitMessages): ImportedFit? {
        val first = messages.records.mapNotNull { it.timestamp }.minOrNull() ?: return null
        // A file timed from the FIT epoch itself has no real start, so it can't be placed on a day.
        if (first <= 0) return null
        val start = first + FitActivityMapper.FIT_EPOCH_OFFSET_SEC
        val id = importId(start)
        val fit = FitActivityMapper.map(messages, id, FALLBACK_IS_RUN) ?: return null
        val sport = messages.sport?.let { sports[it] ?: SportType.OTHER } ?: SportType.RUN
        return ImportedFit(summary(fit, messages, sport, start), fit)
    }

    /**
     * The summary Garmin would have sent, from the file: elapsed and timer time and ascent from the laps, distance
     * from the laps (else the furthest distance sample), heart rate, speed and cadence from the streams.
     */
    private fun summary(fit: FitActivity, messages: FitMessages, sport: SportType, start: Long): Activity {
        val streams = fit.streams
        val elapsed = messages.laps.mapNotNull { it.totalElapsedTime }.takeIf { it.isNotEmpty() }?.sum()
            ?: streams.timeSec.last()
        val moving = messages.laps.mapNotNull { it.totalTimerTime }.takeIf { it.isNotEmpty() }?.sum()
        val distance = fit.laps.sumOf { it.distanceM }.takeIf { it > 0.0 } ?: streams.distanceM.finiteMax() ?: 0.0
        val active = moving ?: elapsed
        return Activity(
            id = streams.activityId,
            name = "Imported ${sport.label.lowercase()}",
            sport = sport,
            startEpochSec = start,
            timeZone = null,
            durationSec = elapsed,
            movingTimeSec = moving,
            distanceM = distance,
            elevationGainM = fit.laps.mapNotNull { it.elevationGainM }.takeIf { it.isNotEmpty() }?.sum(),
            avgHr = streams.heartRate.finiteMean(),
            maxHr = streams.heartRate.finiteMax(),
            avgSpeedMps = if (active > 0.0 && distance > 0.0) distance / active else null,
            maxSpeedMps = streams.speedMps.finiteMax(),
            avgCadenceSpm = streams.cadenceSpm.finiteMean(),
            calories = null,
            source = DataSource.FIT_IMPORT
        )
    }

    /** True when [a] and [b] are two recordings of one run: the same start, give or take, and the same distance. */
    fun isSameRun(a: Activity, b: Activity): Boolean {
        if (abs(a.startEpochSec - b.startEpochSec) > SAME_START_TOLERANCE_SEC) return false
        val tolerance = max(SAME_DISTANCE_MIN_M, SAME_DISTANCE_FRACTION * max(a.distanceM, b.distanceM))
        return abs(a.distanceM - b.distanceM) <= tolerance
    }

    /**
     * The stored activity an import of [candidate] would duplicate: the same file imported before (its id), else the
     * same run from any source. Null when the run is new.
     */
    fun duplicateOf(candidate: Activity, stored: List<Activity>): Activity? =
        stored.firstOrNull { it.id == candidate.id } ?: stored.firstOrNull { isSameRun(candidate, it) }

    /**
     * Ids of the [stored] imports that [incoming] synced activities replace. The synced copy wins: it carries the
     * activity's name, zone and calories, and sync downloads its own FIT file.
     */
    fun importsReplacedBy(incoming: List<Activity>, stored: List<Activity>): List<Long> {
        val synced = incoming.filter { it.source != DataSource.FIT_IMPORT }
        return stored.filter { s -> s.source == DataSource.FIT_IMPORT && synced.any { isSameRun(it, s) } }.map { it.id }
    }

    private fun DoubleArray?.finiteMax(): Double? = this?.filter { it.isFinite() }?.maxOrNull()

    private fun DoubleArray?.finiteMean(): Double? = this?.filter { it.isFinite() }?.takeIf { it.isNotEmpty() }?.average()
}
