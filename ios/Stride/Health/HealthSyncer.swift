import Foundation
import StrideEngine
import os

/// What one Apple Health read did.
enum HealthSyncOutcome: Equatable, Sendable {
    /// Read; `newRuns` runs were added.
    case success(newRuns: Int)
    /// Apple Health is off, or demo mode is on: nothing was read.
    case off
    /// HealthKit is not available on this device (an iPad before iPadOS 17).
    case unavailable
    /// A Garmin sync, an import or "Delete all data" holds the lock: the next sync reads.
    case busy
    /// HealthKit or the database failed; what was stored before the failure stays.
    case failed
}

/// Reads running workouts and resting heart rate from Apple Health into the rows Garmin sync writes (IOS-090), then
/// runs the same recompute and plan matching. Nothing is written to Apple Health and nothing leaves the device.
///
/// - **First read** (or after Apple Health was turned off and on): the whole sync window.
/// - **After that:** from two days before the last read, so a workout saved late is still found.
///
/// A workout is stored under an id from its HealthKit UUID, so reading it again updates its row; one already stored
/// is only read again when it is from the last day. The engine decides when two records are one run: Garmin's and an
/// imported FIT file's copy win (they have the device's own file), and of two health copies the richer one
/// (`AppleHealthImport.decide`). Resting heart rate fills the days Garmin has none (``StrideStore/saveHealthRestingHr``).
struct HealthSyncer: Sendable {
    /// How far before the last read a later read starts again.
    static let overlap: TimeInterval = 2 * 24 * 60 * 60
    /// Workouts this recent are read again even when stored: apps may add heart rate after the workout.
    static let recent: TimeInterval = 24 * 60 * 60

    let source: any HealthStoreReading
    let holder: StoreHolder
    let preferences: SyncPreferences
    let setting: HealthSetting
    let clock: StrideClock
    /// The app's one lock for writes to synced data (``AppServices/syncLock``).
    let lock: SyncLock
    var engine: StrideEngine = .shared

    private static var log: Logger { Logger(subsystem: "org.stride.app", category: "health") }

    @discardableResult
    func sync() async -> HealthSyncOutcome {
        let store = holder.current
        guard setting.isOn, store.mode == .real else { return .off }
        guard source.isAvailable else { return .unavailable }
        guard lock.tryAcquire() else { return .busy }
        defer { lock.release() }
        do {
            return .success(newRuns: try await read(into: store))
        } catch {
            // Only the type: a message could name what was being read.
            Self.log.warning("apple health read failed: \(String(describing: type(of: error)), privacy: .public)")
            return .failed
        }
    }

    /// The first instant read: the sync window's first day, or shortly before the last read.
    func readFrom() -> Date {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = clock.zone
        let today = calendar.startOfDay(for: clock.now)
        let window = calendar.date(byAdding: .day, value: 1 - preferences.windowDays, to: today) ?? today
        guard let last = setting.lastReadEpochSec else { return window }
        return max(window, Date(timeIntervalSince1970: TimeInterval(last)).addingTimeInterval(-Self.overlap))
    }

    private func read(into store: StrideStore) async throws -> Int {
        let now = clock.now
        let from = readFrom()
        var stored = try store.activitiesChronological().map(RecordedActivity.init)
        var added = Set<Int64>()
        var changed = Set<Int64>()
        var earliest: String?
        for ref in try await source.runningWorkouts(from: from, to: now) {
            try Task.checkCancellation()
            let id = try engine.healthActivityId(uuid: ref.uuid)
            let isStored = stored.contains { $0.id == id }
            if isStored && ref.start < now.addingTimeInterval(-Self.recent) { continue }
            guard let workout = try await source.workout(uuid: ref.uuid) else { continue }
            let run = try engine.healthRun(workout)
            let decision = try engine.healthDecision(for: run.activity, among: stored)
            if decision.keptId != nil { continue }
            try store.saveHealthRun(run, replacing: decision.replacedIds, fallbackZone: clock.zone)
            stored.removeAll { $0.id == id || decision.replacedIds.contains($0.id) }
            stored.append(run.activity)
            if !isStored { added.insert(id) }
            changed.insert(id)
            let day = StoreDates.localDate(
                startEpochSec: run.activity.startEpochSec, timeZone: run.activity.timeZone, fallback: clock.zone)
            earliest = min(earliest ?? day, day)
        }
        let readings = try await source.restingHeartRate(from: from, to: now).map {
            HealthReadingInput(
                date: StoreDates.day(of: $0.time, in: clock.zone), timeMs: HealthTime.milliseconds($0.time),
                value: $0.bpm, sourceId: $0.sourceId)
        }
        try store.saveHealthRestingHr(try engine.healthRestingHr(readings))
        if let earliest {
            recompute(store, changed: changed, from: earliest)
        }
        setting.lastReadEpochSec = Int64(now.timeIntervalSince1970)
        return added.count
    }

    /// The sync's recompute and plan matching. Best effort, as after a sync: the runs are stored either way, and the
    /// next sync computes what failed here.
    private func recompute(_ store: StrideStore, changed: Set<Int64>, from: String) {
        do {
            try MetricsRecomputer(store: store, preferences: preferences, clock: clock, engine: engine)
                .recompute(changed: changed, from: from)
            try PlanProgressRefresher(store: store, preferences: preferences, clock: clock, engine: engine).refresh()
        } catch {
            Self.log.warning("recompute after an apple health read failed")
        }
    }
}
