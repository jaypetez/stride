import Foundation
import StrideEngine

/// The HealthKit data Stride asks to read when Apple Health is turned on in You (IOS-090), and nothing else. Stride
/// never writes to Apple Health.
enum HealthReadType: String, CaseIterable, Sendable {
    /// Workouts: running ones are imported as runs.
    case workouts
    /// A workout's GPS route (`HKWorkoutRoute`).
    case workoutRoutes
    /// Heart rate during a run.
    case heartRate
    /// Resting heart rate, for readiness.
    case restingHeartRate
    /// VO2max estimates.
    case vo2Max
    /// Walking and running distance: a run's distance over time.
    case runningDistance

    /// Everything Stride reads.
    static let all = Set(allCases)
}

/// A running workout found in Apple Health, before its samples are read.
struct HealthWorkoutRef: Sendable, Equatable {
    let uuid: String
    let start: Date
}

/// One resting heart-rate sample as HealthKit returns it.
struct HealthRestingSample: Sendable, Equatable {
    let time: Date
    let bpm: Double
    let sourceId: String
}

/// HealthKit behind a small protocol (IOS-090): ``HealthKitStore`` on a device, fakes in tests. Reads only, and only
/// HealthKit's own values: every number Stride stores is worked out by the engine.
protocol HealthStoreReading: Sendable {
    /// `HKHealthStore.isHealthDataAvailable()`: false on an iPad before iPadOS 17 and on Macs.
    var isAvailable: Bool { get }

    /// Shows HealthKit's permission sheet for `types`. HealthKit never says whether reading was allowed: a refused
    /// type just reads as empty. Throws when the sheet could not be shown.
    func requestReadAccess(to types: Set<HealthReadType>) async throws

    /// Running workouts that started in `from`..<`to`, newest first.
    func runningWorkouts(from start: Date, to end: Date) async throws -> [HealthWorkoutRef]

    /// The workout with its heart rate, distance samples and route, as the engine reads it; nil when it is gone.
    func workout(uuid: String) async throws -> HealthWorkoutInput?

    /// Resting heart-rate samples that ended in `from`..<`to`.
    func restingHeartRate(from start: Date, to end: Date) async throws -> [HealthRestingSample]

    /// Calls `onChange` when workouts change in Apple Health, also in the background (about hourly at best).
    func startObserving(_ onChange: @escaping @Sendable () async -> Void)

    /// Stops ``startObserving(_:)`` and background delivery.
    func stopObserving()
}

/// Unix milliseconds of an instant: HealthKit's dates as the engine reads them.
enum HealthTime {
    static func milliseconds(_ date: Date) -> Int64 {
        milliseconds(of: date.timeIntervalSince1970)
    }

    /// A HealthKit duration (seconds) in whole milliseconds.
    static func milliseconds(of interval: TimeInterval) -> Int64 {
        Int64((interval * 1_000).rounded())
    }
}
