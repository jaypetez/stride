import Foundation
import StrideEngine
import os

/// Pulls Garmin data onto the phone and recomputes with the shared engine (IOS-032): the Swift twin of Android's
/// `GarminSyncer` (MVP-008), in the same order.
///
/// 1. **Incremental:** the last 7 days, so new runs appear first.
/// 2. **Backfill:** newest-first ≤ 28-day windows back to the sync window (28–730 days, default 180), resuming
///    from the cursor in `sync_state` after each window.
/// 3. **FIT:** laps and streams for runs that have none yet, newest first.
///
/// Metrics are recomputed after the incremental week and after each backfill window from summary-level load, so
/// Fitness fills in while the sync runs; a final recompute after the FIT downloads refines them with streams. Then
/// the saved plan's progress is re-matched (PLAN-062) and the plan adaptation loop runs (PLAN-063, ``PlanAdapting``).
/// Every write is an idempotent upsert, so a second identical sync changes nothing.
///
/// A sync in progress refuses a second one (``SyncLock``). Every run settles the status (succeeded, failed, or idle
/// when cancelled), never a stuck "running"; a failure is stored so Today and You show it after a relaunch.
actor GarminSyncer {
    static let windowDays = 28
    /// Requests one window may spend on finding deleted activities, so an odd answer cannot flood Garmin (Android
    /// `MAX_DELETION_CHECKS`).
    static let maxDeletionChecks = 20
    static let incrementalDays = 7
    static let runSports = ["RUN", "TRAIL_RUN", "TREADMILL_RUN"]

    private let client: any GarminClient
    private let holder: StoreHolder
    private let preferences: SyncPreferences
    private let demo: DemoPreferences
    private let clock: StrideClock
    private let status: SyncStatus
    /// Also held by ``BackgroundSync`` for the morning report check.
    nonisolated let lock: SyncLock
    private let adapter: any PlanAdapting
    private let engine: StrideEngine
    private let log = Logger(subsystem: "org.stride.app", category: "sync")

    init(
        client: any GarminClient, holder: StoreHolder, preferences: SyncPreferences, demo: DemoPreferences,
        clock: StrideClock, status: SyncStatus, lock: SyncLock, adapter: any PlanAdapting = NoPlanAdaptation(),
        engine: StrideEngine = .shared
    ) {
        self.client = client
        self.holder = holder
        self.preferences = preferences
        self.demo = demo
        self.clock = clock
        self.status = status
        self.lock = lock
        self.adapter = adapter
        self.engine = engine
    }

    /// Runs one sync, or returns ``SyncOutcome/alreadyRunning`` at once when another holds the lock.
    func sync() async -> SyncOutcome {
        guard lock.tryAcquire() else { return .alreadyRunning }
        defer { lock.release() }
        let store = holder.current
        do {
            return try await run(store)
        } catch is CancellationError {
            await settle()
            return .cancelled
        } catch let error as GarminError {
            // Cancelling the task fails the request in flight with URLError.cancelled, mapped to .network: that is
            // a cancel, not a failure to show on Today (#861).
            if Task.isCancelled {
                await settle()
                return .cancelled
            }
            log.warning("sync stopped: \(error.description, privacy: .public)")
            recomputeWhatWasImported(store)
            return await fail(SyncFailure(error))
        } catch {
            // Database, zip or engine failures: report them instead of spinning forever.
            log.warning("sync failed unexpectedly: \(String(describing: type(of: error)), privacy: .public)")
            recomputeWhatWasImported(store)
            return await fail(.unexpected)
        }
    }

    // MARK: - The run

    private func run(_ store: StrideStore) async throws -> SyncOutcome {
        if store.mode == .demo || demo.isOn { return .success(newActivities: 0) }
        guard let today = GarminDay(clock.today) else { throw SyncFailure.unexpected }
        let target = today.adding(days: 1 - preferences.windowDays)
        var state = try startState(store, target: target)
        try store.saveSyncState(state)
        let recomputer = MetricsRecomputer(store: store, preferences: preferences, clock: clock, engine: engine)
        var changes = ChangeTracker()
        // Runs whose streams an interrupted sync saved without recomputing them (#929): recompute them now.
        let pending = preferences.streamsPendingRecompute
        if !pending.isEmpty {
            let rows = try store.read { db in try ActivityRecord.fetchAll(db, keys: pending) }
            changes.note(dates: rows.map(\.localDate), changedIds: Set(rows.map(\.id)))
        }

        // 1. Incremental: the recent week (cheap; catches edits and late uploads), reaching back to the day before the
        // last successful sync after a longer gap, so no run between the two syncs is skipped (#869).
        await status.update(.running(.checking, done: 0, total: 1))
        let lastSuccessDay = state.lastSuccessEpochSec.flatMap {
            GarminDay(StoreDates.day(of: Date(timeIntervalSince1970: TimeInterval($0)), in: clock.zone))
        }
        let sinceLastSync = lastSuccessDay?.adding(days: -1) ?? today
        let recentStart = max(target, min(today.adding(days: 1 - Self.incrementalDays), sinceLastSync))
        for window in GarminDateWindow.split(from: recentStart, to: today, maxDays: Self.windowDays) {
            try await fetchWindow(store, from: window.start, to: window.end, changes: &changes)
        }
        // Every day up to today is fetched now (older ones are the backfill's): record it before a later step can
        // fail, so a sync that stops in the backfill or the FIT files still anchors the next one's reach-back (#930).
        state.lastSuccessEpochSec = Int64(clock.now.timeIntervalSince1970)
        try store.saveSyncState(state)
        try recomputeCheckpoint(recomputer, &changes)

        // 2. Backfill, resumable.
        if !state.backfillComplete {
            try await backfill(store, state: &state, days: (target, recentStart), recomputer, &changes)
        }

        // 3. FIT files for runs without streams (newest first).
        try await downloadFitFiles(store, changes: &changes)

        // Final pass: FIT streams refine the summary-level metrics computed above.
        await status.update(.running(.computing, done: 0, total: 1))
        let (ids, from) = changes.drain()
        // Without a checkpoint recompute, a nil date keeps the full rebuild; otherwise only what FIT changed.
        try recomputer.recompute(changed: ids, from: from ?? (changes.checkpoints > 0 ? today.description : nil))
        preferences.streamsPendingRecompute = []
        refreshPlanProgress(store)
        adaptPlan(store)

        let now = Int64(clock.now.timeIntervalSince1970)
        state.lastSuccessEpochSec = now
        try store.saveSyncState(state)
        preferences.lastSyncEpochSec = now
        preferences.garminKeyRejected = false
        preferences.lastFailure = nil
        await status.update(.succeeded(atEpochSec: now, newActivities: changes.newIds.count))
        return .success(newActivities: changes.newIds.count)
    }

    /// Newest-first windows back to `days.target`, saving the cursor after each one.
    private func backfill(
        _ store: StrideStore, state: inout SyncStateRecord, days: (target: GarminDay, recentStart: GarminDay),
        _ recomputer: MetricsRecomputer, _ changes: inout ChangeTracker
    ) async throws {
        let (target, recentStart) = days
        let cursor = state.backfillCursorDate.flatMap(GarminDay.init) ?? recentStart
        let windows = GarminDateWindow.split(from: target, to: cursor.adding(days: -1), maxDays: Self.windowDays)
        for (index, window) in windows.enumerated() {
            try Task.checkCancellation()
            await status.update(.running(.importing, done: index, total: windows.count))
            try await fetchWindow(store, from: window.start, to: window.end, changes: &changes)
            state.backfillCursorDate = window.start.description
            state.backfillComplete = window.start <= target
            try store.saveSyncState(state)
            // At most one recompute per window, so the charts fill in as older runs arrive.
            try recomputeCheckpoint(recomputer, &changes)
        }
        state.backfillCursorDate = target.description
        state.backfillComplete = true
        try store.saveSyncState(state)
    }

    /// The stored backfill state, or a fresh one; a widened window resumes the backfill further back.
    private func startState(_ store: StrideStore, target: GarminDay) throws -> SyncStateRecord {
        guard var state = try store.syncState() else {
            return SyncStateRecord(
                id: StrideStore.syncStateId, backfillTargetDate: target.description, backfillCursorDate: nil,
                backfillComplete: false, lastSuccessEpochSec: nil)
        }
        if let stored = state.backfillTargetDate.flatMap(GarminDay.init), stored > target {
            state.backfillTargetDate = target.description
            state.backfillComplete = false
        } else if !state.backfillComplete {
            // Still importing: aim for today's window. After a shorter one was chosen, the older target would read as
            // reached once the backfill completes, and widening the window again would fetch nothing (#1161).
            state.backfillTargetDate = target.description
        }
        return state
    }

    private func fetchWindow(
        _ store: StrideStore, from start: GarminDay, to end: GarminDay, changes: inout ChangeTracker
    ) async throws {
        let activities = try await client.activities(from: start, to: end)
        let wellness = try await client.wellness(from: start, to: end)
        let deleted = try await deletedOnGarmin(
            store, from: start, to: end, listed: Set(activities.map(\.id)))
        try store.deleteActivities(ids: deleted.map(\.id))
        // A run imported from a FIT file (IOS-034) or read from Apple Health (IOS-090) gives way to its Garmin copy,
        // so it is never stored twice.
        let imports = try store.importedActivities().map(RecordedActivity.init)
        let importIds = try imports.isEmpty ? [] : engine.fitImportsReplaced(by: activities, stored: imports)
        let health = try store.healthActivities().map(RecordedActivity.init)
        let healthIds = try health.isEmpty ? [] : engine.healthRunsReplaced(by: activities, stored: health)
        let replaced = try garminCopies(
            of: imports.filter { importIds.contains($0.id) }, health: health.filter { healthIds.contains($0.id) },
            among: activities)
        let upsert = try store.upsertWindow(
            activities, wellness: wellness, fallbackZone: clock.zone, replacing: replaced)
        // An edited activity is computed again too, and its daily load rebuilt from the earlier of its days (#934).
        changes.note(
            dates: activities.map {
                StoreDates.localDate(startEpochSec: $0.startEpochSec, timeZone: $0.timeZone, fallback: clock.zone)
            } + Array(upsert.edited.values) + deleted.map(\.localDate), newIds: upsert.added,
            changedIds: Set(upsert.edited.keys))
    }

    /// Which of the window's `activities` replaces each imported or Apple Health run (their ids, old to new).
    private func garminCopies(
        of imports: [RecordedActivity], health: [RecordedActivity], among activities: [RecordedActivity]
    ) throws -> [Int64: Int64] {
        guard !imports.isEmpty || !health.isEmpty else { return [:] }
        var copies: [Int64: Int64] = [:]
        for activity in activities {
            let importIds = try imports.isEmpty ? [] : engine.fitImportsReplaced(by: [activity], stored: imports)
            let healthIds = try health.isEmpty ? [] : engine.healthRunsReplaced(by: [activity], stored: health)
            for id in importIds + healthIds where copies[id] == nil { copies[id] = activity.id }
        }
        return copies
    }

    /// The stored Garmin activities in the window that the athlete deleted on Garmin (#1141). Missing from the list is
    /// not enough: a malformed entry is skipped and an activity can sit on a neighbouring day. Only a 404 for the
    /// activity itself counts.
    private func deletedOnGarmin(
        _ store: StrideStore, from start: GarminDay, to end: GarminDay, listed: Set<Int64>
    ) async throws -> [ActivityRecord] {
        let missing = try store.garminActivities(from: start.description, to: end.description)
            .filter { !listed.contains($0.id) }
        var deleted: [ActivityRecord] = []
        for activity in missing.prefix(Self.maxDeletionChecks) {
            try Task.checkCancellation()
            do throws(GarminError) {
                _ = try await client.activityDetail(id: activity.id)
            } catch {
                if error == .http(code: 404) { deleted.append(activity) }
                // Throttled or a rejected key: the rest is checked by a later sync.
                if error.stopsFitDownloads { break }
            }
        }
        return deleted
    }

    private func downloadFitFiles(_ store: StrideStore, changes: inout ChangeTracker) async throws {
        let missing = try store.idsMissingStreams(sports: Self.runSports)
        for (index, id) in missing.enumerated() {
            try Task.checkCancellation()
            await status.update(.running(.details, done: index, total: missing.count))
            let data: Data
            do throws(GarminError) {
                data = try await client.fitFile(activityID: id)
            } catch {
                // The key, throttling or a missing key stop the sync; anything else skips this run's details.
                if error.stopsFitDownloads { throw error }
                continue
            }
            // Only runs are fetched, so a FIT file without a session message still gets run cadence.
            switch FitParser.parse(data, activityId: id, fallbackIsRun: true, engine: engine) {
            case .success(let fit):
                // Noted before the save, so a sync killed right after it still recomputes this run next time.
                preferences.streamsPendingRecompute.insert(id)
                try store.saveFit(fit, activityId: id)
                let row = try store.read { db in try ActivityRecord.fetchOne(db, key: id) }
                changes.note(dates: row.map { [$0.localDate] } ?? [], newIds: [id])
            case .failure:
                // An unreadable FIT is skipped: summary-level metrics still work.
                log.warning("skipped an unreadable FIT file")
            }
        }
    }

    /// Mid-sync recompute of what changed since the last checkpoint; skipped when nothing did.
    private func recomputeCheckpoint(_ recomputer: MetricsRecomputer, _ changes: inout ChangeTracker) throws {
        guard changes.dirty else { return }
        let (ids, from) = changes.drain()
        try recomputer.recompute(changed: ids, from: from)
        changes.checkpoints += 1
    }

    // MARK: - Best effort steps and failures

    /// A sync that stops partway has already saved some runs: compute their metrics anyway.
    private func recomputeWhatWasImported(_ store: StrideStore) {
        guard store.mode == .real else { return }
        do {
            try MetricsRecomputer(store: store, preferences: preferences, clock: clock, engine: engine)
                .recompute(changed: nil, from: nil)
            preferences.streamsPendingRecompute = []
        } catch {
            log.warning("recompute after a failed sync also failed")
        }
    }

    /// Plan progress is best effort: a matcher failure never fails a sync that imported data.
    private func refreshPlanProgress(_ store: StrideStore) {
        do {
            try PlanProgressRefresher(store: store, preferences: preferences, clock: clock, engine: engine).refresh()
        } catch {
            log.warning("plan progress refresh failed")
        }
    }

    /// The adaptation loop is best effort too: on failure the plan stays as it was.
    private func adaptPlan(_ store: StrideStore) {
        do {
            try adapter.afterSync(store: store)
        } catch {
            log.warning("plan adaptation failed; the plan is unchanged")
        }
    }

    private func fail(_ reason: SyncFailure) async -> SyncOutcome {
        if reason == .keyInvalid {
            preferences.garminKeyRejected = true
        }
        preferences.lastFailure = reason
        await status.update(.failed(reason))
        return reason.needsUser ? .stop(reason) : .retry(reason)
    }

    /// Cancelled (the background task expired): never leave the spinner on.
    private func settle() async {
        if await status.progress.isRunning {
            await status.update(.idle)
        }
    }
}

