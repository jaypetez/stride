import Foundation
import GRDB
import StrideEngine

/// The adaptive plan's state for the screen (Android `PlanAdaptationState`): what the loop changed and why, what
/// waits, whether undo and "Re-plan now" are possible.
struct PlanAdaptSnapshot: Sendable, Equatable {
    let banner: PlanAdaptBanner
    /// A previous revision is kept, and undo can restore it: not once a day of the change was run (#1330).
    let canUndo: Bool
    /// The plan is a Daniels plan: "Re-plan now" can rebuild it.
    let canReplan: Bool
}

/// What "Re-plan now" did (Android `ManualReplanResult`).
enum PlanReplanResult: Sendable, Equatable {
    /// A new revision was saved; `from` is the day it was re-planned from.
    case replanned(from: String?)
    /// Nothing changed; the message says why.
    case refused(message: String)
}

/// What an undo did (Android `UndoResult`).
enum PlanUndoResult: Sendable, Equatable {
    /// The previous revision is back; the message also says when longer long runs did not come back.
    case restored(message: String)
    /// The change keeps the runner within limits that still hold; the message says why.
    case stays(message: String)
    /// There was nothing to undo.
    case nothing
}

/// The adaptive plan's reads and writes (IOS-047; Android `PlanAdaptation` and `PlanProgressRepository.mark`). Every
/// decision is the engine's (core:shared `PlanAdapt`, through ``StrideEngine/adaptPlan(_:request:)`` and its
/// siblings): Swift loads the rows, passes them in, and stores the plan and the state it gets back (ADR 0012).
///
/// - The loop runs after every sync and on the first open of a new day: a VDOT raise or a break the runner is back
///   from re-plans the rest of the plan, at most once a day; demo data is never changed by it.
/// - "Re-plan now" and undo are the runner's own: they are saved in demo mode too, as a new plan is.
/// - A mark (done, skipped, unlink) is stored as an override that beats the matcher at every later sync.
/// - The illness check-in never changes the saved plan: its answer is the runner's, kept in ``CheckInStore``, and every
///   decision here keeps to the hold it puts on the plan. The pain check-in changes it only when the runner says so.
enum PlanAdaptLoader {
    /// The loop's request for the saved plan as of the clock: every row it reads.
    static func request(
        _ store: StrideStore, record: SavedPlanRecord, preferences: SyncPreferences, clock: StrideClock,
        checkIns: CheckInStore? = nil
    ) throws -> PlanAdaptRequest {
        let rows = try rows(store, planId: record.planId, preferences: preferences)
        return PlanAdaptRequest(
            stateJson: record.stateJson, rows: rows, today: clock.today, now: clock.nowLocalISO,
            zone: clock.zone.identifier, kept: checkIns?.kept(store.mode) ?? KeptCheckIns(stored: nil))
    }

    /// Every row the day is worked out from, for the plan and for Today; without a plan there is no progress.
    static func rows(
        _ store: StrideStore, planId: String?, preferences: SyncPreferences
    ) throws -> PlanAdaptRows {
        var rows = PlanAdaptRows()
        rows.activities = try store.activitiesChronological().map(RecordedActivity.init)
        rows.profile = preferences.profile
        if let planId {
            let progress = try store.planProgress(planId: planId)
            rows.entries = progress.entries
            rows.overrides = progress.overrides
        }
        rows.raceOverrides = try store.raceVerdicts()
        rows.races = try store.read { db in try RaceResultRecord.fetchAll(db) }.map { RaceResultRow($0) }
        rows.wellness = try store.read { db in try DailyWellnessRecord.order(Column("date")).fetchAll(db) }
            .compactMap { day in day.restingHr.map { AdaptWellnessRow(date: day.date, restingHr: $0) } }
        rows.dailyLoads = try store.read { db in try DailyLoadRecord.order(Column("date")).fetchAll(db) }
            .map { day in AdaptLoadRow(date: day.date, load: day.load, ctl: day.ctl, atl: day.atl, tsb: day.tsb) }
        rows.recovery = try store.wellnessDays()
        rows.selfReports = try store.selfReports().map { SelfReport($0) }
        rows.vdotInputs = try store.vdotInputs()
        rows.loads = try store.read { db in try ActivityMetricsRecord.fetchAll(db) }
            .map { AdaptActivityLoad(activityId: $0.activityId, load: $0.load, method: $0.loadMethod) }
        return rows
    }

