package org.stride.core.data.healthconnect

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideLog
import org.stride.core.data.sync.SyncFailure
import org.stride.core.data.sync.SyncLock
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.sync.SyncStatus
import org.stride.core.datastore.UserPreferences

/** What Health Connect allows Stride right now. */
data class HealthConnectAccess(
    val availability: HealthConnectAvailability = HealthConnectAvailability.UNAVAILABLE,
    /** What Stride asks for on this phone. */
    val requested: Set<HealthConnectPermission> = emptySet(),
    val granted: Set<HealthConnectPermission> = emptySet()
) {
    val missing: Set<HealthConnectPermission> get() = requested - granted

    /** At least one thing to read is allowed. */
    val canRead: Boolean get() = granted.any { it in HealthConnectPermission.SOURCES }
}

/** You → Health Connect (INTEG-015); [HealthConnectSettings] is the real one (fakes in screen tests). */
interface HealthConnectController {
    suspend fun access(): HealthConnectAccess

    /** Turns reading on and reads now. Call it once something may be read. */
    suspend fun turnOn()

    /** Turns reading off. What was read stays until "Delete all data". */
    suspend fun turnOff()

    /** Stride came on screen: read what is new, at most every [SYNC_ON_OPEN_SEC]. */
    suspend fun onAppOpened()

    companion object {
        const val SYNC_ON_OPEN_SEC = 15 * 60L
    }
}

@Singleton
class HealthConnectSettings @Inject constructor(
    private val gateway: HealthConnectGateway,
    private val prefs: UserPreferences,
    private val scheduler: HealthConnectScheduling,
    private val status: SyncStatus,
    private val lock: SyncLock,
    private val clock: StrideClock
) : HealthConnectController {
    @Suppress("TooGenericExceptionCaught") // a service that does not answer is shown as "nothing allowed"
    override suspend fun access(): HealthConnectAccess {
        val availability = gateway.availability()
        if (availability != HealthConnectAvailability.AVAILABLE) return HealthConnectAccess(availability)
        return try {
            val client = gateway.client()
            HealthConnectAccess(
                availability = availability,
                requested = client.supportedPermissions(),
                granted = HealthConnectPermission.of(client.permissionController.getGrantedPermissions())
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w("HealthConnect", "could not read the granted permissions: ${e.javaClass.simpleName}")
            HealthConnectAccess(availability, HealthConnectPermission.entries.toSet())
        }
    }

    override suspend fun turnOn() {
        val settings = prefs.current()
        if (settings.demoMode) return
        prefs.setHealthConnectEnabled(true)
        // "Connect Garmin to sync your runs" no longer holds.
        if (settings.lastSyncFailure == SyncFailure.KEY_MISSING.name) prefs.setLastSyncFailure(null)
        if (status.progress.value == SyncProgress.Failed(SyncFailure.KEY_MISSING)) status.update(SyncProgress.Idle)
        scheduler.schedulePeriodic()
        scheduler.syncNow()
    }

    override suspend fun turnOff() {
        scheduler.cancelAll()
        // After a read in flight, so it can't store its token again.
        lock.withLock { prefs.setHealthConnectEnabled(false) }
    }

    override suspend fun onAppOpened() {
        val settings = prefs.currentOrNull() ?: return
        if (!settings.healthConnectEnabled || settings.demoMode) return
        scheduler.schedulePeriodic()
        val last = settings.healthConnectLastSyncEpochSec
        if (last == null || clock.now().epochSecond - last >= HealthConnectController.SYNC_ON_OPEN_SEC) scheduler.syncNow()
    }
}
