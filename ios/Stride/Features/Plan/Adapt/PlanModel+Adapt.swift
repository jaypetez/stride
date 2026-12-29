import Foundation
import StrideEngine
import SwiftUI

/// What came of keeping an illness answer: why it was not saved, in words, whether it counts, and today with it.
private struct KeptIllness: Sendable {
    var problem: String?
    var counts = true
    var result: CheckInResult?
}

/// The adaptive plan's actions (IOS-047, Android `PlanViewModel`'s PLAN-064 part): marks, "Re-plan now", undo and the
/// illness check-in (pain and energy are in `PlanModel+Pain.swift`). Each runs ``PlanAdaptLoader`` off the main actor,
/// then reads the store again.
extension PlanModel {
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
        // The week on the Apple Watch stays as it is.
        if marked { context.checkIns.announce(onlyPlan: true) }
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
            planChanged()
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
            planChanged()
            await load()
            announce(message)
        case .stays(let message):
            adaptMessage = message
            announce(message)
        case .nothing:
            // Also when something stored could not be read: a tap is never without an answer.
            adaptMessage = PlanAdaptText.undoFailed
            announce(PlanAdaptText.undoFailed)
        }
    }

    /// Opens or closes the check-in sheet, which starts with what the kept answers mean today. Closing it forgets what
    /// was typed.
    func setCheckInOpen(_ open: Bool, topic: CheckInTopic = .illness) {
        sheet += 1
        painDraft = nil
        painReport = nil
        checkIn = PlanCheckInState(open: open, topic: topic)
        guard open, let store = context.store() else { return }
        // At once from the answers alone; the saved plan adds to it.
        checkIn.kept = context.checkIns.summary(store.mode, clock: context.clock)
        checkIn.canTakeBack = context.checkIns.canTakeBack(store.mode, clock: context.clock)
        Task { _ = await readKept() }
    }

    /// The illness check-in: keeps the answer first, so a stop holds even when the plan cannot be worked out, then
    /// shows what it changes. The saved plan never changes.
    func runCheckIn(_ symptom: CheckInSymptom) async {
        guard !checkIn.running else { return }
        let sheet = sheet
        checkIn.running = true
        checkIn.selected = symptom
        checkIn.failed = false
        checkIn.message = nil
        let context = context
        let engine = engine
        let kept = await Task.detached { () -> KeptIllness in
            guard let store = context.store() else { return KeptIllness() }
            var kept = KeptIllness()
            do {
                try context.checkIns.answer(symptom, store.mode, clock: context.clock)
            } catch {
                // An answer that was not saved and would ease the day gives no session to run.
                guard (error as? CheckInNotSaved)?.counts == true else {
                    kept.counts = false
                    kept.problem = context.checkIns.notCounted(store.mode, clock: context.clock)
                    return kept
                }
                kept.problem = CheckInText.notSaved
            }
            kept.result = try? PlanAdaptLoader.checkIn(
                symptom, store: store, preferences: context.preferences, clock: context.clock, engine: engine,
                checkIns: context.checkIns)
            return kept
        }.value
        if sheet == self.sheet {
            checkIn.running = false
            checkIn.result = kept.result
            checkIn.failed = kept.result == nil && kept.counts
            checkIn.message = kept.problem
        }
        await checkInChanged()
    }

    /// The buttons under a hold, for the plan, the check-in sheet and Today.
    var holdActions: CheckInHoldActions {
        // Whether an answer is saved can change alone, so the cards are drawn again after each change.
        _ = context.checkIns.changes.revision
        let mode = context.checkIns.hasUnsaved ? context.store()?.mode : nil
        return CheckInHoldActions(
            onCheckIn: { self.setCheckInOpen(true, topic: $0) },
            onCleared: { Task { await self.changeCheckIn { try $0.clinicianCleared($1.mode, clock: $2) } } },
            onTakeBack: {
                Task { await self.changeCheckIn(staysOpen: true) { try $0.takeBack($1.mode, clock: $2) } }
            },
            onDelete: { Task { await self.changeCheckIn { try $0.deleteIllness(in: $1, clock: $2) } } },
            onDeletePain: { Task { await self.changeCheckIn { try $0.deletePain(in: $1, clock: $2) } } },
            onDeleteAll: { Task { await self.changeCheckIn { try $0.deleteAnswers(in: $1, clock: $2) } } },
            onApplyPain: { Task { await self.applyKeptPain() } },
            unsaved: mode.map { context.checkIns.unsavedAnswers($0, clock: context.clock) } ?? UnsavedAnswers(),
            onSave: { Task { await self.saveAnswers() } })
    }

    /// "Try again" on an answer that could not be saved. It counts either way, and an open sheet stays as it is.
    func saveAnswers() async {
        let context = context
        let saved = await Task.detached { () -> Bool in
            guard let store = context.store() else { return false }
            return (try? context.checkIns.saveAnswers(store.mode)) != nil
        }.value
        if saved { checkIn.message = nil }
        await checkInChanged()
        announce(saved ? CheckInText.savedNow : CheckInText.notSaved)
    }

    /// Ends or changes a kept answer, then shows the plan as it now is. The sheet's last answer no longer holds, so the
    /// sheet closes; after a wrong tap it stays, for the right answer.
    func changeCheckIn(
        staysOpen: Bool = false,
        _ change: @escaping @Sendable (CheckInStore, StrideStore, StrideClock) throws -> Void
    ) async {
        checkIn.message = nil
        let context = context
        let changed = await Task.detached { () -> Bool in
            guard let store = context.store() else { return false }
            return (try? change(context.checkIns, store, context.clock)) != nil
        }.value
        if changed {
            setCheckInOpen(staysOpen && checkIn.open)
        } else if checkIn.open {
            checkIn.message = CheckInText.notChanged
        }
        adaptMessage = changed ? nil : CheckInText.notChanged
        await checkInChanged()
        // An open sheet says its own message.
        if let message = adaptMessage, !checkIn.open { announce(message) }
    }

    /// The plan, the open sheet and the widget (through ``load()``) show the kept answers as they are now. The morning
    /// report and the watch follow by themselves (``CheckInFollower``).
    func checkInChanged() async {
        // At once: the listeners of the same answer then wait for this load, or this one for theirs.
        async let loading: Void = load()
        await readKept()
        await loading
    }

    /// An open sheet shows what the kept answers mean today with the saved plan, or from the answers alone when the day
    /// cannot be read, with today's answers about energy.
    private func readKept() async {
        keptReads += 1
        let ours = keptReads
        let context = context
        let engine = engine
        let read = await Task.detached { () -> KeptAnswers? in
            guard let store = context.store() else { return nil }
            let day = try? TodayLoader(store, context: context, engine: engine).day().report.checkIn
            let feel = try? store.selfReport(date: context.clock.today)
            return KeptAnswers(
                summary: day ?? context.checkIns.summary(store.mode, clock: context.clock),
                canTakeBack: context.checkIns.canTakeBack(store.mode, clock: context.clock),
                feel: feel.map { SelfReport($0) })
        }.value
        if let read, ours == keptReads, checkIn.open {
            checkIn.kept = read.summary
            checkIn.canTakeBack = read.canTakeBack
            checkIn.feel = read.feel
        }
    }

    /// Every screen in every window reads its data again: none keeps a session of a plan that changed or is gone. It is
    /// the check-in's own signal, which `reloadsOnDataChange` listens to. ``CheckInFollower`` hears it too, so that a
    /// week that was sent to the Apple Watch goes or changes with the plan.
    func planChanged() {
        context.checkIns.announce()
    }

    func announce(_ message: String) {
        AccessibilityNotification.Announcement(message).post()
    }
}

/// The kept answers as the check-in sheet shows them.
private struct KeptAnswers: Sendable {
    let summary: CheckInSummary
    let canTakeBack: Bool
    let feel: SelfReport?
}
