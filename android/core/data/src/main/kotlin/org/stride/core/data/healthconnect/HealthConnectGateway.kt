package org.stride.core.data.healthconnect

import android.app.ActivityManager
import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Whether Health Connect can be used on this phone. */
enum class HealthConnectAvailability {
    AVAILABLE,

    /** Android 13 and lower: the Health Connect app is missing or too old. */
    UPDATE_REQUIRED,

    /** Never on this phone or profile (a work profile, for example). */
    UNAVAILABLE
}

/**
 * The Health Connect permissions Stride uses (INTEG-015): read-only, and each one read by [HealthConnectSyncer].
 * The app manifest declares exactly these.
 */
enum class HealthConnectPermission(val id: String) {
    RUNS(HealthPermission.getReadPermission(ExerciseSessionRecord::class)),
    DISTANCE(HealthPermission.getReadPermission(DistanceRecord::class)),
    HEART_RATE(HealthPermission.getReadPermission(HeartRateRecord::class)),
    SPEED(HealthPermission.getReadPermission(SpeedRecord::class)),
    RESTING_HR(HealthPermission.getReadPermission(RestingHeartRateRecord::class)),
    HRV(HealthPermission.getReadPermission(HeartRateVariabilityRmssdRecord::class)),
    SLEEP(HealthPermission.getReadPermission(SleepSessionRecord::class)),

    /** Records from more than 30 days before the first permission. */
    HISTORY(HealthPermission.PERMISSION_READ_HEALTH_DATA_HISTORY),

    /** Reading while Stride is not open: the daily read and the morning report. */
    BACKGROUND(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND);

    companion object {
        /** With none of these there is nothing to read. */
        val SOURCES = setOf(RUNS, RESTING_HR, HRV, SLEEP)

        fun of(ids: Set<String>): Set<HealthConnectPermission> = entries.filter { it.id in ids }.toSet()
    }
}

/** The way to Health Connect; tests give it a fake [HealthConnectClient]. */
interface HealthConnectGateway {
    fun availability(): HealthConnectAvailability

    /** Only when [availability] is [HealthConnectAvailability.AVAILABLE]. */
    fun client(): HealthConnectClient

    /** Stride is on screen, so it may read without [HealthConnectPermission.BACKGROUND]. */
    fun isInForeground(): Boolean
}

/** The permissions this phone's Health Connect can grant: older versions have no history or background permission. */
internal fun HealthConnectClient.supportedPermissions(): Set<HealthConnectPermission> {
    fun has(feature: Int) = features.getFeatureStatus(feature) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
    return HealthConnectPermission.entries.filter {
        when (it) {
            HealthConnectPermission.HISTORY -> has(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_HISTORY)
            HealthConnectPermission.BACKGROUND -> has(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND)
            else -> true
        }
    }.toSet()
}

@Singleton
class AndroidHealthConnectGateway @Inject constructor(@ApplicationContext private val context: Context) : HealthConnectGateway {
    override fun availability(): HealthConnectAvailability = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> HealthConnectAvailability.AVAILABLE
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> HealthConnectAvailability.UPDATE_REQUIRED
        else -> HealthConnectAvailability.UNAVAILABLE
    }

    override fun client(): HealthConnectClient = HealthConnectClient.getOrCreate(context)

    override fun isInForeground(): Boolean {
        val state = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(state)
        return state.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }
}
