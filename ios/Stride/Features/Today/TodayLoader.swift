import Foundation
import GRDB
import StrideEngine

extension StrideStore {
    /// Every stored wellness day, oldest first.
    func wellnessDays() throws -> [TodayWellnessRow] {
        try read { db in
            try DailyWellnessRecord.order(Column("date")).fetchAll(db).map(TodayWellnessRow.init)
        }
    }
}

extension TodayWellnessRow {
    init(_ row: DailyWellnessRecord) {
        self.init(
            date: row.date, restingHr: row.restingHr, hrvLastNightMs: row.hrvLastNightMs,
            hrvWeeklyAvgMs: row.hrvWeeklyAvgMs, hrvStatus: row.hrvStatus, sleepSec: row.sleepSec,
            sleepScore: row.sleepScore, stressAvg: row.stressAvg, bodyBatteryHigh: row.bodyBatteryHigh,
            bodyBatteryLow: row.bodyBatteryLow, steps: row.steps, weightKg: row.weightKg, source: row.source)
    }
}

/// What the Today screen shows.
struct TodayPage: Equatable, Sendable {
    /// The engine's day: the one answer and everything around it. For this screen only (ADR 0011).
    let report: DayReport
    /// The last illness answer was given a moment ago, so it can be taken back.
    var canTakeBack = false
    /// Today's answers about energy, soreness and stress; nil before they are given.
    var feel: SelfReport?
    /// A plan is saved but cannot be read. No training is shown then.
    var planUnreadable = false
}

/// Builds today for every surface (IOS-120): reads the stored rows, the saved plan and the kept check-in and hands them
/// to the shared engine, whose ``EngineDay`` is the one answer. Swift computes nothing (ADR 0012).
///
/// ``load()`` is the app's own screen. ``widget()`` and ``morningReport()`` leave the app, so they return only what the
/// engine lets out: "rest" or "easy", never why (ADR 0011).
///
/// The plan screen, the calendar file, the watch and the coach read the same day (``day()``), so none of them can offer
/// a session another one rests.
struct TodayLoader: Sendable {
    let store: StrideStore
    let preferences: SyncPreferences
    let clock: StrideClock
    /// Miles instead of kilometres (``UnitsSetting``).
    var imperial = false
    var engine: StrideEngine = .shared
    /// Where the check-in answers are kept; nil ignores them.
    var checkIns: CheckInStore?

    /// The Today screen. Blocking: call it off the main thread.
    func load() throws -> TodayPage {
        let clock = clock.stopped
        let today = try day(clock)
        return TodayPage(
            report: today.day.report, canTakeBack: checkIns?.canTakeBack(store.mode, clock: clock) ?? false,
            feel: try store.selfReport(date: clock.today).map { SelfReport($0) }, planUnreadable: today.planUnreadable)
    }

    /// The engine's day. Blocking.
    func day() throws -> EngineDay {
        try day(clock.stopped).day
    }

    /// The morning notification for today (IOS-105, MVP-027). Blocking.
    func morningReport() throws -> MorningReport {
        try day(clock.stopped).day.morningReport()
    }

    /// The Today widget's snapshot and the Siri answer for today (IOS-092). Blocking.
    func widget() throws -> TodayWidget {
        try day(clock.stopped).day.widget()
    }

    /// Today of the app's open database (demo or real) in the display units. Throws when there is none.
    static func app() throws -> TodayLoader {
        guard let holder = AppServices.holder else { throw NoDatabase() }
        return TodayLoader(
            store: holder.current, preferences: SyncPreferences(), clock: AppServices.clock,
            imperial: UnitsSetting().units == .imperial, checkIns: .app)
    }

    /// The database cannot be opened.
    struct NoDatabase: Error {}

