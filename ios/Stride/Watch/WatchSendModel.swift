import Foundation
import Observation
import StrideEngine
import WorkoutKit

/// Reads the saved plan's coming week as watch workouts. The engine picks the sessions and maps their steps
/// (core:shared `WatchWorkouts`); Swift only reads the store and passes today.
enum WatchWeekLoader {
    /// The sessions with a watch workout over the seven days from today, with the days a check-in holds rested or
    /// eased; empty without a saved plan and while a check-in stops training.
    static func sessions(context: PlanContext, engine: StrideEngine = .shared) throws -> [WatchSession] {
        guard let store = context.store() else { return [] }
        return try TodayLoader(store, context: context, engine: engine).day().watchWeek()
    }
}

/// What was last sent to the watch: the plan, its revision and the day, so a re-plan, an undo, a new plan or a new
/// day sends the week again (replacing what was sent), but only once the user has sent it themselves.
struct WatchSendMemory: @unchecked Sendable {
    // UserDefaults is thread-safe; it is not marked Sendable.
    let defaults: UserDefaults
    static let key = "watch.sentKey"

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    var sentKey: String? {
        get { defaults.string(forKey: Self.key) }
        nonmutating set { defaults.set(newValue, forKey: Self.key) }
    }

    /// The week changed without a new plan: a sent one is sent again. It never says why, as preferences are backed up.
    func expire() {
        if sentKey != nil { sentKey = "expired" }
    }

    /// The key of a plan revision's week as of `today`.
    static func key(planId: String, revision: Int, today: String) -> String {
        "\(planId)#\(revision)@\(today)"
    }
}

/// Where "Send to Apple Watch" is.
enum WatchSendStep: Equatable, Sendable {
    case idle
    /// Waiting for the system prompt or the scheduler.
    case working
    /// This device cannot schedule workouts.
    case unsupported
    /// Permission is off: point to Settings.
    case denied
    case sent(count: Int)
}

/// The "Send to Apple Watch" model: the coming week as watch workouts, permission only when the user sends, and a
/// send that replaces every workout Stride scheduled before instead of adding to them.
@MainActor
@Observable
final class WatchSendModel {
    private(set) var sessions: [WatchSession] = []
    private(set) var loaded = false
    private(set) var step: WatchSendStep = .idle

    private let context: PlanContext
    private let scheduler: any WatchWorkoutScheduling
    private let memory: WatchSendMemory
    private let engine: StrideEngine

    init(
        context: PlanContext, scheduler: any WatchWorkoutScheduling, memory: WatchSendMemory = WatchSendMemory(),
        engine: StrideEngine = .shared
    ) {
        self.context = context
        self.scheduler = scheduler
        self.memory = memory
        self.engine = engine
    }

    /// Reads the coming week from the saved plan, off the main actor.
    func prepare() async {
        let context = context
        let engine = engine
        sessions = await Task.detached { (try? WatchWeekLoader.sessions(context: context, engine: engine)) ?? [] }.value
        loaded = true
    }

    /// "Send": asks for permission if it was never asked, then replaces the scheduled workouts with the week's.
    func send(key: String) async {
        guard scheduler.isSupported else {
            step = .unsupported
            return
        }
        step = .working
        var state = await scheduler.authorization()
        if state == .notDetermined {
            state = await scheduler.requestAuthorization()
        }
        guard state == .authorized else {
            step = .denied
            return
        }
        if !loaded { await prepare() }
        let count = await replace(with: sessions)
        memory.sentKey = key
        step = .sent(count: count)
    }

    /// After a re-plan, an undo, a new plan or a new day: sends the week again when the user sent one before and
    /// permission is still on. Never asks for permission.
    func resendIfNeeded(key: String) async {
        guard let sent = memory.sentKey, sent != key, scheduler.isSupported else { return }
        guard await scheduler.authorization() == .authorized else { return }
        await prepare()
        _ = await replace(with: sessions)
        memory.sentKey = key
    }

    /// Removes the week sent before, with nothing in its place. It is sent again once there is one. Never asks for
    /// permission.
    func clear() async {
        guard memory.sentKey != nil, scheduler.isSupported, await scheduler.authorization() == .authorized else {
            return
        }
        _ = await replace(with: [])
    }

    /// Closes the message.
    func dismiss() {
        step = .idle
    }

    /// Removes every workout Stride scheduled that is not done yet, then schedules `sessions` on their days.
    private func replace(with sessions: [WatchSession]) async -> Int {
        for old in await scheduler.scheduledWorkouts() where !old.complete {
            await scheduler.remove(old.plan, at: old.date)
        }
        for session in sessions {
            await scheduler.schedule(
                WatchWorkoutBuilder.workoutPlan(session.workout), at: WatchWorkoutBuilder.dateComponents(session))
        }
        return sessions.count
    }
}
