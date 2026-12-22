import BackgroundTasks
import Foundation
import Observation

/// Submits background task requests; ``SystemBackgroundScheduler`` is `BGTaskScheduler` (fakes in tests).
protocol BackgroundTaskSubmitting: Sendable {
    func submit(_ request: BGTaskRequest) throws
    /// Cancels every scheduled request ("Delete all data", IOS-050).
    func cancelAll()
}

extension BackgroundTaskSubmitting {
    func cancelAll() {}
}

/// The system scheduler.
struct SystemBackgroundScheduler: BackgroundTaskSubmitting {
    func submit(_ request: BGTaskRequest) throws {
        try BGTaskScheduler.shared.submit(request)
    }

    func cancelAll() {
        BGTaskScheduler.shared.cancelAllTaskRequests()
    }
}

/// The daily background sync (IOS-032): a `BGAppRefreshTask` asked for about once a day. iOS decides the exact time
/// (and may skip days when the app is rarely used), so the UI says so instead of promising a time.
///
/// The task is registered by the app scene's `.backgroundTask(.appRefresh(taskIdentifier))`, which calls
/// ``handleAppRefresh()``; the identifier is in Info.plist's `BGTaskSchedulerPermittedIdentifiers`.
struct BackgroundSync: Sendable {
    static let taskIdentifier = "org.stride.app.sync"
    /// How long after a refresh the next one may start, at the earliest.
    static let interval: TimeInterval = 24 * 60 * 60

    let syncer: GarminSyncer
    let scheduler: any BackgroundTaskSubmitting
    let clock: StrideClock

    /// The next refresh's request: about a day from now.
    func nextRequest() -> BGAppRefreshTaskRequest {
        let request = BGAppRefreshTaskRequest(identifier: Self.taskIdentifier)
        request.earliestBeginDate = clock.now.addingTimeInterval(Self.interval)
        return request
    }

    /// Asks iOS for the next refresh; false when it refused (simulator, Background App Refresh off).
    @discardableResult
    func schedule() -> Bool {
        do {
            try scheduler.submit(nextRequest())
            return true
        } catch {
            return false
        }
    }

    /// The refresh task's handler: schedules the next refresh first (so one failed run never ends the chain),
    /// then syncs. When iOS expires the task it cancels this task and the sync stops between steps.
    func handleAppRefresh() async -> SyncOutcome {
        schedule()
        return await syncer.sync()
    }
}

/// What the app's screens use for sync: launch, pull-to-refresh, "Sync now" in You, and the background refresh, all
/// through one ``GarminSyncer`` (so they never run at once), plus the status to show.
@MainActor
@Observable
final class SyncController {
    let status: SyncStatus
    private let syncer: GarminSyncer
    private let background: BackgroundSync
    private let preferences: SyncPreferences
    /// Apple Health (IOS-090), read after each Garmin sync when it is on.
    private let health: HealthSyncer?

    init(
        status: SyncStatus, syncer: GarminSyncer, background: BackgroundSync, preferences: SyncPreferences,
        health: HealthSyncer? = nil
    ) {
        self.status = status
        self.syncer = syncer
        self.background = background
        self.preferences = preferences
        self.health = health
    }

    /// What Today and You show: live progress, or the last stored failure after a relaunch.
    var progress: SyncProgress { status.progress.orLastFailure(preferences.lastFailure) }

    /// When the last sync succeeded.
    var lastSyncEpochSec: Int64? { preferences.lastSyncEpochSec }

    /// At launch: makes sure a background refresh is scheduled, then syncs.
    @discardableResult
    func syncOnLaunch() async -> SyncOutcome {
        background.schedule()
        return await syncNow()
    }

    /// Pull-to-refresh and "Sync now".
    @discardableResult
    func syncNow() async -> SyncOutcome {
        let outcome = await syncer.sync()
        await health?.sync()
        return outcome
    }

    /// The background refresh task.
    @discardableResult
    func handleAppRefresh() async -> SyncOutcome {
        let outcome = await background.handleAppRefresh()
        await health?.sync()
        return outcome
    }
}
