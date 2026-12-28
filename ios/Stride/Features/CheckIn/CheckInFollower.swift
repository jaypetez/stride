import StrideEngine

/// What follows the kept answers beside the app's screens: this morning's notification and the week on the Apple Watch.
/// It hangs on ``CheckInStore``'s own signal, so every way to answer is followed, the note on a run among them (#1313).
@MainActor
final class CheckInFollower {
    /// The app's; `StrideApp` starts it.
    static let app = CheckInFollower(context: .live, scheduler: SystemWatchScheduler(), memory: WatchSendMemory())

    /// How often it followed, for the tests.
    private(set) var runs = 0
    private(set) var isRunning = false
    /// An answer came while the last one was followed.
    private var isStale = false
    private let context: PlanContext
    private let scheduler: any WatchWorkoutScheduling
    private let memory: WatchSendMemory
    private let engine: StrideEngine

    init(
        context: PlanContext, scheduler: any WatchWorkoutScheduling, memory: WatchSendMemory,
        engine: StrideEngine = .shared
    ) {
        self.context = context
        self.scheduler = scheduler
        self.memory = memory
        self.engine = engine
    }

    func start() {
        context.checkIns.changes.onAnswer = { [weak self] in self?.answered() }
    }

    /// One at a time, or two could replace the watch's workouts at once; answers in between are followed together.
    private func answered() {
        isStale = true
        guard !isRunning else { return }
        isRunning = true
        Task {
            while isStale {
                isStale = false
                await follow()
                runs += 1
            }
            isRunning = false
        }
    }

    /// What the answers leave of today, and the plan's week for the watch.
    private struct Kept: Sendable {
        var summary: CheckInSummary
        /// The week's key; nil without a plan, and when the plan or the day cannot be read.
        var week: String?
    }

    private func read() async -> Kept? {
        let context = context
        let engine = engine
        return await Task.detached { () -> Kept? in
            guard let store = context.store() else { return nil }
            guard let day = try? TodayLoader(store, context: context, engine: engine).day() else {
                return Kept(summary: context.checkIns.summary(store.mode, clock: context.clock))
            }
            var week: String?
            if let record = try? store.savedPlan(), let plan = try? TrainingPlan(json: record.planJson) {
                week = WatchSendMemory.key(
                    planId: record.planId, revision: plan.revision ?? 1, today: context.clock.today)
            }
            return Kept(summary: day.report.checkIn, week: week)
        }.value
    }

    private func follow() async {
        guard let kept = await read() else { return }
        let now = kept.summary
        // This morning's report may name a session the answer now rests, or readiness beside a held day. A later one
        // reads the kept answers (Android `withdrawReportWhenHeld`).
        if now.stopped || now.phase != nil || now.painPhase != nil {
            context.notifier.cancel()
        }
        memory.expire()
        let watch = WatchSendModel(context: context, scheduler: scheduler, memory: memory)
        if let week = kept.week {
            await watch.resendIfNeeded(key: week)
        } else if now.stopped {
            // A plan that cannot be read gives no week to send, but no workout may stay there.
            await watch.clear()
        }
    }
}
