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

/// What Stride may do on its own before the first start is finished (IOS-135). A Garmin key can outlive the app in the
/// Keychain, so a key alone is not the runner's yes. Everything is allowed without a gate (tests).
struct SyncGate: Sendable {
    /// Sync at launch, back in front, in the background and with ⌘R.
    var maySync: @Sendable () -> Bool = { true }
    /// Name today's run in a notification.
    var maySuggest: @Sendable () -> Bool = { true }

    static let app = SyncGate(
        maySync: { OnboardingStore().maySync(drafts: .app) }, maySuggest: { OnboardingStore().onboardingComplete })
}

/// The daily background sync (IOS-032): a `BGAppRefreshTask` asked for about once a day. iOS decides the exact time
/// (and may skip days when the app is rarely used), so the UI says so instead of promising a time.
///
/// With the Morning report on (IOS-105) the same task is asked for no earlier than the chosen time instead, and each
/// refresh then checks the report (``MorningReporter``): until last night's sleep is in it asks again 30 minutes later,
/// for up to 3 hours; once it has posted, or the window is over, it asks for the next morning. A refresh iOS runs
/// after the window still posts that day's report.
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
    /// The morning report check; nil where there is none (tests of the daily sync alone).
    var morning: MorningReporter?
    /// Writes the Today widget's snapshot after a sync (IOS-092); nil where there is none (tests).
    var widget: (@Sendable () async -> Void)?
    var gate = SyncGate()

    /// A refresh request no earlier than `date`.
    static func request(earliest date: Date) -> BGAppRefreshTaskRequest {
        let request = BGAppRefreshTaskRequest(identifier: taskIdentifier)
        request.earliestBeginDate = date
        return request
    }

    /// The next refresh's request: about a day from now, or the morning report's next time while it is on. A new
    /// request with the same identifier replaces the one iOS holds.
    func nextRequest(after check: MorningReportCheck? = nil) -> BGAppRefreshTaskRequest {
        guard let morning else { return Self.request(earliest: clock.now.addingTimeInterval(Self.interval)) }
        return Self.request(earliest: check.map(morning.earliestBegin(after:)) ?? morning.earliestBegin())
    }

    /// Asks iOS for the next refresh; false when it refused (simulator, Background App Refresh off).
    @discardableResult
    func schedule(after check: MorningReportCheck? = nil) -> Bool {
        do {
            try scheduler.submit(nextRequest(after: check))
            return true
        } catch {
            return false
        }
    }

    /// Syncs, then checks the morning report and asks for the next refresh from what it found. A sync refused because
    /// another is running does neither.
    func syncAndCheck() async -> SyncOutcome {
        let outcome = await syncer.sync()
        if outcome != .alreadyRunning {
            // The Today widget shows what this sync stored, also when the app is not on screen (IOS-092).
            await widget?()
        }
        if let morning, outcome != .alreadyRunning, gate.maySuggest() {
            await check(morning)
        }
        return outcome
    }

    /// The morning report check, holding the sync lock so "Delete all data" cannot run in the middle of it and find
    /// the day, the notification or the refresh written back afterwards. When the lock is taken, the refresh already
    /// asked for checks again.
    private func check(_ morning: MorningReporter) async {
        guard syncer.lock.tryAcquire() else { return }
        defer { syncer.lock.release() }
        let result = await morning.check()
        // Off: the daily refresh is already asked for, or everything was just deleted and nothing should be.
        if result != .off {
            schedule(after: result)
        }
    }

    /// The refresh task's handler: schedules the next refresh first (so one failed run never ends the chain),
    /// then syncs and checks the morning report. When iOS expires the task it cancels this task and the sync stops
    /// between steps.
    func handleAppRefresh() async -> SyncOutcome {
        schedule()
        return await syncAndCheck()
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

    /// Runs `garmin`, then reads Apple Health. HealthKit reports changes at launch too, and that read holds the lock:
    /// a sync it refused runs once the read is done, and an Apple Health read a sync refused is made up for by the one
    /// after that sync (#1158).
    private func sync(_ garmin: () async -> SyncOutcome) async -> SyncOutcome {
        await waitForAppleHealth()
        var outcome = await garmin()
        if outcome == .alreadyRunning, syncer.lock.holder != .other {
            await waitForAppleHealth()
            outcome = await garmin()
        }
        await health?.sync()
        return outcome
    }

    /// Returns once no Apple Health read holds the lock, or when cancelled.
    private func waitForAppleHealth() async {
        while syncer.lock.holder == .appleHealth {
            do {
                try await Task.sleep(for: .milliseconds(200))
            } catch {
                return
            }
        }
    }

    /// Whether Stride may sync without being asked to on the Connect page: not before the first start is finished,
    /// unless its Connect button was tapped for Garmin.
    var maySync: Bool { background.gate.maySync() }

    /// The app has launched: syncs, when it may.
    func appLaunched() async {
        guard maySync else { return }
        await syncOnLaunch()
    }

    /// The first start is finished: asks for the daily refresh, which a launch before that did not.
    func scheduleDaily() {
        background.schedule()
    }

    /// At launch, and once a key is connected: makes sure a background refresh is scheduled, then syncs and
    /// checks the morning report, so opening Stride in the morning notifies once if that day had none (IOS-105).
    @discardableResult
    func syncOnLaunch() async -> SyncOutcome {
        background.schedule()
        return await sync { await background.syncAndCheck() }
    }

    /// Back in the foreground: while the morning report is due, sync and check it as at launch.
    func checkMorningReportOnResume() async {
        guard maySync, background.morning?.isDue == true else { return }
        _ = await sync { await background.syncAndCheck() }
    }

    /// Pull-to-refresh and "Sync now".
    @discardableResult
    func syncNow() async -> SyncOutcome {
        await sync { await syncer.sync() }
    }

    /// The background refresh task; nil when it may not sync.
    @discardableResult
    func handleAppRefresh() async -> SyncOutcome? {
        guard maySync else { return nil }
        return await sync { await background.handleAppRefresh() }
    }
}
