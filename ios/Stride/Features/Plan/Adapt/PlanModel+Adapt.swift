import Foundation
import StrideEngine
import SwiftUI

/// The adaptive plan's actions (IOS-047, Android `PlanViewModel`'s PLAN-064 part): marks, "Re-plan now", undo and the
/// illness check-in. Each runs ``PlanAdaptLoader`` off the main actor, then reads the store again.
extension PlanModel {
    /// The banner's content for the saved plan, with this model's actions.
    func bannerContent(_ snapshot: PlanAdaptSnapshot) -> PlanAdaptBannerContent {
        PlanAdaptBannerContent(
            snapshot: snapshot, replanning: replanning, message: adaptMessage,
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
                    store, preferences: context.preferences, clock: context.clock, engine: engine)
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
        let undone = await Task.detached { () -> Bool in
            guard let store = context.store() else { return false }
            do {
                return try PlanAdaptLoader.undo(
                    store, preferences: context.preferences, clock: context.clock, engine: engine)
            } catch {
                return false
            }
        }.value
        replanning = false
        if undone {
            adaptMessage = PlanAdaptText.undone
            await load()
            announce(PlanAdaptText.undone)
        }
    }

    /// Opens or closes the check-in sheet, which starts empty each time; Today keeps the answer for the day.
    func setCheckInOpen(_ open: Bool) {
        checkIn = PlanCheckInState(open: open)
    }

    /// The illness check-in: today's adapted plan for `symptom`, read-only (never saved; Today keeps the answer for the
    /// day). A cardiac red flag shows only the safety message.
    func runCheckIn(_ symptom: CheckInSymptom) async {
        checkIn.running = true
        checkIn.selected = symptom
        let context = context
        let engine = engine
        let result = await Task.detached { () -> CheckInResult? in
            guard let store = context.store() else { return nil }
            return try? PlanAdaptLoader.checkIn(
                symptom, store: store, preferences: context.preferences, clock: context.clock, engine: engine,
                checkIns: context.checkIns)
        }.value
        checkIn.running = false
        checkIn.result = result
        checkIn.failed = result == nil
        // The Today widget follows the answer (#1130).
        await TodayWidgetPublisher.refresh()
    }

    private func announce(_ message: String) {
        AccessibilityNotification.Announcement(message).post()
    }
}
