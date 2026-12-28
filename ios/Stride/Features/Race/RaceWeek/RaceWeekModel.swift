import Foundation
import Observation
import StrideEngine

/// Race week and race day as the screen shows them, all of it from one reading of the engine's day.
struct RaceWeekContent: Equatable, Sendable {
    let page: RaceWeekPage
    /// Today's own stop, so that both pages say the same; nil while Today does not stop training.
    private(set) var stop: TodayPage?
    /// The saved plan has a race, whatever `page` may show of it.
    let hasRace: Bool
    /// The day (YYYY-MM-DD) and the zone it was read for: the start time is the phone's local time.
    let day: String
    let zone: String

    init(page: RaceWeekPage, today: TodayPage? = nil, hasRace: Bool = true, day: String, zone: String) {
        self.page = page
        self.hasRace = hasRace
        self.day = day
        self.zone = zone
        if isStopped, let today, today.report.answer.kind == .halted {
            stop = today
        }
    }

    /// Only the stop may be shown, on race morning too.
    var isStopped: Bool { page.state.kind == .halted || !page.state.messages.isEmpty }

    /// Race week and race day while the race is on: nil for a stop and for a race a check-in holds.
    var ahead: RaceWeekPage.Ahead? { isStopped || page.state.kind != .ahead ? nil : page.ahead }

    /// It is race day: the screen turns into the clock.
    var isRaceDay: Bool { ahead?.isRaceDay == true }

    /// `clock` is on another day or in another zone, e.g. after midnight or a flight: the start is another instant.
    func isOutdated(_ clock: StrideClock) -> Bool { day != clock.today || zone != clock.zone.identifier }
}

enum RaceWeekState: Equatable, Sendable {
    case loading
    case loaded(RaceWeekContent)
    case failed

    var content: RaceWeekContent? {
        guard case .loaded(let content) = self else { return nil }
        return content
    }
}

/// The page, and its race clock at an instant.
struct RaceWeekReading: Sendable {
    let content: RaceWeekContent
    let clock: @Sendable (_ epochSec: Int64) -> RaceClock
}

/// Reads race week from the day every screen shares, so that a check-in holds and stops it as it does Today. Blocking.
enum RaceWeekLoader {
    static func load(_ context: PlanContext, engine: StrideEngine = .shared) throws -> RaceWeekReading {
        let clock = context.clock.stopped
        let today = try RaceLoader.today(context, clock: clock, engine: engine)
        let week = today.day.raceWeek(today.entries)
        return RaceWeekReading(
            content: RaceWeekContent(
                page: week.page, today: today.page, hasRace: today.hasRace, day: clock.today,
                zone: clock.zone.identifier),
            clock: { week.clock(epochSec: $0) })
    }
}

/// What the runner changes on race week and race day, saved at once (Android `RaceDayViewModel`). Blocking.
enum RaceWeekEdit: Sendable, Equatable {
    case tick(item: String, done: Bool)
    /// Nil keeps the app's own words, so that they follow the phone's language.
    case reword(item: String, text: String?, daysBefore: Int)
    case add(text: String, daysBefore: Int)
    /// An own item is deleted, one of the app's is hidden.
    case remove(item: String)
    /// HH:mm. The planned start, or the right time of one that was tapped.
    case startTime(String)
    case start
    /// The start was the planned one, also when the race is on; while that time is still to come, the tap was a
    /// mistake.
    case undoStart
    /// The race is over: finished, or stopped on the way.
    case over(RaceOutcome)

    func save(raceDate: String, context: PlanContext, engine: StrideEngine = .shared) throws {
        guard let store = context.store() else { throw TodayLoader.NoDatabase() }
        let now = context.clock.now.formatted(.iso8601)
        switch self {
        case .tick, .reword, .add, .remove: try saveItem(raceDate, in: store, now: now, engine: engine)
        case .startTime(let time):
            try store.updateRacePlan(raceDate: raceDate) { try Self.putStart(&$0, at: time, context.clock, engine) }
        case .undoStart:
            try store.updateRacePlan(raceDate: raceDate) { row in
                let planned = row.startTime
                try Self.putStart(&row, at: planned, context.clock, engine)
            }
        case .start, .over:
            try store.updateRacePlan(raceDate: raceDate) { change(&$0, now: now) }
        }
        // Every page about the race reads it again, in every window.
        context.checkIns.announce(onlyPlan: true)
    }

