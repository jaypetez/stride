package org.stride.core.data.healthconnect

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.reflect.KClass
import org.stride.core.database.entity.StrengthRecordedEntity
import org.stride.core.model.SportType
import org.stride.core.shared.health.HealthDay
import org.stride.core.shared.health.HealthDistance
import org.stride.core.shared.health.HealthImport
import org.stride.core.shared.health.HealthReading
import org.stride.core.shared.health.HealthSample
import org.stride.core.shared.health.HealthSession
import org.stride.core.shared.health.HealthSleep
import org.stride.core.shared.health.HealthSleepStage

/** What changed since a token was issued. */
internal class HealthChanges(val records: List<Record>, val deletedIds: Set<String>, val nextToken: String)

/**
 * Reads Health Connect records as core:shared's health types, all pages of them. [granted] decides what is asked for:
 * a type without permission reads as empty. [beforeRead] runs before every call and may throw to stop.
 */
internal class HealthConnectReader(
    private val client: HealthConnectClient,
    private val granted: Set<HealthConnectPermission>,
    private val zone: ZoneId,
    private val beforeRead: () -> Unit
) {
    suspend fun token(types: Set<KClass<out Record>>): String {
        beforeRead()
        return client.getChangesToken(ChangesTokenRequest(types))
    }

    /** Every change since [token], or null when it has expired. */
    suspend fun changes(token: String): HealthChanges? {
        val records = mutableListOf<Record>()
        val deleted = mutableSetOf<String>()
        var next = token
        do {
            beforeRead()
            val page = client.getChanges(next)
            if (page.changesTokenExpired) return null
            page.changes.forEach { change ->
                when (change) {
                    is UpsertionChange -> records += change.record
                    is DeletionChange -> deleted += change.recordId
                }
            }
            next = page.nextChangesToken
        } while (page.hasMore)
        return HealthChanges(records, deleted, next)
    }

    /** Runs and the other sports Stride counts as load. */
    suspend fun sessions(from: Instant, to: Instant): List<HealthSession> =
        read(ExerciseSessionRecord::class, HealthConnectPermission.RUNS, from, to).mapNotNull(::session)

    /** Strength sessions that started from [from] on: only the day and the length, for ticking off the day's session. */
    suspend fun strength(from: Instant, to: Instant): List<StrengthRecordedEntity> =
        read(ExerciseSessionRecord::class, HealthConnectPermission.RUNS, from, to)
            .filter { it.exerciseType in STRENGTH_TYPES && !it.startTime.isBefore(from) }
            .map {
                StrengthRecordedEntity(
                    recordId = it.metadata.id,
                    date = date(it.startTime, it.startZoneOffset),
                    durationSec = Duration.between(it.startTime, it.endTime).seconds.toInt()
                )
            }

    suspend fun distances(session: HealthSession): List<HealthDistance> =
        read(DistanceRecord::class, HealthConnectPermission.DISTANCE, session.start, session.end).map {
            HealthDistance(it.startTime.toEpochMilli(), it.endTime.toEpochMilli(), it.distance.inMeters, it.origin)
        }

    suspend fun heartRate(session: HealthSession): List<HealthSample> =
        read(HeartRateRecord::class, HealthConnectPermission.HEART_RATE, session.start, session.end).flatMap { record ->
            record.samples.map { HealthSample(it.time.toEpochMilli(), it.beatsPerMinute.toDouble(), record.origin) }
        }

    suspend fun speed(session: HealthSession): List<HealthSample> =
        read(SpeedRecord::class, HealthConnectPermission.SPEED, session.start, session.end).flatMap { record ->
            record.samples.map { HealthSample(it.time.toEpochMilli(), it.speed.inMetersPerSecond, record.origin) }
        }

    /** Resting HR, HRV and sleep per local date. A night is dated by its end, so it is read from a day earlier. */
    suspend fun days(from: Instant, to: Instant): Map<String, HealthDay> = HealthImport.days(
        restingHr = read(RestingHeartRateRecord::class, HealthConnectPermission.RESTING_HR, from, to).map {
            HealthReading(date(it.time, it.zoneOffset), it.time.toEpochMilli(), it.beatsPerMinute.toDouble(), it.origin)
        },
        hrv = read(HeartRateVariabilityRmssdRecord::class, HealthConnectPermission.HRV, from.minus(NIGHT), to).map {
            HealthReading(date(it.time, it.zoneOffset), it.time.toEpochMilli(), it.heartRateVariabilityMillis, it.origin)
        },
        sleep = read(SleepSessionRecord::class, HealthConnectPermission.SLEEP, from.minus(NIGHT), to).map(::sleep)
    )

    /** The run or other session [record] holds, or null for a sport Stride does not read. */
    fun session(record: ExerciseSessionRecord): HealthSession? {
        val sport = OTHER_SPORTS[record.exerciseType]
        if (sport == null && record.exerciseType !in RUNNING_TYPES) return null
        // Yoga is stored as "other": its name says what it was.
        val yoga = record.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_YOGA
        return HealthSession(
            recordId = record.metadata.id,
            origin = record.origin,
            startMs = record.startTime.toEpochMilli(),
            endMs = record.endTime.toEpochMilli(),
            timeZone = record.startZoneOffset?.id,
            treadmill = record.exerciseType == ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL,
            title = record.title?.takeIf { it.isNotBlank() } ?: YOGA_NAME.takeIf { yoga },
            pausedMs = record.segments
                .filter { it.segmentType == ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE }
                .sumOf { Duration.between(it.startTime, it.endTime).toMillis() },
            sport = sport
        )
    }

    /** The local date a wellness [record] counts towards, or null for any other type. */
    fun wellnessDate(record: Record): String? = when (record) {
        is RestingHeartRateRecord -> date(record.time, record.zoneOffset)
        is HeartRateVariabilityRmssdRecord -> date(record.time, record.zoneOffset)
        is SleepSessionRecord -> date(record.endTime, record.endZoneOffset)
        else -> null
    }

    private fun sleep(record: SleepSessionRecord) = HealthSleep(
        date = date(record.endTime, record.endZoneOffset),
        startMs = record.startTime.toEpochMilli(),
        endMs = record.endTime.toEpochMilli(),
        origin = record.origin,
        stages = record.stages.map {
            HealthSleepStage(it.startTime.toEpochMilli(), it.endTime.toEpochMilli(), asleep = it.stage !in AWAKE_STAGES)
        }
    )

    private fun date(time: Instant, offset: ZoneOffset?): String = time.atZone(offset ?: zone).toLocalDate().toString()

    private suspend fun <T : Record> read(type: KClass<T>, permission: HealthConnectPermission, from: Instant, to: Instant): List<T> {
        if (permission !in granted || !from.isBefore(to)) return emptyList()
        val out = mutableListOf<T>()
        var page: String? = null
        do {
            beforeRead()
            val response = client.readRecords(ReadRecordsRequest(type, TimeRangeFilter.between(from, to), pageToken = page))
            out += response.records
            page = response.pageToken
            // The last page's token is "" on some Android 12 and 13 versions.
        } while (!page.isNullOrEmpty())
        return out
    }

    private val Record.origin: String get() = metadata.dataOrigin.packageName
    private val HealthSession.start: Instant get() = Instant.ofEpochMilli(startMs)

    // The range excludes its end; a sample at the very end of the run belongs to it.
    private val HealthSession.end: Instant get() = Instant.ofEpochMilli(endMs + 1)

    companion object {
        /** How far before a day its night can start. */
        val NIGHT: Duration = Duration.ofDays(1)

        val RUN_RECORDS: Set<KClass<out Record>> = setOf(ExerciseSessionRecord::class)

        private val RUNNING_TYPES = setOf(
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL
        )

        /** The other sports read for training load (total load, never running load). */
        private val OTHER_SPORTS = mapOf(
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING to SportType.WALK,
            ExerciseSessionRecord.EXERCISE_TYPE_HIKING to SportType.HIKE,
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING to SportType.CYCLE,
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY to SportType.CYCLE,
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL to SportType.SWIM,
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER to SportType.SWIM,
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING to SportType.STRENGTH,
            ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING to SportType.STRENGTH,
            ExerciseSessionRecord.EXERCISE_TYPE_YOGA to SportType.OTHER
        )
        private const val YOGA_NAME = "Yoga"

        private val STRENGTH_TYPES = setOf(
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
            ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING,
            ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS
        )
        private val AWAKE_STAGES = setOf(
            SleepSessionRecord.STAGE_TYPE_AWAKE,
            SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
            SleepSessionRecord.STAGE_TYPE_OUT_OF_BED
        )

        /** The wellness record types [granted] allows. */
        fun wellnessRecords(granted: Set<HealthConnectPermission>): Set<KClass<out Record>> = buildSet {
            if (HealthConnectPermission.RESTING_HR in granted) add(RestingHeartRateRecord::class)
            if (HealthConnectPermission.HRV in granted) add(HeartRateVariabilityRmssdRecord::class)
            if (HealthConnectPermission.SLEEP in granted) add(SleepSessionRecord::class)
        }
    }
}
