package org.stride.feature.onboarding

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.assertEquals
import org.junit.Test
import org.stride.core.data.healthconnect.HealthConnectFailure
import org.stride.core.data.sync.SyncFailure
import org.stride.core.data.sync.SyncPhase
import org.stride.core.data.sync.SyncProgress
import org.stride.core.datastore.UserSettings
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.SportType

/** What the last step says about an import (RVP-045). */
class OnboardingImportTest {
    private val found = ImportFound(runs = 3)

    private fun garmin(settings: UserSettings, progress: SyncProgress = SyncProgress.Idle, connected: Boolean = true) =
        importState(OnboardingSource.GARMIN, connected, settings, progress, found)

    private fun health(settings: UserSettings, progress: SyncProgress = SyncProgress.Idle) =
        importState(OnboardingSource.HEALTH_CONNECT, garminConnected = false, settings, progress, found)

    @Test
    fun garminFollowsItsSync() {
        assertEquals(ImportState.NotConnected, garmin(UserSettings(), connected = false))
        assertEquals(ImportState.Starting, garmin(UserSettings()))
        assertEquals(
            ImportState.Running(SyncPhase.CHECKING.labelRes, null, found),
            garmin(UserSettings(), SyncProgress.Running(SyncPhase.CHECKING, 0, 0)),
            "no share while the size is unknown"
        )
        assertEquals(ImportState.Done(found), garmin(UserSettings(), SyncProgress.Succeeded(1, 3)))
        assertEquals(ImportState.Done(found), garmin(UserSettings(lastSyncEpochSec = 1)), "after the app was restarted")
    }

    @Test
    fun onlyAKeyProblemSendsBackToTheKey() {
        assertEquals(
            ImportState.Failed(SyncFailure.KEY_INVALID.messageRes, reconnect = true),
            garmin(UserSettings(), SyncProgress.Failed(SyncFailure.KEY_INVALID))
        )
        assertEquals(
            ImportState.Failed(SyncFailure.OFFLINE.messageRes, reconnect = false),
            garmin(UserSettings(lastSyncFailure = SyncFailure.OFFLINE.name))
        )
    }

    @Test
    fun healthConnectIsReadOffItsSettings() {
        val on = UserSettings(healthConnectEnabled = true)
        assertEquals(ImportState.NotConnected, health(UserSettings()))
        assertEquals(ImportState.Starting, health(on))
        assertEquals(ImportState.Done(found), health(on.copy(healthConnectLastSyncEpochSec = 1)))
        assertEquals(
            ImportState.Failed(HealthConnectFailure.NO_PERMISSION.messageRes, reconnect = true),
            health(on.copy(healthConnectLastSyncEpochSec = 1, healthConnectFailure = HealthConnectFailure.NO_PERMISSION.name))
        )
        assertEquals(
            ImportState.Starting,
            health(on, SyncProgress.Failed(SyncFailure.KEY_MISSING)),
            "a Garmin failure is not Health Connect's"
        )
    }

    @Test
    fun theDemoAndNoSourceImportNothing() {
        listOf(OnboardingSource.DEMO, OnboardingSource.NONE, null).forEach { source ->
            assertEquals(ImportState.NotConnected, importState(source, true, UserSettings(lastSyncEpochSec = 1), SyncProgress.Idle, found))
        }
    }

    @Test
    fun theSummaryCountsRunsOnly() {
        val day = 86_400L
        fun activity(id: Long, sport: SportType, at: Long, metres: Double) = Activity(
            id = id,
            name = "a",
            sport = sport,
            startEpochSec = at,
            timeZone = null,
            durationSec = 1.0,
            movingTimeSec = null,
            distanceM = metres,
            elevationGainM = null,
            avgHr = null,
            maxHr = null,
            avgSpeedMps = null,
            maxSpeedMps = null,
            avgCadenceSpm = null,
            calories = null,
            source = DataSource.GARMIN
        )
        val summary = importFound(
            listOf(
                activity(1, SportType.RUN, 20 * day, 10_000.0),
                activity(2, SportType.RUN, 10 * day, 21_100.0),
                activity(3, SportType.CYCLE, 1 * day, 80_000.0)
            ),
            races = emptyList(),
            zone = ZoneOffset.UTC
        )
        assertEquals(ImportFound(runs = 2, since = LocalDate.of(1970, 1, 11), longestM = 21_100.0, races = 0), summary)
        assertEquals(ImportFound(), importFound(emptyList(), emptyList(), ZoneOffset.UTC))
    }
}