    /// The banner's facts for the saved plan.
    static func snapshot(
        _ store: StrideStore, record: SavedPlanRecord, plan: TrainingPlan, progress: PlanProgress,
        engine: StrideEngine = .shared
    ) throws -> PlanAdaptSnapshot {
        var canUndo = false
        if let previous = try store.previousPlan() {
            // One that cannot be read is still offered: the undo then says that it failed.
            let before = try? TrainingPlan(json: previous.planJson)
            canUndo =
                before.map {
                    engine.mayUndo(plan, state: record.stateJson, previous: $0, progress: progress)
                } ?? true
        }
        return PlanAdaptSnapshot(
            banner: try engine.adaptBanner(stateJson: record.stateJson), canUndo: canUndo,
            canReplan: plan.methodology == "daniels")
    }

    /// Runs the loop as of the clock and saves what it decided (never in demo data). Nil without a plan.
    @discardableResult
    static func adapt(
        _ store: StrideStore, preferences: SyncPreferences, clock: StrideClock, engine: StrideEngine = .shared,
        checkIns: CheckInStore? = nil
    ) throws -> PlanAdaptDecision? {
        guard let record = try store.savedPlan() else { return nil }
        let plan = try TrainingPlan(json: record.planJson)
        let request = try request(
            store, record: record, preferences: preferences, clock: clock, checkIns: checkIns)
        let decision = try engine.adaptPlan(plan, request: request)
        guard store.mode == .real else { return decision }
        if let next = decision.plan {
            checkIns?.keepPastDays(store, clock: clock)
            try store.savePlan(id: next.id, json: next.json, state: decision.stateJson, keepingPrevious: true)
            try refreshProgress(store, preferences: preferences, clock: clock)
        } else if decision.logChanged {
            try store.savePlanState(decision.stateJson)
        }
        return decision
    }

    /// Runs the loop when it has not run yet today (the first open of a new day). Nil when it did not run.
    @discardableResult
    static func adaptIfNewDay(
        _ store: StrideStore, preferences: SyncPreferences, clock: StrideClock, engine: StrideEngine = .shared,
        checkIns: CheckInStore? = nil
    ) throws -> PlanAdaptDecision? {
        guard store.mode == .real, let record = try store.savedPlan() else { return nil }
        guard try engine.adaptBanner(stateJson: record.stateJson).checkedOn != clock.today else { return nil }
        return try adapt(store, preferences: preferences, clock: clock, engine: engine, checkIns: checkIns)
    }

    /// "Re-plan now": rebuilds the rest of the plan as of today and saves it, keeping the previous revision for
    /// one undo.
    static func replanNow(
        _ store: StrideStore, preferences: SyncPreferences, clock: StrideClock, engine: StrideEngine = .shared,
        checkIns: CheckInStore? = nil
    ) throws -> PlanReplanResult {
        guard let record = try store.savedPlan() else { return .refused(message: PlanAdaptText.replanFailed) }
        let plan = try TrainingPlan(json: record.planJson)
        let request = try request(
            store, record: record, preferences: preferences, clock: clock, checkIns: checkIns)
        switch try engine.replanNow(plan, request: request, reason: nil) {
        case .replanned(let next, let state, _):
            checkIns?.keepPastDays(store, clock: clock)
            try store.savePlan(id: next.id, json: next.json, state: state, keepingPrevious: true)
            try refreshProgress(store, preferences: preferences, clock: clock)
            return .replanned(from: next.replannedFrom)
        case .refused(let code):
            return .refused(message: PlanAdaptText.replanRefused(code))
        case .legacy:
            return .refused(message: PlanAdaptText.replanLegacy)
        case .paused:
            return .refused(message: PlanAdaptText.replanPaused)
        }
    }

    /// Restores the previous revision (one level) and re-matches progress. Nothing when there is nothing to undo, and
    /// when `change` is given and the plan changed again since. While a check-in stops training the plan stays, and the
    /// message says so.
    static func undo(
        _ store: StrideStore, preferences: SyncPreferences, clock: StrideClock, engine: StrideEngine = .shared,
        checkIns: CheckInStore? = nil, change: SavedPlanChange? = nil
    ) throws -> PlanUndoResult {
        guard let record = try store.savedPlan() else { return .nothing }
        if let change, change != SavedPlanChange(record) { return .nothing }
        let request = try request(
            store, record: record, preferences: preferences, clock: clock, checkIns: checkIns)
        guard let previous = try store.previousPlan() else { return .nothing }
        let plan = try? TrainingPlan(json: record.planJson)
        if let checkIns {
            let kept = checkIns.kept(store.mode)
            // Days stopped for pain in the plan count too, unless the plan cannot be read: undo may mend that.
            let stopped =
                plan.map { engine.checkInDay(kept, plan: $0, request: request, units: .metric).summary.stopped }
                ?? engine.checkInSummary(kept, today: clock.today).stopped
            guard !stopped else { return .stays(message: PlanAdaptText.undoStays(engine.trainingPaused)) }
        }
        let before = try TrainingPlan(json: previous.planJson)
        let undo = try engine.undo(
            plan ?? before, request: request, previous: before, previousState: previous.stateJson)
        switch undo {
        case .stays(let reasons) where reasons.isEmpty:
            return .nothing
        case .stays(let reasons):
            return .stays(message: PlanAdaptText.undoStays(reasons.joined(separator: " ")))
        case .restored(let plan, let state, let reasons, let daysHeld):
            checkIns?.keepPastDays(store, clock: clock)
            // Unchanged, it comes back exactly as it was stored.
            let restored = try store.restorePreviousPlan(
                undoing: change, json: plan.json == before.json ? nil : plan.json, state: state)
            guard restored != nil else { return .nothing }
            try refreshProgress(store, preferences: preferences, clock: clock)
            return .restored(message: PlanAdaptText.undone(less: reasons.first, daysHeld: daysHeld))
        }
    }

