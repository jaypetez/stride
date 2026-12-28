import Foundation
import StrideEngine

/// What came of keeping a pain answer: whether it was saved, or counts without, the question about its note and the
/// advice.
private struct KeptPain: Sendable {
    var saved = true
    var counts = true
    /// Why it was not saved, in words; nil when it was.
    var problem: String?
    var asking: SignQuestion?
    var draft: PainDraft?
}

/// The pain check-in and the self-report (IOS-121; Android `TodayViewModel`). An answer is kept first, so a stop holds
/// even when nothing else can be worked out; the saved plan changes only when the runner says so. What was answered is
/// never logged.
extension PlanModel {
    /// "What should I do?": keeps the answer, then shows the advice, or first the question about a warning sign in the
    /// note.
    func runPain() async {
        let since = PainCheckInLoader.since(checkIn.form.duration, clock: context.clock)
        guard !checkIn.pain.running, let report = checkIn.form.report(since: since) else { return }
        let sheet = sheet
        checkIn.pain = PainCheckInState(running: true)
        checkIn.message = nil
        painDraft = nil
        let context = context
        let engine = engine
        let kept = await Task.detached { () -> KeptPain in
            guard let store = context.store() else { return KeptPain() }
            var kept = KeptPain()
            do {
                try context.checkIns.answer(report, in: store, clock: context.clock)
            } catch {
                kept.saved = false
                kept.counts = (error as? CheckInNotSaved)?.counts == true
            }
            // Read before anything else is answered: only the note just given can be asked about.
            kept.asking = report.note.flatMap { context.checkIns.question(note: $0, store.mode) }
            if !kept.saved {
                // The stop for a warning sign counts, whatever became of the pain.
                kept.problem =
                    kept.counts || kept.asking != nil
                    ? CheckInText.notSaved : context.checkIns.notCounted(store.mode, clock: context.clock)
            }
            // "Nothing hurts" or a milder answer that was not saved eases nothing, so it gets no advice to run either.
            if kept.counts {
                kept.draft = try? PainCheckInLoader.draft(report, store: store, context: context, engine: engine)
            }
            return kept
        }.value
        // The sheet was closed meanwhile: the answer is kept, but nothing of the note outlives the sheet.
        if sheet == self.sheet {
            painDraft = kept.draft
            painReport = kept.asking == nil ? nil : report
            checkIn.pain = PainCheckInState(
                asking: kept.asking, advice: kept.draft?.advice, failed: kept.counts && kept.draft == nil)
            checkIn.message = kept.problem
        }
        await checkInChanged()
    }

    /// The answer to the question about a warning sign. Training is stopped already and stays so unless the runner has
    /// not `had` it; then the rest of the answer holds. A "no" that is not saved ends nothing: the question stays.
    func answerSign(had: Bool) async {
        guard checkIn.pain.asking != nil, let report = painReport, !checkIn.pain.running else { return }
        if had {
            painReport = nil
            checkIn.pain.asking = nil
            checkIn.pain.signFailed = false
            return
        }
        let sheet = sheet
        checkIn.pain.running = true
        checkIn.pain.signFailed = false
        let context = context
        let engine = engine
        let (ended, draft) = await Task.detached { () -> (Bool, PainDraft?) in
            guard let store = context.store(),
                (try? context.checkIns.deny(report, in: store, clock: context.clock)) != nil
            else { return (false, nil) }
            let draft = try? PainCheckInLoader.draft(
                try engine.reportWithoutSign(report), store: store, context: context, engine: engine)
            return (true, draft)
        }.value
        if sheet == self.sheet {
            if ended {
                painReport = nil
                painDraft = draft
                // "Answer again" must not start with the words just denied.
                checkIn.form.note = ""
                checkIn.pain = PainCheckInState(advice: draft?.advice, failed: draft == nil)
            } else {
                checkIn.pain.running = false
                checkIn.pain.signFailed = true
            }
        }
        await checkInChanged()
    }

    /// "Answer again": back to the form, as it was filled in.
    func answerPainAgain() {
        guard !checkIn.pain.applying else { return }
        painDraft = nil
        checkIn.pain = PainCheckInState()
    }

    /// "Change my plan": saves the eased plan the advice showed. When the plan has changed meanwhile nothing is saved,
    /// and the advice for the plan as it is now is there to confirm.
    func applyPain() async {
        guard let draft = painDraft, !checkIn.pain.applying else { return }
        let sheet = sheet
        checkIn.pain.applying = true
        checkIn.pain.planChanged = false
        let context = context
        let engine = engine
        let (applied, fresh) = await Task.detached { () -> (Bool, PainDraft?) in
            guard let store = context.store() else { return (false, nil) }
            do {
                if try PainCheckInLoader.apply(draft, store: store, context: context) { return (true, nil) }
                return (
                    false, try PainCheckInLoader.draft(draft.report, store: store, context: context, engine: engine)
                )
            } catch {
                return (false, nil)
            }
        }.value
        if sheet == self.sheet {
            if applied {
                painDraft = nil
                checkIn.pain = PainCheckInState(advice: draft.advice, applied: true)
            } else {
                painDraft = fresh
                checkIn.pain = PainCheckInState(
                    advice: fresh?.advice, failed: fresh == nil, planChanged: fresh != nil)
            }
        }
        if applied { context.checkIns.announce() }
        await checkInChanged()
    }

    /// The same from the card of the kept answer. When its plan has just changed, the card shows what is there now.
    func applyKeptPain() async {
        let context = context
        let engine = engine
        let applied = await Task.detached { () -> Bool in
            guard let store = context.store() else { return false }
            return (try? PainCheckInLoader.applyKept(store: store, context: context, engine: engine)) == true
        }.value
        adaptMessage = applied ? nil : CheckInText.notChanged
        if applied { context.checkIns.announce() }
        await checkInChanged()
        if let message = adaptMessage { announce(message) }
    }

    /// The three answers about today, each 1 to 5. They can ease today's session, never add to it.
    func saveFeel(energy: Int, soreness: Int, stress: Int) async {
        checkIn.feelFailed = false
        let context = context
        let feel = SelfReport(date: context.clock.today, energy: energy, soreness: soreness, stress: stress)
        let saved = await Task.detached { () -> Bool in
            guard let store = context.store() else { return false }
            let record = SelfReportRecord(
                date: feel.date, energy: energy, soreness: soreness, stress: stress, recordedAt: context.clock.nowISO)
            return (try? store.saveSelfReport(record)) != nil
        }.value
        checkIn.feelFailed = !saved
        if saved {
            adaptMessage = nil
            if checkIn.open { checkIn.feel = feel }
            context.checkIns.announce()
        } else if !checkIn.open {
            announce(CheckInText.feelFailed)
        }
        await checkInChanged()
    }

    /// Takes today's three answers away again: today is then what the readings, the plan and the other check-ins make
    /// of it.
    func removeFeel() async {
        checkIn.feelFailed = false
        let context = context
        let removed = await Task.detached { () -> Bool in
            guard let store = context.store() else { return false }
            return (try? store.deleteSelfReport(date: context.clock.today)) != nil
        }.value
        adaptMessage = removed ? nil : CheckInText.notChanged
        if removed {
            if checkIn.open { checkIn.feel = nil }
            context.checkIns.announce()
        }
        await checkInChanged()
        if let message = adaptMessage { announce(message) }
    }
}
