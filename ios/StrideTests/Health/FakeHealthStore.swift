import Foundation
import StrideEngine

@testable import Stride

/// HealthKit for the tests (IOS-090): serves workouts and resting heart rate from memory and records what was asked.
/// A refused read type reads as empty, as on a device; `refuse` makes the permission sheet itself fail.
final class FakeHealthStore: HealthStoreReading, @unchecked Sendable {
    private struct State {
        var available = true
        var refuse = false
        var workouts: [HealthWorkoutInput] = []
        var resting: [HealthRestingSample] = []
        var requested: [Set<HealthReadType>] = []
        var detailReads: [String] = []
        var observing = false
    }

    private let lock = NSLock()
    private var state = State()

    init(workouts: [HealthWorkoutInput] = [], resting: [HealthRestingSample] = [], available: Bool = true) {
        state.workouts = workouts
        state.resting = resting
        state.available = available
    }

    var isAvailable: Bool { lock.withLock { state.available } }
    var requested: [Set<HealthReadType>] { lock.withLock { state.requested } }
    var detailReads: [String] { lock.withLock { state.detailReads } }
    var observing: Bool { lock.withLock { state.observing } }

    func set(refuse: Bool) { lock.withLock { state.refuse = refuse } }
    func set(workouts: [HealthWorkoutInput]) { lock.withLock { state.workouts = workouts } }

    func requestReadAccess(to types: Set<HealthReadType>) async throws {
        try lock.withLock {
            state.requested.append(types)
            if state.refuse { throw FakeHealthError.sheetFailed }
        }
    }

    func runningWorkouts(from start: Date, to end: Date) async throws -> [HealthWorkoutRef] {
        let fromMs = HealthTime.milliseconds(start)
        let toMs = HealthTime.milliseconds(end)
        return lock.withLock { state.workouts }
            .filter { $0.startMs >= fromMs && $0.startMs < toMs }
            .sorted { $0.startMs > $1.startMs }
            .map { workout in
                HealthWorkoutRef(
                    uuid: workout.uuid, start: Date(timeIntervalSince1970: TimeInterval(workout.startMs) / 1_000))
            }
    }

    func workout(uuid: String) async throws -> HealthWorkoutInput? {
        lock.withLock {
            state.detailReads.append(uuid)
            return state.workouts.first { $0.uuid == uuid }
        }
    }

    func restingHeartRate(from start: Date, to end: Date) async throws -> [HealthRestingSample] {
        lock.withLock { state.resting }.filter { $0.time >= start && $0.time < end }
    }

    func startObserving(_ onChange: @escaping @Sendable () async -> Void) {
        lock.withLock { state.observing = true }
    }

    func stopObserving() {
        lock.withLock { state.observing = false }
    }
}

enum FakeHealthError: Error {
    case sheetFailed
}

/// Apple Watch runs as HealthKit would return them.
enum HealthFixtures {
    /// 2026-12-09T07:00:00Z, the day before ``SyncHarness/now``.
    static let start: Int64 = 1_796_799_600_000
    static let watch = "com.apple.health.8C1F2A4B"

    /// A 30-minute run at 3 m/s with a GPS route (one fix every 10 s), heart rate and distance samples.
    static func run(uuid: String = "8C1F2A4B-0000-4000-8000-000000000001", start: Int64 = start) -> HealthWorkoutInput {
        let fixes = (0...180).map { index in
            HealthLocationInput(
                timeMs: start + Int64(index) * 10_000, latDeg: 52.5 + Double(index) * 0.000_27, lngDeg: 13.4,
                speedMps: 3)
        }
        let heartRate = (0...30).map { minute in
            HealthSampleInput(timeMs: start + Int64(minute) * 60_000, value: 140 + Double(minute % 5), sourceId: watch)
        }
        return HealthWorkoutInput(
            uuid: uuid, sourceId: watch, startMs: start, endMs: start + 1_800_000, timeZone: "Europe/Berlin",
            durationMs: 1_800_000,
            distances: [
                HealthIntervalInput(startMs: start, endMs: start + 900_000, metres: 2_700),
                HealthIntervalInput(startMs: start + 900_000, endMs: start + 1_800_000, metres: 2_700),
            ],
            heartRate: heartRate, route: fixes)
    }
}
