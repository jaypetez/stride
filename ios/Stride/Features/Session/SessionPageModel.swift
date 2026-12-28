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
    typealias DaySource = @Sendable (_ date: String) throws -> SessionContent
    typealias Marking = @Sendable (_ key: String, _ action: PlanMarkAction) throws -> Void

    private(set) var state: SessionPageState = .loading
    /// What the last mark did, or that it was not saved.
    private(set) var message: String?
    private(set) var failures = 0
    private(set) var marks = 0
    /// The day on show: a session that moves takes the page with it.
    private(set) var date: String
    /// The open sheet that moves or shortens the session.
    private(set) var edit: SessionEditKind?
    /// The session it is about, kept while the page is read again.
    private(set) var editing: SessionPage.Model?
    /// The change to the plan on show there, and what came of the last one.
    let change: PlanChangeModel
    /// The day to go back to when a move is undone.
    private var movedFrom: String?
    private let source: DaySource
    private let marking: Marking
    /// The newest load; an older one that ends later is dropped, so it cannot bring back what a check-in just stopped.
    private var latest = 0

    init(
        date: String, source: @escaping DaySource, marking: @escaping Marking = { _, _ in },
        context: PlanContext = .preview
    ) {
        self.date = date
        self.source = source
        self.marking = marking
        change = PlanChangeModel(store: PlanChangeStore(context: context))
    }

    /// For tests: one page, whatever the day.
    convenience init(source: @escaping Source, marking: @escaping Marking = { _, _ in }) {
        self.init(date: "", source: { _ in try source() }, marking: marking)
    }

    convenience init(date: String, index: Int, context: PlanContext) {
        self.init(
            date: date,
            source: { try SessionLoader.load(date: $0, index: index, context: context) },
            marking: { key, action in
                guard let store = context.store() else { throw TodayLoader.NoDatabase() }
                try PlanAdaptLoader.mark(
                    key, action: action, store: store, preferences: context.preferences, clock: context.clock)
                // Today and Plan read it again, in every window.
                context.checkIns.announce(onlyPlan: true)
            },
            context: context)
    }

    func load() async {
        latest += 1
        let ours = latest
        let source = source
        let date = date
        let result = await Task.detached(priority: .userInitiated) { () -> SessionPageState in
            do {
                return .loaded(try source(date))
            } catch {
                return .failed
            }
        }.value
        guard ours == latest else { return }
        state = result
        // A stop also closes a change that was being made, and leaves nothing of the last one.
        if case .loaded(let content) = result, content.page.kind == .halted {
            edit = nil
            change.stopped()
        } else if let model = Self.session(result) {
            editing = model
            if let edit, !model.allows(edit) { closeEdit() }
        } else {
            // The session is gone from this day, so there is nothing left to move or shorten.
            closeEdit()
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

    // MARK: - Moving and shortening it (IOS-126)

    func openEdit(_ kind: SessionEditKind) {
        guard let model = Self.session(state), model.allows(kind) else { return }
        change.cancel()
        editing = model
        edit = kind
    }

    private static func session(_ state: SessionPageState) -> SessionPage.Model? {
        if case .loaded(let content) = state { content.page.model } else { nil }
    }

    /// Closes the sheet; a change that is being saved keeps it open.
    func closeEdit() {
        guard !change.isSaving else { return }
        change.cancel()
        edit = nil
    }

    /// Shows the session on another day; onto another run they change places.
    func previewMove(to day: String) async {
        let from = date
        await change.preview { try StrideEngine.shared.planMove($0, from: from, to: day) }
    }

    func previewShorter(_ minutes: Int) async {
        await change.preview(.shorten(date: date, minutes: Double(minutes)))
    }

    /// Saves exactly what was shown, then follows the session to its new day.
    func applyEdit() async {
        guard let request = await change.apply() else { return }
        edit = nil
        message = nil
        movedFrom = nil
        switch request {
        case .move(let from, let target) where from == date, .swap(let from, let target) where from == date:
            movedFrom = date
            date = target
        default: break
        }
        await load()
    }

    /// Takes the last change back, and the page with it.
    func undoEdit() async {
        if await change.undo(), let movedFrom {
            date = movedFrom
        }
        movedFrom = nil
        await load()
    }
}
