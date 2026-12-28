import Foundation
import StrideEngine

/// Everything a new plan is made from besides the form: the history, the kept check-ins and the plan before.
private struct PlanFormHistory {
    var build: PlanBuildContext
    var kept = KeptCheckIns(stored: nil)
    /// The days of the plans so far: longer long runs wait for the last break in them.
    var log = PlanDayLog(stored: nil)
    var before: TrainingPlan?
    /// The plan deleted a moment ago, when there is none to replace.
    var deleted: TrainingPlan?
    /// The stored state and the progress of either.
    var state: String?
    var progress: PlanProgress?
    /// The stored rows a goal time is judged by; nil without a database.
    var rows: PlanAdaptRows?
}

/// What the plan builder reads and saves (IOS-128). What it shows before a plan is made and the plan that is saved come
/// from the same rows and the same engine steps.
extension PlanLoader {
    private static func gather(_ context: PlanContext, engine: StrideEngine) throws -> PlanFormHistory {
        let today = context.clock.today
        let zone = context.clock.zone.identifier
        let identity = engine.newPlanIdentity(
            epochSec: Int64(context.clock.now.timeIntervalSince1970), zone: zone)
        var history = PlanFormHistory(
            build: PlanBuildContext(today: today, createdAt: identity.createdAt, planId: identity.planId))
        guard let store = context.store() else { return history }
        history.build.activities = try activityRows(store)
        history.build.guardrail = try guardrailSeed(store, today: today)
        // A time trial sets the paces of a new plan too.
        let rows = try PlanAdaptLoader.rows(store, planId: nil, preferences: context.preferences)
        history.build.currentVdot = try engine.planVdot(rows, today: today, zone: zone)
        history.rows = rows
        let past = context.checkIns.past(store.mode, clock: context.clock)
        history.kept = past.kept
        history.log = past.log
        if let old = try store.savedPlan() {
            history.before = try TrainingPlan(json: old.planJson)
            history.state = old.stateJson
            history.progress = try engine.planProgress(
                planId: old.planId, rows: store.planProgress(planId: old.planId))
        } else if let old = try store.deletedPlan(), let plan = try? TrainingPlan(json: old.planJson) {
            // A plan deleted a moment ago eases no day of the new one: only longer long runs wait for it (as on
            // Android). One that cannot be read never blocks a new one.
            history.deleted = plan
            history.state = old.stateJson
            history.progress = try engine.planProgress(planId: old.planId, rows: store.deletedProgress())
        }
        return history
    }

    /// What ``create(_:context:engine:)`` would make of `request` now; nil while a check-in stops training. Nothing is
    /// saved.
    static func preview(
        _ request: PlanFormRequest, context: PlanContext, engine: StrideEngine = .shared
    ) throws -> PlanFormPreview? {
        let history = try gather(context, engine: engine)
        return try engine.planFormPreview(
            request, context: history.build, kept: history.kept, replacing: history.before, state: history.state,
            progress: history.progress, deleted: history.deleted, log: history.log,
            rows: request.goalTimeSec == nil ? nil : history.rows,
            zone: context.clock.zone.identifier, units: context.units())
    }

    /// Builds the form's plan from the stored history and, when it passes the guardrails, saves it as the current
    /// plan (dropping any previous revision and other plans' progress, as Android does). Never while a check-in stops
    /// training.
    static func create(
        _ request: PlanFormRequest, context: PlanContext, engine: StrideEngine = .shared
    ) throws -> PlanCreation {
        if context.checkIns.summary(context.storeMode, clock: context.clock).stopped { return .stopped }
        let history = try gather(context, engine: engine)
        switch try engine.buildFormPlan(
            request, context: history.build, kept: history.kept, replacing: history.before, state: history.state,
            progress: history.progress, deleted: history.deleted, log: history.log)
        {
        case .built(let plan, _, let repairs, let state, let isChanged):
            guard let store = context.store() else {
                return .notSaved(reasons: [PlanBuilderText.nowhereToSave])
            }
            context.checkIns.keepPastDays(store, clock: context.clock)
            try store.savePlan(
                id: plan.id, json: plan.json, state: state, keepingPrevious: false,
                // The runner's own race is not the demo runner's.
                profile: store.mode == .demo ? nil : context.preferences.profile)
            return .created(
                repairs: repairs.map(\.message),
                hasLongerLongRuns: plan.weeks.contains { $0.extraLongRun == true }, isChanged: isChanged)
        case .invalid(let message):
            return .invalid(message: message)
        case .failed(let message):
            return .notSaved(reasons: message.split(separator: "\n").map(String.init))
        }
    }
}
