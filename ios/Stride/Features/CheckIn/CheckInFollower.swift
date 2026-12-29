import StrideEngine

/// What follows the kept answers beside the app's screens: this morning's notification and the week on the Apple Watch.
/// It hangs on ``CheckInStore``'s own signal, so every way to answer is followed, the note on a run among them (#1313).
/// The runner's own changes to the plan and their undo come the same way (IOS-126): they change the week too.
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

    /// At launch and back in front: a stop whose answer was never followed, as the app ended in between, or one that is
    /// there because the answers cannot be read any more. Anything else is left alone, so a normal start sends nothing.
    func checkForStop() async {
        let context = context
        let isStopped = await Task.detached { () -> Bool in
            guard let store = context.store(), store.mode == .real else { return false }
            return context.checkIns.summary(store.mode, clock: context.clock).stopped
        }.value
        if isStopped { answered() }
    }

    /// One at a time; answers in between are followed together. The watch's workouts have a queue of their own
    /// (``WatchTurns``), as the plan's page sends them too.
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
        /// There is no plan any more, as after it was deleted: not one that cannot be read.
        var isPlanGone = false
    }

    private func read() async -> Kept? {
        let context = context
        let engine = engine
        return await Task.detached { () -> Kept? in
            // The watch and the notification are the runner's own; the demo's answers are not.
            guard let store = context.store(), store.mode == .real else { return nil }
            guard let day = try? TodayLoader(store, context: context, engine: engine).day() else {
                return Kept(summary: context.checkIns.summary(store.mode, clock: context.clock))
            }
            var kept = Kept(summary: day.report.checkIn)
            do {
                if let record = try store.savedPlan() {
                    let plan = try TrainingPlan(json: record.planJson)
                    kept.week = WatchSendMemory.key(
                        planId: record.planId, revision: plan.revision ?? 1, today: context.clock.today)
                } else {
                    kept.isPlanGone = true
                }
            } catch {
                // It cannot be read: no week to send.
            }
            return kept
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
        // A plan that cannot be read gives no week to send, but no workout may stay there during a stop, or of a plan
        // that was deleted. Its week is sent again when it is brought back.
        if kept.week != nil || kept.isPlanGone || now.stopped {
            let watch = WatchSendModel(context: context, scheduler: scheduler, memory: memory)
            await watch.resendAfterAnswer(key: kept.week)
        } else {
            memory.expire()
        }
    }
}
