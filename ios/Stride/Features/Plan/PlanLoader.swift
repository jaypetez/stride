import Foundation
import GRDB
import StrideEngine
import SwiftUI

/// Where the plan screen reads from and writes to (IOS-046): the open database, the clock and the display units, and
/// the runner's profile the adaptive plan reads (IOS-047). Previews and tests pass their own; the app reads
/// ``AppServices`` and `UserDefaults`.
struct PlanContext: Sendable {
    var store: @Sendable () -> StrideStore?
    var clock: StrideClock
    var units: @Sendable () -> Units
    var preferences = SyncPreferences()
    /// Where the check-in's answers are kept.
    var checkIns = CheckInStore()
    /// Takes back this morning's notification when an answer holds or stops today.
    var notifier: any MorningNotifying = SystemMorningNotifier()

    static let live = PlanContext(
        store: { AppServices.holder?.current }, clock: AppServices.clock, units: { UnitsSetting().units },
        checkIns: .app)

    /// What a load that starts now reads under.
    func revision() -> LoadRevision {
        let store = store()
        return LoadRevision(
            store: store, writes: store?.writes ?? 0, day: clock.today, zone: clock.zone.identifier,
            profile: preferences.profile, units: units(), checkInWrites: checkIns.writes)
    }

    /// No database, metric, and a clock stopped on Thursday 10 December 2026 (UTC): previews and snapshots of the
    /// form look the same every day.
    static let preview = PlanContext(
        store: { nil }, clock: .pinned(at: Date(timeIntervalSince1970: 1_796_904_000), zone: .gmt), units: { .metric })
}

extension EnvironmentValues {
    @Entry var planContext: PlanContext = .live
}

/// What the plan screen shows once it has read the store: the form's dates and limits and the recent running a
/// new plan starts from, and the saved plan's view when there is one.
struct PlanSnapshot: Sendable, Equatable {
    let today: String
    let units: Units
    let defaults: PlanFormDefaults
    let seed: PlanSeed?
    let saved: SavedPlan?
    /// What the kept check-ins mean today, with a plan or without.
    var checkIn: CheckInSummary?
    /// The last illness answer can still be taken back.
    var canTakeBack = false
    /// The plan deleted last can still be brought back.
    var canRestore = false
    /// The time trials the runner logged, the latest first; none while a check-in stops training.
    var trials: [LoggedTimeTrial] = []

    /// A check-in stopped training: nothing of a plan is shown, sent or changed.
    var isStopped: Bool { checkIn?.stopped == true }
}

/// A time trial and its distance and time as text.
struct LoggedTimeTrial: Sendable, Equatable, Identifiable {
    let trial: TimeTrial
    let text: TimeTrialText

    var id: String { trial.id }
}

/// The saved plan and its view as of today, with each session's status from the stored progress, and the adaptive
/// plan's banner (IOS-047).
struct SavedPlan: Sendable, Equatable {
    let planId: String
    /// The plan's revision (1 for a plan never re-planned): a re-plan or an undo keeps the id and changes it.
    let revision: Int
    let view: PlanView
    /// The This week view; nil while a check-in stops training.
    let page: PlanPage?
    /// The Season view; nil as ``page``.
    let season: PlanSeason?
    /// The training paces; nil as ``page``, and for a plan that goes by effort.
    let paces: PlanPaces?
    /// The runner's own score today and what it was measured by; nil as ``page``, or when nothing is known.
    let fitness: FitnessScore?
    let adapt: PlanAdaptSnapshot
    /// What the kept check-ins mean today; ``view`` already shows the plan as they leave it.
    var checkIn: CheckInSummary?
    /// The last illness answer can still be taken back.
    var canTakeBack = false
}

/// What "Create plan" did (Android `PlanResult`).
enum PlanCreation: Sendable, Equatable {
    /// Saved; `repairs` are the fixes the guardrails made.
    case created(repairs: [String])
    /// The request is unusable: the message says why.
    case invalid(message: String)
    /// No plan passed the guardrails; nothing was saved.
    case notSaved(message: String)
}

