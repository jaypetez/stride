import Foundation
import Observation
import StrideEngine

/// One session as the screen shows it, all of it from one reading of the engine's day.
struct SessionContent: Equatable, Sendable {
    let page: SessionPage
    /// Today's own stop, so that both pages say the same; nil while training is not stopped.
    var stop: TodayPage?
    /// What "Send to Apple Watch" can send of it; nil when it does not go to the watch.
    var watch: SessionWatch?
}

/// The week that holds the session, as the watch gets it.
struct SessionWatch: Equatable, Sendable {
    let planId: String
    let revision: Int
    let today: String
}

enum SessionPageState: Equatable, Sendable {
    case loading
    case loaded(SessionContent)
    case failed
}

/// Reads one session from the day every screen shares. Blocking.
enum SessionLoader {
    static func load(
        date: String, index: Int, context: PlanContext, engine: StrideEngine = .shared
    ) throws -> SessionContent {
        guard let store = context.store() else { throw TodayLoader.NoDatabase() }
        let loader = TodayLoader(store, context: context, engine: engine)
        let today = try loader.day(context.clock.stopped)
        let page = today.day.session(date: date, index: index)
        guard page.kind != .halted else {
            return SessionContent(
                page: page, stop: TodayPage(report: today.day.report, planUnreadable: today.planUnreadable))
        }
        guard page.onWatch, page.model?.isAhead == true, let record = try store.savedPlan()
        else { return SessionContent(page: page) }
        let revision = try TrainingPlan(json: record.planJson).revision ?? 1
        return SessionContent(
            page: page,
            watch: SessionWatch(planId: record.planId, revision: revision, today: today.day.report.answer.date))
    }
}

/// The session page's state (Android `SessionViewModel`): loads off the main thread, and again after a mark, a sync, a
/// check-in and at midnight.
@MainActor
@Observable
final class SessionPageModel {
    typealias Source = @Sendable () throws -> SessionContent
    typealias Marking = @Sendable (_ key: String, _ action: PlanMarkAction) throws -> Void

    private(set) var state: SessionPageState = .loading
    /// What the last mark did, or that it was not saved.
    private(set) var message: String?
    private(set) var failures = 0
    private(set) var marks = 0
    private let source: Source
    private let marking: Marking
    /// The newest load; an older one that ends later is dropped, so it cannot bring back what a check-in just stopped.
    private var latest = 0

    init(source: @escaping Source, marking: @escaping Marking = { _, _ in }) {
        self.source = source
        self.marking = marking
    }

    convenience init(date: String, index: Int, context: PlanContext) {
        self.init(
            source: { try SessionLoader.load(date: date, index: index, context: context) },
            marking: { key, action in
                guard let store = context.store() else { throw TodayLoader.NoDatabase() }
                try PlanAdaptLoader.mark(
                    key, action: action, store: store, preferences: context.preferences, clock: context.clock)
                // Today and Plan read it again, in every window.
                context.checkIns.announce(onlyPlan: true)
            })
    }

    func load() async {
        latest += 1
        let ours = latest
        let source = source
        let result = await Task.detached(priority: .userInitiated) { () -> SessionPageState in
            do {
                return .loaded(try source())
            } catch {
                return .failed
            }
        }.value
        if ours == latest {
            state = result
        }
    }

    /// "Try again": back to loading, then load.
    func retry() async {
        state = .loading
        await load()
    }

    /// Marks the shown session done or skipped, or clears its mark; the mark beats the matcher at every later sync.
    func mark(_ action: PlanMarkAction) async {
        guard case .loaded(let content) = state, let key = content.page.model?.key else { return }
        let marking = marking
        let saved = await Task.detached { (try? marking(key, action)) != nil }.value
        message = saved ? SessionText.marked(action) : SessionText.markFailed
        if saved { marks += 1 } else { failures += 1 }
        await load()
        // The Today widget shows whether it was done.
        await TodayWidgetPublisher.refresh()
    }
}
