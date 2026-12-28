package org.stride.feature.onboarding

import androidx.annotation.StringRes
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.datetime.toJavaLocalDate
import kotlinx.datetime.toKotlinTimeZone
import org.stride.core.common.StrideClock
import org.stride.core.data.healthconnect.HealthConnectFailure
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.data.repository.RaceRepository
import org.stride.core.data.sync.SyncFailure
import org.stride.core.data.sync.SyncProgress
import org.stride.core.data.sync.orLastFailure
import org.stride.core.datastore.UserSettings
import org.stride.core.model.Activity
import org.stride.core.model.RaceEntry
import org.stride.core.shared.onboarding.ImportedRuns as RunCounts

/** Where the runs come from, chosen on onboarding's second step (RVP-045). */
enum class OnboardingSource { GARMIN, HEALTH_CONNECT, DEMO, NONE }

/** What an import has brought in so far, counted by core:shared as on the iPhone (IOS-135). */
data class ImportFound(
    val runs: Int = 0,
    /** The day of the oldest run. */
    val since: LocalDate? = null,
    val longestM: Double? = null,
    /** Runs that look like races, for the user to confirm in Progress. */
    val races: Int = 0
)

/** Counts what is stored: runs only, and the runs the race scorer took for races. */
fun importFound(activities: List<Activity>, races: List<RaceEntry>, zone: ZoneId): ImportFound {
    val found = RunCounts.of(activities, races = races.count { it.isRace }, zone = zone.toKotlinTimeZone())
    return ImportFound(found.runs, found.since?.toJavaLocalDate(), found.longestM, found.races)
}

/** What is stored on this phone; the database in the app, a flow in tests. */
fun interface ImportedRuns {
    fun observe(): Flow<ImportFound>
}

class StoredImportedRuns @Inject constructor(
    private val activities: ActivityRepository,
    private val races: RaceRepository,
    private val clock: StrideClock
) : ImportedRuns {
    override fun observe(): Flow<ImportFound> = combine(activities.observeActivities(), races.observeRaces()) { stored, found ->
        importFound(stored.map { it.activity }, found, clock.zone())
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class OnboardingImportModule {
    @Binds
    abstract fun importedRuns(impl: StoredImportedRuns): ImportedRuns
}

/** How the import on the last step stands. */
sealed interface ImportState {
    /** The chosen source is not connected yet, or there is none to connect. */
    data object NotConnected : ImportState

    /** Connected; the import has not started (Android starts it, once there is internet). */
    data object Starting : ImportState

    data class Running(@StringRes val phaseRes: Int, val fraction: Float?, val found: ImportFound) : ImportState

    /** [reconnect]: trying again can't help, the connection itself needs a look. */
    data class Failed(@StringRes val messageRes: Int, val reconnect: Boolean) : ImportState

    /** Done. With no runs in it, there was nothing to import. */
    data class Done(val found: ImportFound) : ImportState
}

/** Reads the import of [source] off what the sync stores and says. The demo and "not now" import nothing. */
fun importState(
    source: OnboardingSource?,
    garminConnected: Boolean,
    settings: UserSettings,
    progress: SyncProgress,
    found: ImportFound
): ImportState = when (source) {
    OnboardingSource.GARMIN -> if (garminConnected) garminImport(settings, progress, found) else ImportState.NotConnected

    OnboardingSource.HEALTH_CONNECT -> if (settings.healthConnectEnabled) {
        healthImport(
            settings,
            progress,
            found
        )
    } else {
        ImportState.NotConnected
    }

    OnboardingSource.DEMO, OnboardingSource.NONE, null -> ImportState.NotConnected
}

private fun garminImport(settings: UserSettings, progress: SyncProgress, found: ImportFound): ImportState =
    when (val now = progress.orLastFailure(settings.lastSyncFailure)) {
        is SyncProgress.Running -> now.shown(found)

        is SyncProgress.Failed ->
            ImportState.Failed(now.reason.messageRes, now.reason == SyncFailure.KEY_INVALID || now.reason == SyncFailure.KEY_MISSING)

        is SyncProgress.Succeeded -> ImportState.Done(found)

        SyncProgress.Idle -> if (settings.lastSyncEpochSec == null) ImportState.Starting else ImportState.Done(found)
    }

/** A Health Connect read says only that it runs; how it ended is in the settings. */
private fun healthImport(settings: UserSettings, progress: SyncProgress, found: ImportFound): ImportState {
    val failure = HealthConnectFailure.fromName(settings.healthConnectFailure)
    return when {
        progress is SyncProgress.Running -> progress.shown(found)
        failure != null -> ImportState.Failed(failure.messageRes, reconnect = failure != HealthConnectFailure.UNEXPECTED)
        settings.healthConnectLastSyncEpochSec == null -> ImportState.Starting
        else -> ImportState.Done(found)
    }
}

private fun SyncProgress.Running.shown(found: ImportFound) =
    ImportState.Running(phase.labelRes, fraction.takeIf { total > 0 }, found)
