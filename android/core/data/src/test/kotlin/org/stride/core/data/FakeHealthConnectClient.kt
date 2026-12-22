package org.stride.core.data

import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.aggregate.AggregationResult
import androidx.health.connect.client.aggregate.AggregationResultGroupedByDuration
import androidx.health.connect.client.aggregate.AggregationResultGroupedByPeriod
import androidx.health.connect.client.changes.Change
import androidx.health.connect.client.changes.DeletionChange
import androidx.health.connect.client.changes.UpsertionChange
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.request.AggregateGroupByDurationRequest
import androidx.health.connect.client.request.AggregateGroupByPeriodRequest
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ChangesTokenRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.response.ChangesResponse
import androidx.health.connect.client.response.InsertRecordsResponse
import androidx.health.connect.client.response.ReadRecordResponse
import androidx.health.connect.client.response.ReadRecordsResponse
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import kotlin.reflect.KClass
import org.stride.core.data.healthconnect.HealthConnectAvailability
import org.stride.core.data.healthconnect.HealthConnectGateway
import org.stride.core.data.healthconnect.HealthConnectPermission
import org.stride.core.data.healthconnect.HealthConnectScheduling

/** Metadata as Health Connect returns it: with the record id and the app that wrote it (its constructor is internal). */
fun healthMetadata(id: String, origin: String = "watch.app"): Metadata = Metadata::class.java
    .getConstructor(
        Int::class.java,
        String::class.java,
        DataOrigin::class.java,
        Instant::class.java,
        String::class.java,
        Long::class.java,
        Device::class.java
    )
    .newInstance(Metadata.RECORDING_METHOD_ACTIVELY_RECORDED, id, DataOrigin(origin), Instant.EPOCH, null, 0L, null)

/**
 * An in-memory Health Connect that behaves as documented for what Stride uses: reads need the type's permission, come in
 * pages of two, and changes tokens list what happened to their types since they were issued, or are expired.
 */
