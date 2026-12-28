import Foundation
import Observation
import StrideEngine

/// The changes the page offers, one open at a time (Android `EditSection`).
enum PlanEditSection: String, CaseIterable, Sendable {
    case move, timeOff, days, race, tuneUp
}

/// The plan as "Change your plan" shows it, from one reading of the engine's day.
struct PlanEditContent: Sendable {
    let today: String
    let units: Units
    /// The plan as the screens draw it, with the days a check-in holds; never to save.
    let plan: TrainingPlan
    /// Every week whose runs can move, this week first.
    let weeks: [PlanWeekModel]
}

enum PlanEditState: Sendable {
    case loading
    case failed
    /// Training is stopped: only the stop, as Today says it.
    case paused(TodayPage)
    case noPlan
    case loaded(PlanEditContent)
}

/// Reads the page from the day every screen shares. Blocking.
enum PlanEditLoader {
    struct PlanUnreadable: Error {}

    static func load(context: PlanContext, engine: StrideEngine = .shared) throws -> PlanEditState {
        guard let store = context.store() else { throw TodayLoader.NoDatabase() }
        let clock = context.clock.stopped
        let read = try TodayLoader(store, context: context, engine: engine).day(clock)
        let report = read.day.report
        guard !report.checkIn.stopped else {
            return .paused(TodayPage(report: report, planUnreadable: read.planUnreadable))
        }
        guard !read.planUnreadable else { throw PlanUnreadable() }
        guard let plan = read.day.plan else { return .noPlan }
        let units = context.units()
        let page = try engine.planEditPage(
            plan, form: try engine.planEditForm(today: clock.today), today: clock.today, units: units)
        let weeks = (page.firstWeek...max(page.firstWeek, page.lastWeek)).compactMap { read.day.planWeek($0) }
        return .loaded(PlanEditContent(today: clock.today, units: units, plan: plan, weeks: weeks))
    }
}

/// "Change your plan" (IOS-126; Android `PlanEditViewModel`): the form over the saved plan, and the change it asks for,
/// which ``change`` shows, saves and takes back. The form's rules are the engine's (ADR 0012).
@MainActor
@Observable
final class PlanEditModel {
    private(set) var state: PlanEditState = .loading
    /// What the fields show and allow; nil until the plan is read.
    private(set) var page: PlanEditPage?
    /// Something typed that cannot be read.
    private(set) var problem: PlanEditAsk.Problem?
    /// The open part of the page.
    var section: PlanEditSection? = .move
    let change: PlanChangeModel

    private(set) var form: PlanEditForm?
    private var weekNumber: Int?
    private let context: PlanContext
    private let engine: StrideEngine
    /// The newest load; an older one that ends later is dropped, so it cannot bring back what a check-in just stopped.
    private var latest = 0

    init(context: PlanContext, engine: StrideEngine = .shared) {
        self.context = context
        self.engine = engine
        change = PlanChangeModel(store: PlanChangeStore(context: context, engine: engine))
    }

    /// For previews and snapshots: a page already showing `state`.
    init(
        state: PlanEditState, section: PlanEditSection? = .move, change: PlanChangeModel? = nil,
        context: PlanContext = .preview, engine: StrideEngine = .shared
    ) {
        self.context = context
        self.engine = engine
        self.change = change ?? PlanChangeModel(store: PlanChangeStore(context: context, engine: engine))
        self.section = section
        show(state)
    }

    var content: PlanEditContent? {
        if case .loaded(let content) = state { content } else { nil }
    }

    func load() async {
        latest += 1
        let ours = latest
        let context = context
        let engine = engine
        let result = await Task.detached(priority: .userInitiated) {
            (try? PlanEditLoader.load(context: context, engine: engine)) ?? .failed
        }.value
        guard ours == latest else { return }
        show(result)
    }

    /// "Try again": back to loading, then load.
    func retry() async {
        state = .loading
        await load()
    }

    private func show(_ next: PlanEditState) {
        // What was filled in is about days ahead of the day it was filled in on.
        if case .loaded(let content) = next {
            if form == nil || self.content?.today != content.today { form = nil }
        } else {
            form = nil
            weekNumber = nil
            problem = nil
        }
        state = next
        // A stop also closes a change that was being made.
        if case .paused = next { change.stopped() }
        refresh()
    }

    private func refresh() {
        guard let content else {
            page = nil
            return
        }
        if form == nil { form = try? engine.planEditForm(today: content.today) }
        page = form.flatMap {
            try? engine.planEditPage(content.plan, form: $0, today: content.today, units: content.units)
        }
        if page == nil { state = .failed }
    }

    // MARK: - The form

    /// Changes a field; the engine keeps the break in order.
    func edit(_ edit: (inout PlanEditForm) -> Void) {
        guard var next = form else { return }
        edit(&next)
        guard let tidied = try? engine.planEditTidied(next) else { return }
        form = tidied
        problem = nil
        refresh()
    }

    /// The break starts on `date` and keeps its length.
    func startTimeOff(on date: String) {
        guard let form, let next = try? engine.planEditForm(form, startingOn: date) else { return }
        edit { $0 = next }
    }

    func toggle(_ section: PlanEditSection) {
        self.section = self.section == section ? nil : section
    }

    // MARK: - The week on show

    var week: PlanWeekModel? {
        guard let content else { return nil }
        return content.weeks.first { $0.weekNumber == weekNumber } ?? content.weeks.first
    }

    var weekRange: ClosedRange<Int> {
        let numbers = content?.weeks.map(\.weekNumber) ?? []
        return (numbers.min() ?? 1)...(numbers.max() ?? 1)
    }

    func showWeek(_ number: Int) {
        guard weekRange.contains(number) else { return }
        weekNumber = number
    }

    // MARK: - Changes

    /// Shows the day's run on another day; onto another run they change places.
    func move(from day: String, to target: String) async {
        guard day != target else { return }
        let engine = engine
        await change.preview { try engine.planMove($0, from: day, to: target) }
    }

    /// Shows what a part of the form asks for, or says what cannot be read.
    func preview(_ part: PlanEditPart) async {
        guard let form, let content else { return }
        let ask = try? engine.planEditAsk(part, form: form, plan: content.plan, units: content.units)
        problem = ask?.problem
        if let request = ask?.request { await change.preview(request) }
    }

    func removeTuneUp(on date: String) async {
        await change.preview(.removeTuneUp(date: date))
    }

    /// The race of `date` on another day instead: one change, with one undo.
    func moveTuneUp(from date: String, to day: String) async {
        guard date != day else { return }
        await change.preview(.moveTuneUp(from: date, to: day))
    }

    /// Saves the change on show. What was filled in is done with.
    func apply() async {
        guard await change.apply() != nil else { return }
        // A fresh form at once: the page keeps its fields while the plan is read again.
        form = content.flatMap { try? engine.planEditForm(today: $0.today) }
        problem = nil
        refresh()
        await load()
    }

    func undo() async {
        await change.undo()
        await load()
    }
}
