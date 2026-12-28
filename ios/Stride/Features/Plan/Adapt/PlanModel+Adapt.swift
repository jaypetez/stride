import Foundation
import StrideEngine
import SwiftUI

/// The adaptive plan's actions (IOS-047, Android `PlanViewModel`'s PLAN-064 part): marks, "Re-plan now", undo and the
/// illness check-in. Each runs ``PlanAdaptLoader`` off the main actor, then reads the store again.
extension PlanModel {
    /// The banner's content for the saved plan, with this model's actions.
    func bannerContent(_ saved: SavedPlan) -> PlanAdaptBannerContent {
        PlanAdaptBannerContent(
            snapshot: saved.adapt, checkIn: saved.checkIn, holdActions: holdActions, replanning: replanning,
            message: adaptMessage,
            onReplan: { Task { await self.replanNow() } },
            onUndo: { Task { await self.undo() } },
            onCheckIn: { self.setCheckInOpen(true) })
    }

    /// Marks session `key` done, skipped or unlinked; the mark beats the matcher at every later sync.
    func mark(_ key: String, action: PlanMarkAction) async {
        let context = context
        let marked = await Task.detached { () -> Bool in
            guard let store = context.store() else { return false }
            do {
                try PlanAdaptLoader.mark(
                    key, action: action, store: store, preferences: context.preferences, clock: context.clock)
                return true
            } catch {
                return false
            }
        }.value
        adaptMessage = marked ? nil : PlanAdaptText.markFailed
        await load()
        if !marked { announce(PlanAdaptText.markFailed) }
    }

    /// "Re-plan now": rebuilds the rest of the plan as of today; the previous revision is kept for undo.
    func replanNow() async {
        guard !replanning else { return }
        replanning = true
        let context = context
        let engine = engine
        let result = await Task.detached { () -> PlanReplanResult in
            guard let store = context.store() else { return .refused(message: PlanAdaptText.replanFailed) }
            do {
                return try PlanAdaptLoader.replanNow(
                    store, preferences: context.preferences, clock: context.clock, engine: engine,
                    checkIns: context.checkIns)
            } catch {
                return .refused(message: PlanAdaptText.replanFailed)
            }
        }.value
        replanning = false
        switch result {
        case .replanned(let from):
            adaptMessage = from.map { PlanAdaptText.replannedFrom(PlanDates.day($0)) } ?? PlanAdaptText.replanned
        case .refused(let message):
            adaptMessage = message
        }
        await load()
        if let message = adaptMessage { announce(message) }
    }

    /// Restores the previous plan revision (one level).
    func undo() async {
        guard !replanning else { return }
        replanning = true
        let context = context
        let engine = engine
        let undone = await Task.detached { () -> PlanUndoResult in
            guard let store = context.store() else { return .nothing }
            do {
                return try PlanAdaptLoader.undo(
                    store, preferences: context.preferences, clock: context.clock, engine: engine,
                    checkIns: context.checkIns)
            } catch {
                return .nothing
            }
        }.value
        replanning = false
        switch undone {
        case .restored(let message):
            adaptMessage = message
            await load()
            announce(message)
        case .stays(let message):
            adaptMessage = message
            announce(message)
        case .nothing:
            break
        }
    }

    /// Opens or closes the check-in sheet, which starts with what the kept answer means today.
    func setCheckInOpen(_ open: Bool) {
        checkIn = PlanCheckInState(open: open, hold: open ? keptCheckIn() : nil)
    }

    /// The illness check-in: keeps the answer first, so a stop holds even when the plan cannot be worked out, then
    /// shows what it changes. The saved plan never changes.
    func runCheckIn(_ symptom: CheckInSymptom) async {
        guard !checkIn.running else { return }
        checkIn.running = true
        checkIn.selected = symptom
        checkIn.message = nil
        let context = context
        let engine = engine
        let (saved, result) = await Task.detached { () -> (Bool, CheckInResult?) in
            guard let store = context.store() else { return (true, nil) }
            let saved = (try? context.checkIns.answer(symptom, store.mode, clock: context.clock)) != nil
            let result = try? PlanAdaptLoader.checkIn(
                symptom, store: store, preferences: context.preferences, clock: context.clock, engine: engine,
                checkIns: context.checkIns)
            return (saved, result)
        }.value
        checkIn.running = false
        checkIn.result = result
        checkIn.failed = result == nil
        if !saved { checkIn.message = PlanAdaptText.checkInSaveFailed }
        await checkInChanged()
    }

    /// The buttons under a hold, for the plan, the check-in sheet and Today.
    var holdActions: CheckInHoldActions {
        CheckInHoldActions(
            onCheckIn: { self.setCheckInOpen(true) },
            onCleared: { Task { await self.changeCheckIn { try $0.clinicianCleared($1, clock: $2) } } },
            onTakeBack: { Task { await self.changeCheckIn { try $0.takeBack($1, clock: $2) } } },
            onDelete: { Task { await self.changeCheckIn { try $0.delete($1, clock: $2) } } })
    }

    /// Ends or changes the kept answer, then shows the plan as it now is.
    func changeCheckIn(_ change: @escaping @Sendable (CheckInStore, StoreMode, StrideClock) throws -> Void) async {
        let context = context
        let changed = await Task.detached { () -> Bool in
            guard let store = context.store() else { return false }
            return (try? change(context.checkIns, store.mode, context.clock)) != nil
        }.value
        checkIn.selected = nil
        checkIn.result = nil
        checkIn.message = changed ? nil : PlanAdaptText.checkInChangeFailed
        adaptMessage = checkIn.message
        await checkInChanged()
        if let message = checkIn.message { announce(message) }
    }

    /// The plan, the widget (through ``load()``), the morning report and the workouts already on the watch follow the
    /// kept answer.
    private func checkInChanged() async {
        checkIn.hold = keptCheckIn()
        checkInRevision += 1
        // This morning's report may name a session the answer now rests, or readiness beside a held day. A later one
        // reads the kept answer (Android `withdrawReportWhenHeld`).
        if checkIn.hold?.phase != nil { context.notifier.cancel() }
        await load()
        guard !AppServices.isTestHost, let snapshot, let saved = snapshot.saved else { return }
        let memory = WatchSendMemory()
        memory.expire()
        await WatchSendModel(context: context, scheduler: SystemWatchScheduler(), memory: memory).resendIfNeeded(
            key: WatchSendMemory.key(planId: saved.planId, revision: saved.revision, today: snapshot.today))
    }

    /// What the kept answer means today; nil without a database.
    private func keptCheckIn() -> CheckInState? {
        context.store().map { context.checkIns.state($0.mode, clock: context.clock) }
    }

    private func announce(_ message: String) {
        AccessibilityNotification.Announcement(message).post()
    }
}