class FakeHealthConnectClient :
    HealthConnectClient,
    HealthConnectFeatures,
    PermissionController {
    val granted: MutableSet<HealthConnectPermission> = HealthConnectPermission.entries.toMutableSet()

    /** The features of a recent version; an older one has neither past data nor background access. */
    var featuresAvailable = true

    private val records = linkedMapOf<String, Record>()
    private val log = mutableListOf<Pair<KClass<out Record>, Change>>()
    private val tokens = mutableMapOf<String, Pair<Set<KClass<out Record>>, Int>>()
    private val expired = mutableSetOf<String>()

    /** Every read: its type and start time. */
    val reads = mutableListOf<Pair<KClass<out Record>, Instant?>>()
    val tokenRequests = mutableListOf<Set<KClass<out Record>>>()
    var changesCalls = 0

    /** Called before every read, e.g. to throw or to enter demo mode. */
    var onRead: (KClass<out Record>) -> Unit = {}

    fun put(vararg added: Record) = added.forEach {
        records[it.metadata.id] = it
        log += it::class to UpsertionChange(it)
    }

    fun delete(id: String) {
        val record = records.remove(id) ?: return
        log += record::class to DeletionChange(id)
    }

    fun expireTokens() {
        expired += tokens.keys
    }

    private fun require(type: KClass<out Record>) {
        val permission = PERMISSIONS.getValue(type)
        if (permission !in granted) throw SecurityException("no ${permission.name}")
    }

    @Suppress("UNCHECKED_CAST")
    override suspend fun <T : Record> readRecords(request: ReadRecordsRequest<T>): ReadRecordsResponse<T> {
        onRead(request.recordType)
        require(request.recordType)
        val from = checkNotNull(request.timeRangeFilter.startTime)
        val to = checkNotNull(request.timeRangeFilter.endTime)
        if (request.pageToken == null) reads += request.recordType to from
        val matching = records.values.filter { it::class == request.recordType }.filter {
            val (start, end) = it.range()
            start < to && end >= from
        }
        val offset = request.pageToken?.toInt() ?: 0
        val next = (offset + PAGE).takeIf { it < matching.size }
        return ReadRecordsResponse(matching.drop(offset).take(PAGE) as List<T>, next?.toString() ?: "")
    }

    override suspend fun getChangesToken(request: ChangesTokenRequest): String {
        val types = TYPES.filter { it in request.recordTypes }.toSet()
        types.forEach(::require)
        tokenRequests += types
        return newToken(types, log.size)
    }

    private fun newToken(types: Set<KClass<out Record>>, position: Int): String =
        "token-${tokens.size}".also { tokens[it] = types to position }

    override suspend fun getChanges(changesToken: String): ChangesResponse {
        changesCalls++
        val (types, position) = tokens.getValue(changesToken)
        types.forEach(::require)
        if (changesToken in expired) return ChangesResponse(emptyList(), changesToken, false, true)
        val end = minOf(position + PAGE, log.size)
        val page = log.subList(position, end).filter { it.first in types }.map { it.second }
        return ChangesResponse(page, newToken(types, end), end < log.size, false)
    }

    override val features: HealthConnectFeatures get() = this

    override fun getFeatureStatus(feature: Int): Int =
        if (featuresAvailable) HealthConnectFeatures.FEATURE_STATUS_AVAILABLE else HealthConnectFeatures.FEATURE_STATUS_UNAVAILABLE

    override val permissionController: PermissionController get() = this

    override suspend fun getGrantedPermissions(): Set<String> = granted.map { it.id }.toSet()

    override suspend fun revokeAllPermissions() = granted.clear()

    // Stride only reads: everything below must never be called.

    override suspend fun insertRecords(records: List<Record>): InsertRecordsResponse = readOnly()

    override suspend fun updateRecords(records: List<Record>) = readOnly()

    override suspend fun deleteRecords(recordType: KClass<out Record>, recordIdsList: List<String>, clientRecordIdsList: List<String>) =
        readOnly()

    override suspend fun deleteRecords(recordType: KClass<out Record>, timeRangeFilter: TimeRangeFilter) = readOnly()

    override suspend fun <T : Record> readRecord(recordType: KClass<T>, recordId: String): ReadRecordResponse<T> = readOnly()

    override suspend fun aggregate(request: AggregateRequest): AggregationResult = readOnly()

    override suspend fun aggregateGroupByDuration(request: AggregateGroupByDurationRequest): List<AggregationResultGroupedByDuration> =
        readOnly()

    override suspend fun aggregateGroupByPeriod(request: AggregateGroupByPeriodRequest): List<AggregationResultGroupedByPeriod> =
        readOnly()

    private fun readOnly(): Nothing = throw AssertionError("not used by Stride")

    private fun Record.range(): Pair<Instant, Instant> = when (this) {
        is ExerciseSessionRecord -> startTime to endTime
        is DistanceRecord -> startTime to endTime
        is HeartRateRecord -> startTime to endTime
        is SpeedRecord -> startTime to endTime
        is SleepSessionRecord -> startTime to endTime
        is RestingHeartRateRecord -> time to time
        is HeartRateVariabilityRmssdRecord -> time to time
        else -> error("unexpected ${this::class}")
    }

    private companion object {
        const val PAGE = 2
        val PERMISSIONS: Map<KClass<out Record>, HealthConnectPermission> = mapOf(
            ExerciseSessionRecord::class to HealthConnectPermission.RUNS,
            DistanceRecord::class to HealthConnectPermission.DISTANCE,
            HeartRateRecord::class to HealthConnectPermission.HEART_RATE,
            SpeedRecord::class to HealthConnectPermission.SPEED,
            RestingHeartRateRecord::class to HealthConnectPermission.RESTING_HR,
            HeartRateVariabilityRmssdRecord::class to HealthConnectPermission.HRV,
            SleepSessionRecord::class to HealthConnectPermission.SLEEP
        )
        val TYPES = PERMISSIONS.keys
    }
}

class FakeHealthGateway(val client: FakeHealthConnectClient = FakeHealthConnectClient()) : HealthConnectGateway {
    var availability = HealthConnectAvailability.AVAILABLE
    var foreground = true

    override fun availability() = availability

    override fun client(): HealthConnectClient = client

    override fun isInForeground() = foreground
}

/** Counts scheduling calls. */
class FakeHealthScheduling : HealthConnectScheduling {
    var now = 0
    var periodic = 0
    var cancelled = 0

    override fun syncNow() {
        now++
    }

    override fun schedulePeriodic() {
        periodic++
    }

    override fun cancelAll() {
        cancelled++
    }
}
