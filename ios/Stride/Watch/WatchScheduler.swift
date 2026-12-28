import Foundation
import WorkoutKit

/// Whether the app may schedule workouts on the user's Apple Watch.
enum WatchAuthorization: Equatable, Sendable {
    case authorized
    /// Never asked: asking shows the system prompt.
    case notDetermined
    /// Turned off or restricted: only Settings can change it.
    case denied
}

/// The Watch workout scheduler (WorkoutKit in the app, a fake in tests). Nothing here asks for permission until
/// ``requestAuthorization()`` is called, and the app only calls it when the user taps "Send to Apple Watch".
protocol WatchWorkoutScheduling: Sendable {
    /// Whether this device can schedule workouts at all.
    var isSupported: Bool { get }
    func authorization() async -> WatchAuthorization
    /// Shows the system prompt.
    func requestAuthorization() async -> WatchAuthorization
    /// The workouts this app has scheduled.
    func scheduledWorkouts() async -> [ScheduledWorkoutPlan]
    func schedule(_ plan: WorkoutPlan, at date: DateComponents) async
    func remove(_ plan: WorkoutPlan, at date: DateComponents) async
}

extension WatchWorkoutScheduling {
    /// Removes the workouts Stride scheduled; those done already only when `includingDone`.
    func removeScheduled(includingDone: Bool = false) async {
        for old in await scheduledWorkouts() where includingDone || !old.complete {
            await remove(old.plan, at: old.date)
        }
    }
}

/// ``WatchWorkoutScheduling`` over `WorkoutScheduler.shared`.
struct SystemWatchScheduler: WatchWorkoutScheduling {
    var isSupported: Bool { WorkoutScheduler.isSupported }

    func authorization() async -> WatchAuthorization {
        Self.authorization(await WorkoutScheduler.shared.authorizationState)
    }

    func requestAuthorization() async -> WatchAuthorization {
        Self.authorization(await WorkoutScheduler.shared.requestAuthorization())
    }

    func scheduledWorkouts() async -> [ScheduledWorkoutPlan] {
        await WorkoutScheduler.shared.scheduledWorkouts
    }

    func schedule(_ plan: WorkoutPlan, at date: DateComponents) async {
        await WorkoutScheduler.shared.schedule(plan, at: date)
    }

    func remove(_ plan: WorkoutPlan, at date: DateComponents) async {
        await WorkoutScheduler.shared.remove(plan, at: date)
    }

    /// Restricted reads as denied: neither can be changed from the app.
    static func authorization(_ state: WorkoutScheduler.AuthorizationState) -> WatchAuthorization {
        if state == .authorized { return .authorized }
        if state == .notDetermined { return .notDetermined }
        return .denied
    }
}