/// Reads and writes the plan (Android `PlanRepository` and `generatePlan`). The engine builds, validates and
/// views the plan; Swift only loads rows, stores the engine's JSON and passes text through (ADR 0012).
enum PlanLoader {
    /// The screen's data as of the context's today.
    static func load(context: PlanContext, engine: StrideEngine = .shared) throws -> PlanSnapshot {
        let today = context.clock.today
        let units = context.units()
        let defaults = try engine.planFormDefaults(today: today)
        guard let store = context.store() else {
            return PlanSnapshot(today: today, units: units, defaults: defaults, seed: nil, saved: nil)
        }
        let rows = try activityRows(store)
        let seed = try engine.fitnessSeed(rows, today: today)
        var saved: SavedPlan?
        let record = try store.savedPlan()
        let loader = TodayLoader(store, context: context, engine: engine)
        // A plan is only shown as today leaves it. The form needs no more of the day than the kept answers.
        let day = record == nil ? try? loader.day() : try loader.day()
        let checkIn = day?.report.checkIn ?? context.checkIns.summary(store.mode, clock: context.clock)
        let canTakeBack = context.checkIns.canTakeBack(store.mode, clock: context.clock)
        if let record, let day {
            let plan = try TrainingPlan(json: record.planJson)
            let progress = try engine.planProgress(planId: record.planId, rows: try store.planProgress(planId: plan.id))
            // The saved plan stays as it is; the days a check-in holds are only shown rested or eased.
            let page = day.planPage()
            guard let shown = day.plan, page != nil || checkIn.stopped else { throw PlanNotShown() }
            saved = SavedPlan(
                planId: record.planId,
                revision: plan.revision ?? 1,
                view: try engine.planView(shown, today: today, units: units, progress: progress),
                page: page,
                season: day.planSeason(),
                paces: day.planPaces(),
                fitness: day.fitnessScore(),
                adapt: try PlanAdaptLoader.snapshot(
                    store, record: record, plan: plan, progress: progress, engine: engine),
                checkIn: checkIn,
                canTakeBack: canTakeBack)
        }
        return PlanSnapshot(
            today: today, units: units, defaults: defaults, seed: seed, saved: saved, checkIn: checkIn,
            canTakeBack: canTakeBack, canRestore: try store.deletedPlan() != nil,
            trials: checkIn.stopped ? [] : try trials(store, units: units, engine: engine))
    }

    private static func trials(
        _ store: StrideStore, units: Units, engine: StrideEngine
    ) throws -> [LoggedTimeTrial] {
        try store.timeTrials().reversed().map(TimeTrial.init).map {
            LoggedTimeTrial(trial: $0, text: try engine.text(of: $0, units: units))
        }
    }

    /// The plan could not be worked out for today, so nothing of it is shown.
    struct PlanNotShown: Error {}

