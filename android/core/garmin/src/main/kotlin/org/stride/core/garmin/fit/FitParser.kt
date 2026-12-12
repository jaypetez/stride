package org.stride.core.garmin.fit

import com.garmin.fit.Decode
import com.garmin.fit.LapMesg
import com.garmin.fit.MesgBroadcaster
import com.garmin.fit.RecordMesg
import com.garmin.fit.SessionMesg
import java.io.ByteArrayInputStream
import org.stride.core.common.StrideResult
import org.stride.core.shared.fit.FitActivity
import org.stride.core.shared.fit.FitActivityMapper
import org.stride.core.shared.fit.FitLapFields
import org.stride.core.shared.fit.FitMessages
import org.stride.core.shared.fit.FitRecordFields

/** Why a FIT file could not be decoded. Never thrown; returned as a typed result. */
sealed interface FitError {
    data object Empty : FitError

    data object NotFit : FitError

    /** Bad CRC, truncated file or a decoder failure. */
    data class Corrupt(val reason: String) : FitError

    /** The file decoded but contains no record messages. */
    data object NoRecords : FitError
}

/**
 * Decodes FIT bytes with the official Garmin FIT Java SDK. The SDK reads the messages (platform I/O); the shared
 * [FitActivityMapper] (core:shared) turns them into laps and streams, the same mapper iOS's Swift parser uses
 * (IOS-031), so both apps read the same numbers from a file (contracts/fit-golden).
 *
 * Time budget: a 2-hour 1 Hz run (7,200 records) decodes in well under 2 s on
 * the JVM test machine (asserted by `FitParserTest.twoHourRunWithinBudget`).
 */
object FitParser {
    /**
     * Never throws (AUD-028): any decoder failure is [FitError.Corrupt].
     * [fallbackIsRun] is the Garmin summary's sport, used for cadence when the file has no session message.
     */
    @Suppress("TooGenericExceptionCaught") // the SDK throws assorted RuntimeExceptions on hostile input
    fun parse(bytes: ByteArray, activityId: Long, fallbackIsRun: Boolean = false): StrideResult<FitActivity, FitError> = try {
        decode(bytes, activityId, fallbackIsRun)
    } catch (e: RuntimeException) {
        StrideResult.Err(FitError.Corrupt(e::class.java.simpleName))
    }

    @Suppress("ReturnCount") // early returns are typed errors
    private fun decode(bytes: ByteArray, activityId: Long, fallbackIsRun: Boolean): StrideResult<FitActivity, FitError> {
        if (bytes.isEmpty()) return StrideResult.Err(FitError.Empty)
        if (!Decode().isFileFit(ByteArrayInputStream(bytes))) return StrideResult.Err(FitError.NotFit)
        if (!Decode().checkFileIntegrity(ByteArrayInputStream(bytes))) {
            return StrideResult.Err(FitError.Corrupt("integrity check failed (truncated or bad CRC)"))
        }
        val activity = FitActivityMapper.map(read(bytes), activityId, fallbackIsRun) ?: return StrideResult.Err(FitError.NoRecords)
        return StrideResult.Ok(activity)
    }

    /** The record, lap and first session messages of [bytes], as the SDK decodes them. */
    internal fun read(bytes: ByteArray): FitMessages {
        // A fresh decoder: isFileFit/checkFileIntegrity leave a Decode mid-stream.
        val decode = Decode()
        val records = ArrayList<FitRecordFields>(4096)
        val laps = mutableListOf<FitLapFields>()
        var session: SessionMesg? = null
        val broadcaster = MesgBroadcaster(decode)
        broadcaster.addListener { mesg: RecordMesg -> records += mesg.fields() }
        broadcaster.addListener { mesg: LapMesg -> laps += mesg.fields() }
        broadcaster.addListener { mesg: SessionMesg -> if (session == null) session = mesg }
        decode.read(ByteArrayInputStream(bytes), broadcaster, broadcaster)
        return FitMessages(records = records, laps = laps, sport = session?.sport?.value?.toInt())
    }

    private fun RecordMesg.fields() = FitRecordFields(
        timestamp = timestamp?.timestamp,
        heartRate = heartRate?.toDouble(),
        speed = speed?.toDouble(),
        enhancedSpeed = enhancedSpeed?.toDouble(),
        distance = distance?.toDouble(),
        altitude = altitude?.toDouble(),
        enhancedAltitude = enhancedAltitude?.toDouble(),
        cadence = cadence?.toDouble(),
        fractionalCadence = fractionalCadence?.toDouble(),
        positionLat = positionLat,
        positionLong = positionLong
    )

    private fun LapMesg.fields() = FitLapFields(
        startTime = startTime?.timestamp,
        totalTimerTime = totalTimerTime?.toDouble(),
        totalElapsedTime = totalElapsedTime?.toDouble(),
        totalDistance = totalDistance?.toDouble(),
        avgHeartRate = avgHeartRate?.toDouble(),
        maxHeartRate = maxHeartRate?.toDouble(),
        avgSpeed = avgSpeed?.toDouble(),
        enhancedAvgSpeed = enhancedAvgSpeed?.toDouble(),
        totalAscent = totalAscent?.toDouble(),
        avgRunningCadence = avgRunningCadence?.toDouble(),
        avgCadence = avgCadence?.toDouble()
    )
}
