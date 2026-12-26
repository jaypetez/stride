package org.stride.core.data.sync

import javax.inject.Inject
import org.stride.core.data.healthconnect.HealthConnectSyncer
import org.stride.core.data.healthconnect.HealthSyncOutcome
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.UserPreferences

/** The sources the background jobs sync (INTEG-015). Each settles its own failure, so one never stops the other. */
class SyncSources @Inject constructor(
    private val garmin: GarminSyncer,
    private val healthConnect: HealthConnectSyncer,
    private val secrets: SecretStore,
    private val prefs: UserPreferences
) {
    /**
     * The Garmin sync. Without a key it reports "Connect Garmin", unless Health Connect is the runner's source. While
     * the settings cannot be read it does nothing, not even note a failure, and WorkManager tries again later.
     */
    suspend fun garmin(): SyncOutcome {
        val settings = prefs.currentOrNull() ?: return SyncOutcome.Retry(SyncFailure.UNEXPECTED)
        return if (secrets.apiKey() == null && settings.healthConnectEnabled) SyncOutcome.Success(0) else garmin.sync()
    }

    /**
     * Garmin first: a run it brings is then not read from Health Connect only to be replaced. True when one of them
     * finished, and so matched the new runs to the plan.
     */
    suspend fun all(): Boolean {
        val garmin = garmin()
        val phone = healthConnect.sync()
        return garmin is SyncOutcome.Success || phone is HealthSyncOutcome.Success
    }
}
