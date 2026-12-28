import Foundation
import StrideEngine

/// The advice for a pain answer, and the eased plan it offers (Android `PainDraft`).
struct PainDraft: Sendable {
    let report: PainReport
    let advice: PainAdvice
    /// The plan the advice is about; nil without one.
    let record: SavedPlanRecord?
    /// What to save once the runner says so; nil: nothing to save.
    let next: KeptPlan?
}

/// The pain check-in's reads and writes (IOS-121; Android `PlanEditing`). The engine works out the advice and the plan;
/// Swift loads the rows and stores the plan it gets back, only when the runner confirms (ADR 0012).
enum PainCheckInLoader {
    /// The first day of a pain that has been there for `duration`.
    static func since(_ duration: PainDuration, clock: StrideClock) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = clock.zone
        let day = calendar.date(byAdding: .day, value: -duration.daysAgo, to: clock.now) ?? clock.now
        return StoreDates.day(of: day, in: clock.zone)
    }

    /// The advice for `report`, whose answer is kept already. The day's loop runs first, as when the plan is opened:
    /// Today does not run it, and a loop after the draft would make the first "Change my plan" find another plan.
    static func draft(
        _ report: PainReport, store: StrideStore, context: PlanContext, engine: StrideEngine = .shared
    ) throws -> PainDraft {
        _ = try? PlanAdaptLoader.adaptIfNewDay(
            store, preferences: context.preferences, clock: context.clock, engine: engine, checkIns: context.checkIns)
        guard let record = try store.savedPlan() else {
            return PainDraft(
                report: report, advice: try engine.painAdvice(report, today: context.clock.today), record: nil,
                next: nil)
        }
        let eased = try engine.painPlan(
            try TrainingPlan(json: record.planJson), kept: context.checkIns.kept(store.mode),
            request: try request(store, record: record, context: context), report: report, units: context.units())
        return PainDraft(report: report, advice: eased.advice, record: record, next: next(eased))
    }

    /// Saves the eased plan of `draft`, the replaced one kept for one undo; false when the plan is another one by now.
    static func apply(_ draft: PainDraft, store: StrideStore, context: PlanContext) throws -> Bool {
        guard let record = draft.record, let next = draft.next else { return false }
        return try save(next, replacing: record, store: store, context: context)
    }

    /// The same for the kept pain answer, also days after it was given; false when there is nothing to save any more.
    static func applyKept(store: StrideStore, context: PlanContext, engine: StrideEngine = .shared) throws -> Bool {
        guard let record = try store.savedPlan() else { return false }
        let eased = try engine.keptPainPlan(
            try TrainingPlan(json: record.planJson), kept: context.checkIns.kept(store.mode),
            request: try request(store, record: record, context: context), units: context.units())
        guard let next = eased.flatMap(next) else { return false }
        return try save(next, replacing: record, store: store, context: context)
    }

    private static func next(_ eased: PainPlan) -> KeptPlan? {
        eased.plan.map { KeptPlan(plan: $0, stateJson: eased.stateJson) }
    }

    private static func request(
        _ store: StrideStore, record: SavedPlanRecord, context: PlanContext
    ) throws -> PlanAdaptRequest {
        try PlanAdaptLoader.request(
            store, record: record, preferences: context.preferences, clock: context.clock,
            checkIns: context.checkIns)
    }

    private static func save(
        _ next: KeptPlan, replacing record: SavedPlanRecord, store: StrideStore, context: PlanContext
    ) throws -> Bool {
        context.checkIns.keepPastDays(store, clock: context.clock)
        let saved = try store.savePlan(
            id: next.plan.id, json: next.plan.json, state: next.stateJson, replacing: record)
        guard saved else { return false }
        try PlanAdaptLoader.refreshProgress(store, preferences: context.preferences, clock: context.clock)
        return true
    }
}
