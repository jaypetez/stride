package org.stride.app

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import org.stride.core.common.ApplicationScope
import org.stride.core.common.StrideLog
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.sync.MorningReportNotifier
import org.stride.core.data.sync.MorningReportScheduling
import org.stride.core.data.sync.SyncAnnouncing
import org.stride.core.data.sync.SyncManager
import org.stride.core.data.sync.SyncNewsNotifier
import org.stride.core.datastore.SecretStore
import org.stride.core.datastore.SyncNotification
import org.stride.core.datastore.UserPreferences
import org.stride.core.datastore.awaitReadable
import org.stride.core.model.CheckInSymptom
import org.stride.feature.widget.WidgetUpdater

@HiltAndroidApp
class StrideApplication :
    Application(),
    Configuration.Provider {
    @Inject lateinit var workerFactory: HiltWorkerFactory

    @Inject lateinit var demoMode: DemoMode

    @Inject lateinit var syncManager: SyncManager

    @Inject lateinit var secretStore: SecretStore

    @Inject lateinit var planAdaptation: PlanAdaptation

    @Inject lateinit var morningReport: MorningReportScheduling

    @Inject lateinit var morningNotifier: MorningReportNotifier

    @Inject lateinit var recomputer: ScienceMetricsRecomputer

    @Inject lateinit var syncNews: SyncAnnouncing

    @Inject lateinit var newsNotifier: SyncNewsNotifier

    @Inject lateinit var widgets: WidgetUpdater

    @Inject lateinit var prefs: UserPreferences

    @Inject @ApplicationScope
    lateinit var appScope: CoroutineScope

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(workerFactory).build()

    override fun onCreate() {
        // StrictMode first (AUD-036), so anything Hilt does on the main thread while injecting
        // this class in super.onCreate() is reported. Crypto is lazy (LazySecretCipher) and the
        // stores below are only read inside appScope, off the main thread.
        DebugTools.install(this)
        super.onCreate()
        appScope.launch {
            // Nothing below may act on settings that could not be read; "Try again" on the shell's page resumes it.
            prefs.awaitReadable()
            // Re-attach the demo database if the app was left in demo mode, and keep
            // the daily Garmin sync scheduled while a key is stored (MVP-008).
            demoMode.restore()
            // RVP-004: after an update, runs scored by the version before are computed again now, not at the next sync.
            rescoreAfterUpdate()
            // The home-screen widgets follow syncs, the plan, check-ins, the date and demo mode from here on.
            widgets.start(appScope)
            if (secretStore.apiKey() != null) syncManager.schedulePeriodic()
            // MVP-028: keep the morning report's chain alive while it is on (a run that died schedules nothing).
            prefs.current().takeIf { it.morningReportEnabled }?.let { morningReport.ensureScheduled(it.morningReportMinute) }
            // PLAN-063: the first open of a new day runs the plan adaptation loop (best effort, off the main thread).
            adaptPlanOnOpen()
            // A change made just now, in a process a background job started, is told as well.
            syncNews.announce(matched = false)
        }
        appScope.launch { withdrawReportWhenHeld(planAdaptation, morningNotifier) }
        appScope.launch { withdrawNewsWhenHeld(planAdaptation, newsNotifier) }
    }

    @Suppress("TooGenericExceptionCaught") // best effort; cancellation is rethrown
    private suspend fun rescoreAfterUpdate() {
        try {
            if (recomputer.recomputeIfOutdated()) StrideLog.i("StrideApplication", "stored loads were computed again after an update")
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w("StrideApplication", "computing stored loads again failed; the next sync tries again", e)
        }
    }

    @Suppress("TooGenericExceptionCaught") // best effort; cancellation is rethrown
    private suspend fun adaptPlanOnOpen() {
        try {
            planAdaptation.adaptIfNewDay()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            StrideLog.w("StrideApplication", "plan adaptation on open failed", e)
        }
    }
}

/** An illness, or a pain that holds today, takes back a morning report that may still name the workout it rules out. */
internal suspend fun withdrawReportWhenHeld(adaptation: PlanAdaptation, notifier: MorningReportNotifier) {
    adaptation.heldNow().collect { notifier.cancel() }
}

/** So do the run's notification, which may name a session, and the plan's: what it offers to undo is not today's plan any more. */
internal suspend fun withdrawNewsWhenHeld(adaptation: PlanAdaptation, notifier: SyncNewsNotifier) {
    adaptation.heldNow().collect {
        notifier.cancel(SyncNotification.RUN_SYNCED)
        notifier.cancel(SyncNotification.PLAN_CHANGED)
    }
}

/** At each answer that holds today. */
private fun PlanAdaptation.heldNow(): Flow<Unit> = merge(answered.filter { it != CheckInSymptom.NONE }.map { }, painHeld)
