import Foundation
internal import StrideEngineKt

// Apple Watch workouts (IOS-091): core:shared's `WatchWorkouts` maps a plan session's structured steps onto
// WorkoutKit's `CustomWorkout` shape (warm-up, blocks, cool-down), with every goal in metres or seconds and every pace
// band as a speed range in m/s, so the app only wraps these numbers in WorkoutKit values.
// `contracts/science-golden/watch-workouts.json` pins the mapping. The values cross as JSON in that file's shape.

/// When a watch step ends.
public enum WatchGoal: String, Codable, Sendable {
    case open, distance, time
}

/// A step inside a block: work or recovery.
public enum WatchPurpose: String, Codable, Sendable {
    case work, recovery
}

/// Why a session or a step is not sent exactly as planned.
public enum WatchFallbackReason: String, Codable, Sendable {
    /// A step with neither a distance nor a time runs as an open step.
    case openGoal
    /// A warm-up after the first step runs as a work step (WorkoutKit has one warm-up).
    case warmupAsWork
    /// A cool-down before the last step runs as a work step (WorkoutKit has one cool-down).
    case cooldownAsWork
    /// A run without structured steps is one step with the session's time or distance, without a pace alert.
    case noSteps
}

/// One step: its goal (metres for a distance, seconds for a time) and its pace alert in m/s: a pace band as a speed
/// range (the slow pace is the low speed), a single pace as a target speed, or no alert without a band.
public struct WatchStep: Codable, Sendable, Equatable {
    public let goal: WatchGoal
    public let distanceM: Double?
    public let durationSec: Double?
    public let speedLowMps: Double?
    public let speedHighMps: Double?
    public let speedTargetMps: Double?
}

/// A work or recovery step of a block.
public struct WatchIntervalStep: Codable, Sendable, Equatable {
    public let purpose: WatchPurpose
    public let step: WatchStep
}

/// Steps run `iterations` times.
public struct WatchBlock: Codable, Sendable, Equatable {
    public let iterations: Int
    public let steps: [WatchIntervalStep]
}

/// A fallback; `step` is the 1-based position of the session's top-level step, nil for the whole session.
public struct WatchFallback: Codable, Sendable, Equatable {
    public let reason: WatchFallbackReason
    public let step: Int?
}

/// A session as a watch workout: named after the session, a warm-up, blocks and a cool-down.
public struct WatchWorkoutPlan: Codable, Sendable, Equatable {
    public let displayName: String
    public let warmup: WatchStep?
    public let blocks: [WatchBlock]
    public let cooldown: WatchStep?
    public let fallbacks: [WatchFallback]
}

/// A session of the coming week, on its day (also as numbers, for `DateComponents`).
public struct WatchSession: Codable, Sendable, Equatable, Identifiable {
    /// `<date>.<index>`, the session's plan-progress key.
    public let key: String
    /// YYYY-MM-DD.
    public let date: String
    public let year: Int
    public let month: Int
    public let day: Int
    public let workout: WatchWorkoutPlan

    public var id: String { key }
}

extension StrideEngine {
    static var watch: WatchWorkoutBridge { WatchWorkoutBridge.shared }

    /// `sessionJson` (a plan session in the engine's wire format) as a watch workout; nil for a rest or
    /// cross-training day.
    public func watchWorkout(sessionJson: String) throws -> WatchWorkoutPlan? {
        let json = try Bridge.call { try Self.watch.workoutJson(sessionJson: sessionJson) }
        return try Self.decodeWatch(WatchWorkoutPlan?.self, json)
    }

    /// The plan's sessions with a watch workout over the seven days from `today` (YYYY-MM-DD), in plan order.
    public func watchWeek(_ plan: TrainingPlan, today: String) throws -> [WatchSession] {
        let json = try Bridge.call { try Self.watch.weekJson(plan: plan.ref.value, today: today) }
        return try Self.decodeWatch([WatchSession].self, json)
    }

    private static func decodeWatch<T: Decodable>(_ type: T.Type, _ json: String) throws -> T {
        do {
            return try JSONDecoder().decode(T.self, from: Data(json.utf8))
        } catch {
            throw EngineError(message: "could not read the engine's watch workouts: \(error)")
        }
    }
}
