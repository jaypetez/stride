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
    /// Where the check-in's answer is kept.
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
}

/// The saved plan and its view as of today, with each session's status from the stored progress, and the adaptive
/// plan's banner (IOS-047).
struct SavedPlan: Sendable, Equatable {
    let planId: String
    /// The plan's revision (1 for a plan never re-planned): a re-plan or an undo keeps the id and changes it.
    let revision: Int
    let view: PlanView
    let adapt: PlanAdaptSnapshot
    /// What the kept check-in means today; ``view`` already shows the plan as it leaves it.
    var checkIn: CheckInState?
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
        if let record = try store.savedPlan() {
            let plan = try TrainingPlan(json: record.planJson)
            let progress = try engine.planProgress(planId: record.planId, rows: try store.planProgress(planId: plan.id))
            // The saved plan stays as it is; the days a check-in holds are only shown rested or eased.
            let shown = try engine.shownPlan(
                plan, progress: progress, checkIn: context.checkIns.text(store.mode), today: today)
            saved = SavedPlan(
                planId: record.planId,
                revision: plan.revision ?? 1,
                view: try engine.planView(shown, today: today, units: units, progress: progress),
                adapt: try PlanAdaptLoader.snapshot(store, record: record, plan: plan, engine: engine),
                checkIn: context.checkIns.state(store.mode, clock: context.clock))
        }
        return PlanSnapshot(today: today, units: units, defaults: defaults, seed: seed, saved: saved)
    }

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
        var deleted: TrainingPlan?
        if let store {
            build.activities = try activityRows(store)
            build.guardrail = try guardrailSeed(store, today: today)
            kept = KeptCheckIns(checkIn: context.checkIns.text(store.mode))
            if let saved = try store.savedPlan() {
                before = try TrainingPlan(json: saved.planJson)
                state = saved.stateJson
                progress = try engine.planProgress(
                    planId: saved.planId, rows: try store.planProgress(planId: saved.planId))
            } else if let left = try store.deletedPlan() {
                deleted = try? TrainingPlan(json: left.planJson)
            }
        }
        switch try engine.buildFormPlan(
            request, context: build, kept: kept, replacing: before, state: state, progress: progress,
            deleted: deleted)
        {
        case .built(let plan, _, let repairs, let state):
            guard let store else {
                return .notSaved(message: PlanText.nowhereToSave)
            }
            try store.savePlan(id: plan.id, json: plan.json, state: state, keepingPrevious: false)
            return .created(repairs: repairs.map(\.message))
        case .invalid(let message):
            return .invalid(message: message)
        case .failed(let message):
            return .notSaved(message: message)
        }
    }

    /// Deletes the plan, its previous revision and its progress. Only its longer long runs are kept (#1219): the next
    /// plan has none beside the last of them. A plan that cannot be read is deleted all the same.
    static func delete(context: PlanContext, engine: StrideEngine = .shared) throws {
        guard let store = context.store() else { return }
        let plan = try store.savedPlan().flatMap { try? TrainingPlan(json: $0.planJson) }
        try store.deletePlan(keeping: plan.flatMap { engine.longerLongRunsOnly($0)?.json })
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
