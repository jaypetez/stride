import CoreLocation
import Foundation
import HealthKit
import StrideEngine
import os

/// ``HealthStoreReading`` on HealthKit (IOS-090). Platform I/O only: it copies each sample's date, value and source
/// into the engine's inputs, and the engine decides what is stored.
final class HealthKitStore: HealthStoreReading, @unchecked Sendable {
    // HKHealthStore is thread-safe; the observer query is guarded by `lock`.
    static let shared = HealthKitStore()

    private let store = HKHealthStore()
    private let lock = NSLock()
    private var observer: HKObserverQuery?
    private static let log = Logger(subsystem: "org.stride.app", category: "health")

    var isAvailable: Bool { HKHealthStore.isHealthDataAvailable() }

    static func objectType(_ type: HealthReadType) -> HKObjectType {
        switch type {
        case .workouts: HKObjectType.workoutType()
        case .workoutRoutes: HKSeriesType.workoutRoute()
        case .heartRate: HKQuantityType(.heartRate)
        case .restingHeartRate: HKQuantityType(.restingHeartRate)
        case .vo2Max: HKQuantityType(.vo2Max)
        case .runningDistance: HKQuantityType(.distanceWalkingRunning)
        }
    }

    func requestReadAccess(to types: Set<HealthReadType>) async throws {
        try await store.requestAuthorization(toShare: [], read: Set(types.map(Self.objectType)))
    }

    func runningWorkouts(from start: Date, to end: Date) async throws -> [HealthWorkoutRef] {
        let window = HKQuery.predicateForSamples(withStart: start, end: end, options: .strictStartDate)
        let query = HKSampleQueryDescriptor(
            predicates: [.workout(window)], sortDescriptors: [SortDescriptor(\.startDate, order: .reverse)])
        return try await query.result(for: store)
            .filter { $0.workoutActivityType == .running }
            .map { HealthWorkoutRef(uuid: $0.uuid.uuidString, start: $0.startDate) }
    }

    func workout(uuid: String) async throws -> HealthWorkoutInput? {
        guard let id = UUID(uuidString: uuid) else { return nil }
        let query = HKSampleQueryDescriptor(
            predicates: [.workout(HKQuery.predicateForObject(with: id))], sortDescriptors: [], limit: 1)
        guard let workout = try await query.result(for: store).first else { return nil }
        let distance = HKQuantityType(.distanceWalkingRunning)
        let covered = try await distances(of: workout, type: distance)
        let beats = try await heartRate(during: workout)
        let fixes = try await route(of: workout)
        return HealthWorkoutInput(
            uuid: uuid, sourceId: workout.sourceRevision.source.bundleIdentifier,
            startMs: HealthTime.milliseconds(workout.startDate), endMs: HealthTime.milliseconds(workout.endDate),
            timeZone: workout.metadata?[HKMetadataKeyTimeZone] as? String,
            indoor: workout.metadata?[HKMetadataKeyIndoorWorkout] as? Bool ?? false,
            durationMs: HealthTime.milliseconds(of: workout.duration),
            totalDistanceM: workout.statistics(for: distance)?.sumQuantity()?.doubleValue(for: .meter()),
            distances: covered, heartRate: beats, route: fixes)
    }

    /// The workout's own distance samples.
    private func distances(of workout: HKWorkout, type: HKQuantityType) async throws -> [HealthIntervalInput] {
        let query = HKSampleQueryDescriptor(
            predicates: [.quantitySample(type: type, predicate: HKQuery.predicateForObjects(from: workout))],
            sortDescriptors: [SortDescriptor(\.startDate)])
        return try await query.result(for: store).map {
            HealthIntervalInput(
                startMs: HealthTime.milliseconds($0.startDate), endMs: HealthTime.milliseconds($0.endDate),
                metres: $0.quantity.doubleValue(for: .meter()))
        }
    }

    /// Every heart-rate sample during the workout, from any app: the engine prefers the workout's own.
    private func heartRate(during workout: HKWorkout) async throws -> [HealthSampleInput] {
        let during = HKQuery.predicateForSamples(withStart: workout.startDate, end: workout.endDate, options: [])
        let query = HKSampleQueryDescriptor(
            predicates: [.quantitySample(type: HKQuantityType(.heartRate), predicate: during)],
            sortDescriptors: [SortDescriptor(\.startDate)])
        let bpm = HKUnit.count().unitDivided(by: .minute())
        return try await query.result(for: store).map {
            HealthSampleInput(
                timeMs: HealthTime.milliseconds($0.startDate), value: $0.quantity.doubleValue(for: bpm),
                sourceId: $0.sourceRevision.source.bundleIdentifier)
        }
    }

    /// The fixes of the workout's routes, oldest first.
    private func route(of workout: HKWorkout) async throws -> [HealthLocationInput] {
        let query = HKSampleQueryDescriptor(
            predicates: [.workoutRoute(HKQuery.predicateForObjects(from: workout))],
            sortDescriptors: [SortDescriptor(\.startDate)])
        var fixes: [HealthLocationInput] = []
        for series in try await query.result(for: store) {
            for try await location in HKWorkoutRouteQueryDescriptor(series).results(for: store) {
                fixes.append(
                    HealthLocationInput(
                        timeMs: HealthTime.milliseconds(location.timestamp), latDeg: location.coordinate.latitude,
                        lngDeg: location.coordinate.longitude, speedMps: location.speed))
            }
        }
        return fixes
    }

    func restingHeartRate(from start: Date, to end: Date) async throws -> [HealthRestingSample] {
        let window = HKQuery.predicateForSamples(withStart: start, end: end, options: .strictEndDate)
        let query = HKSampleQueryDescriptor(
            predicates: [.quantitySample(type: HKQuantityType(.restingHeartRate), predicate: window)],
            sortDescriptors: [SortDescriptor(\.endDate)])
        let bpm = HKUnit.count().unitDivided(by: .minute())
        return try await query.result(for: store).map {
            HealthRestingSample(
                time: $0.endDate, bpm: $0.quantity.doubleValue(for: bpm),
                sourceId: $0.sourceRevision.source.bundleIdentifier)
        }
    }

    func startObserving(_ onChange: @escaping @Sendable () async -> Void) {
        stopQuery()
        let query = HKObserverQuery(sampleType: HKObjectType.workoutType(), predicate: nil) { _, completion, error in
            let done = ObserverCompletion(call: completion)
            guard error == nil else {
                done.call()
                return
            }
            // HealthKit waits for the completion before it delivers more, and keeps the app awake until then.
            Task {
                await onChange()
                done.call()
            }
        }
        lock.withLock { observer = query }
        store.execute(query)
        store.enableBackgroundDelivery(for: HKObjectType.workoutType(), frequency: .hourly) { _, error in
            if error != nil { Self.log.warning("background delivery was not enabled") }
        }
    }

    func stopObserving() {
        stopQuery()
        store.disableAllBackgroundDelivery { _, _ in }
    }

    private func stopQuery() {
        let query = lock.withLock { () -> HKObserverQuery? in
            defer { observer = nil }
            return observer
        }
        if let query { store.stop(query) }
    }
}

/// The observer query's completion handler, called once the sync it started is done.
private struct ObserverCompletion: @unchecked Sendable {
    let call: () -> Void
}
