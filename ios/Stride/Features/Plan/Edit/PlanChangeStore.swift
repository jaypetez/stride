import Foundation
import StrideEngine

/// One saved change to the plan: undo takes back this one and no later one.
struct SavedPlanChange: Equatable, Sendable {
    let planId: String
    let revision: Int

    init(_ plan: TrainingPlan) {
        planId = plan.id
        revision = plan.revision ?? 1
    }

    /// Nil when the saved plan cannot be read.
    init?(_ record: SavedPlanRecord) {
        guard let plan = try? TrainingPlan(json: record.planJson) else { return nil }
        self.init(plan)
    }
}

/// A change shown and not saved: what was asked, what it would do, and what it means for runs moved before.
struct PlanChangeShown: Sendable {
    let request: PlanEditRequest
    let draft: PlanEditDraft
    let movedNote: MovedNote?

    var preview: PlanEditPreview { draft.preview }
}

/// What looking at a change led to.
enum PlanChangePreviewed: Sendable {
    case shown(PlanChangeShown)
    /// A check-in has stopped training: nothing can be changed.
    case paused
    case failed
}

/// What confirming a change led to.
enum PlanChangeSaved: Sendable {
    case saved(SavedPlanChange)
    /// Nothing was saved: the plan or the check-ins are not those of the preview any more.
    case planChanged
    case paused
    case failed
}

/// The runner's own changes to the saved plan (IOS-126; Android `PlanEditing`): preview, save, undo. The rules are the
/// engine's; this hands it the rows and stores what it gives back. Blocking: call it off the main actor.
struct PlanChangeStore: Sendable {
    let context: PlanContext
    var engine: StrideEngine = .shared

    /// Works out what `ask` makes of the plan as it is now. Nothing is saved.
    func preview(_ ask: (TrainingPlan) throws -> PlanEditRequest) -> PlanChangePreviewed {
        guard let store = context.store() else { return .failed }
        do {
            let clock = context.clock.stopped
            guard let record = try store.savedPlan() else { return .failed }
            let plan = try TrainingPlan(json: record.planJson)
            let change = try ask(plan)
            let request = try PlanAdaptLoader.request(
                store, record: record, preferences: context.preferences, clock: clock, checkIns: context.checkIns)
            guard
                let draft = try engine.planEditPreview(
                    change, plan: plan, kept: context.checkIns.kept(store.mode), request: request,
                    units: context.units())
            else { return .paused }
            let day = try TodayLoader(store, context: context, engine: engine).day(clock).day
            let hasMoved = day.planPage()?.changes.movedDays.isEmpty == false
            return .shown(
                PlanChangeShown(
                    request: change, draft: draft,
                    movedNote: try engine.movedNote(change, canApply: draft.preview.canApply, hasMoved: hasMoved)))
        } catch {
            return isStopped(store) ? .paused : .failed
        }
    }

    /// Saves exactly what `draft` showed, while the plan and the check-ins are still those it was worked out with. The
    /// plan it replaces is kept for one undo.
    func save(_ draft: PlanEditDraft) -> PlanChangeSaved {
        guard let store = context.store() else { return .failed }
        do {
            let clock = context.clock.stopped
            guard let record = try store.savedPlan() else { return .failed }
            let saved = KeptPlan(plan: try TrainingPlan(json: record.planJson), stateJson: record.stateJson)
            let outcome = try engine.planEditConfirmed(
                draft, saved: saved, kept: context.checkIns.kept(store.mode), today: clock.today,
                zone: clock.zone.identifier)
            switch outcome {
            case .planChanged: return .planChanged
            case .nothingToSave: return isStopped(store) ? .paused : .failed
            case .save(let next):
                guard
                    try store.savePlan(
                        id: next.plan.id, json: next.plan.json, state: next.stateJson, replacing: record)
                else { return .planChanged }
                // It is saved: what was run is matched again at the next sync when it cannot be now.
                try? PlanAdaptLoader.refreshProgress(store, preferences: context.preferences, clock: clock)
                return .saved(SavedPlanChange(next.plan))
            }
        } catch {
            return isStopped(store) ? .paused : .failed
        }
    }

    /// Brings the plan before `change` back, as far as today's limits allow; nothing when the plan changed again since,
    /// and while training is stopped.
    func undo(_ change: SavedPlanChange) -> PlanUndoResult {
        guard let store = context.store() else { return .nothing }
        return
            (try? PlanAdaptLoader.undo(
                store, preferences: context.preferences, clock: context.clock.stopped, engine: engine,
                checkIns: context.checkIns, change: change)) ?? .nothing
    }

    private func isStopped(_ store: StrideStore) -> Bool {
        context.checkIns.summary(store.mode, clock: context.clock).stopped
    }
}
