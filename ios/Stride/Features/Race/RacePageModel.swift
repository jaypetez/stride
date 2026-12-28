import Foundation
import Observation
import StrideEngine

/// The race page as the screen shows it, all of it from one reading of the engine's day.
struct RaceContent: Equatable, Sendable {
    let page: RacePage
    /// How the race went and the days after it; nil unless it is over.
    let after: AfterRacePage?
    /// Today's own stop, so that both pages say the same; nil while Today does not stop training.
    private(set) var stop: TodayPage?
    /// The saved plan has a race, whatever `page` may show of it.
    let hasRace: Bool

    /// `today` is Today's page of the same day. It may be a normal day while the page is stopped, when only the race
    /// could not be worked out: its session never stands under a stop.
    init(page: RacePage, after: AfterRacePage? = nil, today: TodayPage? = nil, hasRace: Bool = true) {
        self.page = page
        self.after = after
        self.hasRace = hasRace
        if isStopped, let today, today.report.answer.kind == .halted {
            stop = today
        }
    }

    /// Only the stop may be shown: training is stopped, before the race or after it. The recovery card does not say so of
    /// a race that was not started, or that the runner has not been asked about.
    var isStopped: Bool {
        page.kind == .halted || !page.messages.isEmpty || page.passed?.recoveryCard == .paused
    }
}

enum RacePageState: Equatable, Sendable {
    case loading
    case loaded(RaceContent)
    case failed
}

/// The rows the engine reads what the runner entered for a race from, under core:shared's names (`StoredRaceRows`).
private struct RaceRows: Encodable {
    var racePlan: RacePlanRecord?
    var raceChecklist: [RaceChecklistRecord] = []
    var fuelProducts: [FuelProductRecord] = []
    var fuelLog: [FuelLogRecord] = []
    var fuelSettings: FuelSettingsRecord?
}

extension StrideStore {
    /// What the runner entered about `plan`'s race; nil when they entered nothing, or the plan has no race.
    func racePlanInputs(of plan: TrainingPlan?, engine: StrideEngine = .shared) throws -> RacePlanInputs? {
        try plan?.raceDate.flatMap { try racePlanInputs(raceDate: $0, engine: engine) }
    }

    func racePlanInputs(raceDate: String, engine: StrideEngine = .shared) throws -> RacePlanInputs? {
        guard let row = try racePlan(raceDate: raceDate) else { return nil }
        return try engine.racePlanInputs(RaceRows(racePlan: row))
    }

    /// What they entered beside it: the checklist, what they eat and drink, and the runs they logged it on.
    func raceEntries(
        of plan: TrainingPlan?, hasHealthFlags: Bool, engine: StrideEngine = .shared
    ) throws -> RaceEntries {
        let rows = RaceRows(
            raceChecklist: try plan?.raceDate.map { try raceChecklist(raceDate: $0) } ?? [],
            fuelProducts: try fuelProducts(), fuelLog: try fuelLog(), fuelSettings: try fuelSettings())
        return try engine.raceEntries(rows, hasHealthFlags: hasHealthFlags)
    }
}

/// Today, what the runner entered for the race, and Today's own page: what every page about the race is made of.
struct RaceToday {
    let day: EngineDay
    let entries: RaceEntries
    let page: TodayPage
    let hasRace: Bool
}

/// Reads the race page from the day every screen shares, so that a check-in holds and stops it as it does Today.
/// Blocking.
enum RaceLoader {
    private struct Unreadable: Error {}

    static func load(_ context: PlanContext, engine: StrideEngine = .shared) throws -> RaceContent {
        let today = try today(context, clock: context.clock.stopped, engine: engine)
        let page = today.day.racePage(today.entries)
        let after = today.day.afterRace(today.entries)
        // A race that is over without its page is not "no race".
        guard after != nil || page.passed == nil || !page.messages.isEmpty else { throw Unreadable() }
        return RaceContent(page: page, after: after, today: today.page, hasRace: today.hasRace)
    }

    /// At the stopped `clock`.
    static func today(
        _ context: PlanContext, clock: StrideClock, engine: StrideEngine = .shared
    ) throws -> RaceToday {
        guard let store = context.store() else { throw TodayLoader.NoDatabase() }
        let plan = try store.savedPlan().flatMap { try? TrainingPlan(json: $0.planJson) }
        let entries = try store.raceEntries(of: plan, hasHealthFlags: context.asksForDoctor(), engine: engine)
        let today = try TodayLoader(store, context: context, engine: engine).day(clock)
        return RaceToday(
            day: today.day, entries: entries,
            page: TodayPage(report: today.day.report, planUnreadable: today.planUnreadable),
            hasRace: plan?.raceDate != nil)
    }
}

/// The race page's state (Android `RaceViewModel`): loads off the main thread, and again after a sync, a check-in, a
/// change of the plan and at midnight.
@MainActor
@Observable
final class RacePageModel {
    typealias Source = @Sendable () throws -> RaceContent
    typealias Saving = @Sendable (_ edit: AfterRaceEdit, _ raceDate: String) throws -> Void

    private(set) var state: RacePageState = .loading
    /// The last answer was not saved.
    private(set) var saveFailed = false
    private(set) var failures = 0
    private(set) var saves = 0
    private var isSaving = false
    private let source: Source
    private let saving: Saving
    /// The newest load; an older one that ends later is dropped, so it cannot bring back what a check-in just stopped.
    private var latest = 0

    init(source: @escaping Source, saving: @escaping Saving = { _, _ in }) {
        self.source = source
        self.saving = saving
    }

    convenience init(context: PlanContext) {
        self.init(
            source: { try RaceLoader.load(context) }, saving: { try $0.save(raceDate: $1, context: context) })
    }

    func load() async {
        latest += 1
        let ours = latest
        let source = source
        let result = await Task.detached(priority: .userInitiated) { () -> RacePageState in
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

    /// Saves `edit` for the race that is over; a second tap before the page has changed does nothing.
    func save(_ edit: AfterRaceEdit) async {
        guard !isSaving, case .loaded(let content) = state, let raceDate = content.after?.raceDate else { return }
        isSaving = true
        let saving = saving
        let saved = await Task.detached { (try? saving(edit, raceDate)) != nil }.value
        saveFailed = !saved
        if saved { saves += 1 } else { failures += 1 }
        await load()
        isSaving = false
    }

    /// "Try again": back to loading, then load.
    func retry() async {
        state = .loading
        await load()
    }
}