/// What changed since the last recompute, plus the new ids of the whole run.
struct ChangeTracker {
    private(set) var newIds = Set<Int64>()
    private var pendingIds = Set<Int64>()
    private var pendingFrom: String?
    var checkpoints = 0

    var dirty: Bool { pendingFrom != nil }

    /// Notes activities on `dates` (YYYY-MM-DD), which of them were new, and which were stored but changed (computed
    /// again without counting as new).
    mutating func note(dates: [String], newIds added: Set<Int64>, changedIds changed: Set<Int64> = []) {
        newIds.formUnion(added)
        note(dates: dates, changedIds: added.union(changed))
    }

    /// Notes activities on `dates` (YYYY-MM-DD) to recompute that are not new.
    mutating func note(dates: [String], changedIds changed: Set<Int64>) {
        pendingIds.formUnion(changed)
        for date in dates where pendingFrom.map({ date < $0 }) ?? true {
            pendingFrom = date
        }
    }

    /// Returns and clears the pending ids and the earliest changed date.
    mutating func drain() -> (Set<Int64>, String?) {
        defer {
            pendingIds.removeAll()
            pendingFrom = nil
        }
        return (pendingIds, pendingFrom)
    }
}

extension GarminError {
    /// Errors that stop the FIT downloads (Android `isFatal`): the key or throttling. Others skip one file.
    var stopsFitDownloads: Bool {
        switch self {
        case .keyMissing, .keyInvalid, .rateLimited:
            true
        case .network, .server, .http, .parse:
            false
        }
    }
}