    /// Marks session `key` done, skipped or unlinked; the override beats the matcher at every later sync.
    static func mark(
        _ key: String, action: PlanMarkAction, store: StrideStore, preferences: SyncPreferences, clock: StrideClock
    ) throws {
        guard let record = try store.savedPlan() else { return }
        let extra = ProgressOverrideRow(
            planId: record.planId, sessionKey: key, action: action.rawValue, setAt: clock.nowISO)
        try refreshProgress(store, preferences: preferences, clock: clock, extra: extra)
    }

    /// The illness check-in: today's plan after `symptom`, read-only, under the hold of the answer kept in `checkIns`.
    /// Without a plan, or when it cannot be worked out while training is stopped, the message alone.
    static func checkIn(
        _ symptom: CheckInSymptom, store: StrideStore, preferences: SyncPreferences, clock: StrideClock,
        engine: StrideEngine = .shared, checkIns: CheckInStore? = nil
    ) throws -> CheckInResult {
        let kept = checkIns?.kept(store.mode) ?? KeptCheckIns(stored: nil)
        do {
            if let record = try store.savedPlan() {
                let plan = try TrainingPlan(json: record.planJson)
                let request = try request(
                    store, record: record, preferences: preferences, clock: clock, checkIns: checkIns)
                return try engine.checkIn(plan, request: request, symptom: symptom)
            }
        } catch {
            guard engine.checkInSummary(kept, today: clock.today).stopped else { throw error }
        }
        return try engine.checkInWithoutPlan(kept, today: clock.today)
    }

    static func refreshProgress(
        _ store: StrideStore, preferences: SyncPreferences, clock: StrideClock, extra: ProgressOverrideRow? = nil
    ) throws {
        try PlanProgressRefresher(store: store, preferences: preferences, clock: clock).refresh(extra: extra)
    }
}

/// A runner's mark on a session (Android `PlanProgressAction`): stored as the override's action.
enum PlanMarkAction: String, CaseIterable, Sendable {
    case done
    case skipped
    case unlink
}

/// The loop sync runs after plan progress (PLAN-063): ``PlanAdaptLoader/adapt(_:preferences:clock:engine:)``.
struct PlanAdaptationRunner: PlanAdapting {
    let preferences: SyncPreferences
    let clock: StrideClock
    /// Where the check-in answer is kept; nil ignores it.
    var checkIns: CheckInStore?

    func afterSync(store: StrideStore) throws {
        // Also when the plan could not be worked out: the runs are in all the same.
        defer {
            checkIns?.changeDays(store.mode) { StrideEngine.shared.planDaysSynced($0, today: clock.today) }
        }
        if store.mode == .real {
            try? checkIns?.forgetOldPlanDays(clock: clock) { try store.planDayInput(clock) }
        }
        try PlanAdaptLoader.adapt(store, preferences: preferences, clock: clock, checkIns: checkIns)
    }
}

extension SelfReport {
    init(_ record: SelfReportRecord) {
        self.init(date: record.date, energy: record.energy, soreness: record.soreness, stress: record.stress)
    }
}

extension RaceResultRow {
    /// A stored row, copied field by field.
    init(_ record: RaceResultRecord) {
        self.init(
            activityId: record.activityId, date: record.date, startDate: record.startDate,
            startEpochSec: record.startEpochSec, name: record.name, sport: record.sport, distanceM: record.distanceM,
            movingTimeSec: record.movingTimeSec, elapsedTimeSec: record.elapsedTimeSec, vdot: record.vdot,
            score: record.score, isRace: record.isRace, reasons: record.reasons, detectedAt: record.detectedAt)
    }
}