    /// The widget's snapshot while the database cannot be read, never with a session. The kept check-in is a file of
    /// its own: a stop, or an answer that cannot be read, gives the engine's stop, without a reason. Without one the
    /// runner is only told to open Stride, so that a stop always means one.
    static func unreadWidget(
        _ checkIns: CheckInStore, mode: StoreMode, clock: StrideClock, engine: StrideEngine = .shared
    ) throws -> TodayWidget {
        let clock = clock.stopped
        guard checkIns.summary(mode, clock: clock).stopped else {
            return TodayWidget(
                date: clock.today, kind: TodaySnapshot.Kind.unread.rawValue, sessions: [], planned: [], note: nil,
                week: TodayWidgetWeek(weekNumber: nil, doneText: "", plannedText: nil, fraction: nil),
                answer: WidgetText.noAnswer)
        }
        // Without the wellness days and loads the engine stops the day.
        let request = DayRequest(
            stateJson: nil, rows: PlanAdaptRows(), today: clock.today, now: clock.nowLocalISO,
            zone: clock.zone.identifier)
        return try engine.day(request, plan: nil, kept: KeptCheckIns(stored: nil), units: .metric).widget()
    }

    /// The engine's day at the stopped `clock`, with the week's streams added.
    func day(_ clock: StrideClock) throws -> (day: EngineDay, planUnreadable: Bool) {
        let saved = try store.savedPlan()
        let plan = saved.flatMap { try? TrainingPlan(json: $0.planJson) }
        let planUnreadable = saved != nil && plan == nil
        var rows = try PlanAdaptLoader.rows(store, planId: saved?.planId, preferences: preferences)
        if store.mode == .demo {
            // The runner's own race is not the demo runner's.
            rows.profile.raceGoal = nil
        }
        if planUnreadable {
            // It may hold days a pain answer eased or stopped, so nothing may be suggested in its place: without these
            // rows the engine stops the day.
            rows.recovery = nil
        }
        let request = DayRequest(
            stateJson: saved?.stateJson, rows: rows, today: clock.today, now: clock.nowLocalISO,
            // The gentle days after a race follow what the runner said of it.
            zone: clock.zone.identifier, racePlan: try store.racePlanInputs(of: plan, engine: engine),
            stillToDoFor: preferences.stillToDoFor)
        // With or without a plan: the check-in is the runner's, not the plan's.
        let kept = checkIns?.kept(store.mode) ?? KeptCheckIns(stored: nil)
        let day = engine.day(
            request, plan: plan, kept: kept, log: checkIns?.days(store.mode),
            units: imperial ? .imperial : .metric)
        for id in day.streamIds {
            if let streams = try store.streams(of: id) {
                day.addStreams(streams)
            }
        }
        // A run of today is not held against a day that was eased, once today is over (#1311).
        checkIns?.noteDay(store.mode, under: kept) { day.noted($0) }
        return (day, planUnreadable)
    }

    /// The page with no data at all: the first start.
    static func empty(clock: StrideClock, engine: StrideEngine = .shared) -> TodayPage {
        let clock = clock.stopped
        var rows = PlanAdaptRows()
        rows.recovery = []
        rows.loads = []
        let request = DayRequest(
            stateJson: nil, rows: rows, today: clock.today, now: clock.nowLocalISO, zone: clock.zone.identifier)
        return TodayPage(
            report: engine.day(request, plan: nil, kept: KeptCheckIns(stored: nil), units: .metric).report)
    }
}

extension TodayLoader {
    /// Today of the plan's `store`, with its clock, units, profile and check-ins.
    init(_ store: StrideStore, context: PlanContext, engine: StrideEngine = .shared) {
        self.init(
            store: store, preferences: context.preferences, clock: context.clock,
            imperial: context.units() == .imperial, engine: engine, checkIns: context.checkIns)
    }
}

extension StrideClock {
    /// This clock stopped now, so that a day and an instant read from it always agree, also around midnight.
    var stopped: StrideClock { .pinned(at: now, zone: TimeZone(identifier: zone.identifier) ?? zone) }
}