    /// Builds the form's plan from the stored history and, when it passes the guardrails, saves it as the current
    /// plan (dropping any previous revision and other plans' progress, as Android does).
    static func create(
        _ request: PlanFormRequest, context: PlanContext, engine: StrideEngine = .shared
    ) throws -> PlanCreation {
        let today = context.clock.today
        let identity = engine.newPlanIdentity(
            epochSec: Int64(context.clock.now.timeIntervalSince1970), zone: context.clock.zone.identifier)
        var build = PlanBuildContext(today: today, createdAt: identity.createdAt, planId: identity.planId)
        let store = context.store()
        var kept = KeptCheckIns(stored: nil)
        var before: TrainingPlan?
        var state: String?
        var progress: PlanProgress?
        if let store {
            build.activities = try activityRows(store)
            build.guardrail = try guardrailSeed(store, today: today)
            // A time trial sets the paces of a new plan too.
            let rows = try PlanAdaptLoader.rows(store, planId: nil, preferences: context.preferences)
            build.currentVdot = try engine.planVdot(rows, today: today, zone: context.clock.zone.identifier)
            kept = context.checkIns.kept(store.mode)
            if let old = try store.savedPlan() {
                before = try TrainingPlan(json: old.planJson)
                state = old.stateJson
                progress = try engine.planProgress(planId: old.planId, rows: store.planProgress(planId: old.planId))
            } else if let old = try store.deletedPlan(), let plan = try? TrainingPlan(json: old.planJson) {
                // A plan deleted a moment ago still says how much its held days had on them, and what longer long
                // runs wait for. One that cannot be read never blocks a new one.
                before = plan
                state = old.stateJson
                progress = try engine.planProgress(planId: old.planId, rows: store.deletedProgress())
            }
        }
        switch try engine.buildFormPlan(
            request, context: build, kept: kept, replacing: before, state: state, progress: progress)
        {
        case .built(let plan, _, let repairs, let state):
            guard let store else {
                return .notSaved(message: PlanText.nowhereToSave)
            }
            context.checkIns.keepPastDays(store, clock: context.clock)
            try store.savePlan(id: plan.id, json: plan.json, state: state, keepingPrevious: false)
            return .created(repairs: repairs.map(\.message))
        case .invalid(let message):
            return .invalid(message: message)
        case .failed(let message):
            return .notSaved(message: message)
        }
    }

    /// Deletes the plan; it can be brought back until another one is made.
    static func delete(context: PlanContext) throws {
        guard let store = context.store() else { return }
        context.checkIns.keepPastDays(store, clock: context.clock)
        try store.deletePlanForUndo()
    }

    /// Brings the deleted plan back and matches the runs since. False when there is none to bring back. No longer long
    /// run comes back too soon after a break, an illness or pain (#1219).
    static func restore(context: PlanContext, engine: StrideEngine = .shared) throws -> Bool {
        guard let store = context.store(), let deleted = try store.deletedPlan() else { return false }
        var rows = try PlanAdaptLoader.rows(store, planId: nil, preferences: context.preferences)
        let progress = try store.deletedProgress()
        rows.entries = progress.entries
        rows.overrides = progress.overrides
        let request = PlanAdaptRequest(
            stateJson: deleted.stateJson, rows: rows, today: context.clock.today, now: context.clock.nowLocalISO,
            zone: context.clock.zone.identifier, kept: context.checkIns.kept(store.mode))
        let plan = try TrainingPlan(json: deleted.planJson)
        let back = try engine.broughtBack(plan, request: request)
        guard try store.restoreDeletedPlan(json: back?.plan.json, state: back?.stateJson) else { return false }
        context.checkIns.changeDays(store.mode) {
            try engine.planDaysRestored($0, plan: back?.plan ?? plan, today: context.clock.today)
        }
        try PlanAdaptLoader.refreshProgress(store, preferences: context.preferences, clock: context.clock)
        return true
    }

    /// Every stored activity as the builder reads it: its local day, sport, distance and times.
    static func activityRows(_ store: StrideStore) throws -> [PlanActivityRow] {
        try store.read { db in
            try ActivityRecord.order(Column("start_epoch_sec")).fetchAll(db).map { record in
                PlanActivityRow(
                    id: String(record.id), localDate: record.localDate, sport: record.sport,
                    distanceM: record.distanceM, durationSec: record.durationSec,
                    movingTimeSec: record.movingTimeSec, race: record.isRaceFlagged ? true : nil)
            }
        }
    }

    /// Today's fitness and fatigue as the recompute stored them (Android `PlanRepository.guardrailContext`): the
    /// latest daily-load row on or before today, if any.
    static func guardrailSeed(_ store: StrideStore, today: String) throws -> PlanGuardrailSeed {
        let latest = try store.read { db in
            try DailyLoadRecord.filter(Column("date") <= today).order(Column("date").desc).fetchOne(db)
        }
        return PlanGuardrailSeed(seedCtl: latest?.ctl, seedAtl: latest?.atl)
    }
}