    private func saveItem(_ raceDate: String, in store: StrideStore, now: String, engine: StrideEngine) throws {
        switch self {
        case .tick(let item, let done):
            try store.updateRaceChecklistItem(raceDate: raceDate, itemId: item) { $0.doneAt = done ? now : nil }
        case .reword(let item, let text, let daysBefore):
            let edited = try engine.reworded(RaceChecklistEdit(itemId: item), text: text, daysBefore: daysBefore)
            try Self.store(edited, raceDate, in: store)
        case .add(let text, let daysBefore):
            if let own = try engine.ownItem(newId: UUID().uuidString, text: text, daysBefore: daysBefore) {
                try Self.store(own, raceDate, in: store)
            }
        case .remove(let item) where engine.isOwnItem(item):
            try store.deleteRaceChecklistItem(raceDate: raceDate, itemId: item)
        case .remove(let item):
            try store.updateRaceChecklistItem(raceDate: raceDate, itemId: item) { $0.hidden = true }
        case .startTime, .start, .undoStart, .over: break
        }
    }

    /// The words and the day; the item's tick stays.
    private static func store(_ item: RaceChecklistEdit, _ raceDate: String, in store: StrideStore) throws {
        try store.updateRaceChecklistItem(raceDate: raceDate, itemId: item.itemId) { row in
            row.text = item.text
            row.daysBefore = item.daysBefore
        }
    }

    /// The engine says whether `time` is when the race started or when it is planned. Without one there is no start.
    private static func putStart(
        _ row: inout RacePlanRecord, at time: String?, _ clock: StrideClock, _ engine: StrideEngine
    ) throws {
        guard let time else {
            row.startedAt = nil
            return
        }
        var inputs = RacePlanInputs(raceDate: row.raceDate)
        inputs.startTime = row.startTime
        inputs.startedAt = row.startedAt
        let put = try engine.starting(inputs, at: time, epochSec: clock.epochSec, zone: clock.zone)
        row.startTime = put.startTime
        row.startedAt = put.startedAt
    }

    private func change(_ row: inout RacePlanRecord, now: String) {
        switch self {
        case .start: row.startedAt = now
        case .over(let outcome): row.outcome = outcome.rawValue
        case .tick, .reword, .add, .remove, .startTime, .undoStart: break
        }
    }
}

/// The state of race week and race day (Android `RaceDayViewModel`): loads off the main thread, counts the race clock,
/// and loads again when the day or the zone is another one.
@MainActor
@Observable
final class RaceWeekPageModel {
    typealias Source = @Sendable () throws -> RaceWeekReading
    typealias Saving = @Sendable (_ edit: RaceWeekEdit, _ raceDate: String) throws -> Void

    private(set) var state: RaceWeekState = .loading
    /// What the plan says for this moment; without a number unless it is race day and the race is on.
    private(set) var raceClock: RaceClock?
    /// The last change was not saved.
    private(set) var saveFailed = false
    private(set) var failures = 0
    /// Goes up with each start and finish that was saved.
    private(set) var starts = 0
    private let source: Source
    private let saving: Saving
    private let now: @Sendable () -> StrideClock
    private var reading: RaceWeekReading?
    /// The newest load; an older one that ends later is dropped, so it cannot bring back what a check-in just stopped.
    private var latest = 0

    init(
        source: @escaping Source, now: @escaping @Sendable () -> StrideClock, saving: @escaping Saving = { _, _ in }
    ) {
        self.source = source
        self.now = now
        self.saving = saving
    }

    convenience init(context: PlanContext) {
        self.init(
            source: { try RaceWeekLoader.load(context) }, now: { context.clock },
            saving: { try $0.save(raceDate: $1, context: context) })
    }

    func load() async {
        latest += 1
        let ours = latest
        let source = source
        let read = await Task.detached(priority: .userInitiated) { try? source() }.value
        guard ours == latest else { return }
        reading = read
        raceClock = read?.clock(now().epochSec)
        state = read.map { .loaded($0.content) } ?? .failed
    }

    /// "Try again": back to loading, then load.
    func retry() async {
        state = .loading
        await load()
    }

    /// The race clock now. At midnight and in another zone everything is read again first, and once the clock has stopped:
    /// after midnight the race is then over (#1325).
    func tick() async {
        guard let reading else { return }
        let clock = now()
        if reading.content.isOutdated(clock) {
            await load()
            return
        }
        let shown = reading.clock(clock.epochSec)
        if shown.phase == .over, raceClock?.phase == .running {
            await load()
        } else if shown != raceClock {
            raceClock = shown
        }
    }

    /// A form was saved after the change that was not: the phone's database takes changes again.
    func formSaved() { saveFailed = false }

    /// Saves `edit` for the race on screen; false when it was not saved.
    @discardableResult
    func save(_ edit: RaceWeekEdit) async -> Bool {
        guard let raceDate = state.content?.ahead?.raceDate else { return false }
        let saving = saving
        let saved = await Task.detached { (try? saving(edit, raceDate)) != nil }.value
        saveFailed = !saved
        if !saved {
            failures += 1
        } else {
            switch edit {
            case .start, .over: starts += 1
            default: break
            }
        }
        await load()
        return saved
    }
}
