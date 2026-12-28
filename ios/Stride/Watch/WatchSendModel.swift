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

    /// The week changed, or is only partly there yet: ``sentKey`` matches no week, and is there so that one is sent again.
    static let expired = "expired"

    var sentKey: String? {
        get { defaults.string(forKey: Self.key) }
        nonmutating set { defaults.set(newValue, forKey: Self.key) }
    }

    /// The week changed without a new plan: a sent one is sent again. It never says why, as preferences are backed up.
    func expire() {
        if sentKey != nil { sentKey = Self.expired }
    }

    /// The key of a plan revision's week as of `today`.
    static func key(planId: String, revision: Int, today: String) -> String {
        "\(planId)#\(revision)@\(today)"
    }
}

/// Whose turn it is to replace the watch's workouts: one replacement at a time in the whole app, in the order they were
/// asked for. Two at once would leave every workout twice, or add workouts just after a stop took them away.
@MainActor
final class WatchTurns {
    static let app = WatchTurns()
    private var last: Task<Void, Never>?

    private init() {}

    /// Runs `work` once everything asked for before is done. It runs to its end, also when the caller is cancelled:
    /// half a week is worse than one too many.
    func take(_ work: @escaping @MainActor () async -> Void) async {
        let before = last
        let turn = Task {
            await before?.value
            await work()
        }
        last = turn
        await turn.value
    }

    /// "Delete all data": nothing Stride scheduled stays on the watch, and nothing is sent again. Never asks for permission.
    func forgetWeek(_ scheduler: any WatchWorkoutScheduling, _ memory: WatchSendMemory) async {
        await take {
            if scheduler.isSupported, await scheduler.authorization() == .authorized {
                await scheduler.removeScheduled(includingDone: true)
            }
            memory.sentKey = nil
        }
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
    /// The demo's plan stays off the watch, which is the runner's own: their training may be stopped.
    private(set) var isDemo = false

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
        isDemo = await readIsDemo()
        sessions = await Task.detached { (try? WatchWeekLoader.sessions(context: context, engine: engine)) ?? [] }.value
        loaded = true
    }

    /// "Send": asks for permission if it was never asked, then replaces the scheduled workouts with the week's.
    /// Nothing in the demo.
    func send(key: String) async {
        isDemo = await readIsDemo()
        guard !isDemo else { return }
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
        await WatchTurns.app.take {
            await self.replaceWithWeek(key: key)
            // A stop since the week was shown leaves nothing to send, and the sheet says so.
            self.step = self.sessions.isEmpty ? .idle : .sent(count: self.sessions.count)
        }
    }

    /// After a re-plan, an undo, a new plan or a new day: sends the week again when the user sent one before and
    /// permission is still on. Never asks for permission, and never for the demo's plan: the watch is the runner's own.
    func resendIfNeeded(key: String) async {
        await WatchTurns.app.take {
            guard self.memory.sentKey != key, await self.canResend() else { return }
            await self.replaceWithWeek(key: key)
        }
    }

    /// After an answer about illness or pain, which changes the week and not its `key`; nil when the plan cannot be read:
    /// then the week sent before is removed with nothing in its place, and sent again once there is one.
    func resendAfterAnswer(key: String?) async {
        await WatchTurns.app.take {
            // In the turn: a week that was being sent when the answer came would take this back.
            self.memory.expire()
            guard await self.canResend() else { return }
            if let key {
                await self.replaceWithWeek(key: key)
            } else {
                await self.replace(with: [])
            }
        }
    }

    /// The user has sent a week before, permission is still on, and it is not the demo.
    private func canResend() async -> Bool {
        guard memory.sentKey != nil, scheduler.isSupported, await !readIsDemo() else { return false }
        return await scheduler.authorization() == .authorized
    }

    private func readIsDemo() async -> Bool {
        let context = context
        return await Task.detached { context.store()?.mode == .demo }.value
    }

    /// The week is read here and not before: what was asked for first may have changed it.
    private func replaceWithWeek(key: String) async {
        await prepare()
        // Before the first workout: a send that is cut off leaves some on the watch, and a stop has to find them.
        if !sessions.isEmpty { memory.sentKey = WatchSendMemory.expired }
        await replace(with: sessions)
        memory.sentKey = key
    }

    /// Closes the message.
    func dismiss() {
        step = .idle
    }

    /// Removes every workout Stride scheduled that is not done yet, then schedules `sessions` on their days.
    private func replace(with sessions: [WatchSession]) async {
        await scheduler.removeScheduled()
        for session in sessions {
            await scheduler.schedule(
                WatchWorkoutBuilder.workoutPlan(session.workout), at: WatchWorkoutBuilder.dateComponents(session))
        }
    }
}
