import Foundation
import StrideEngine

/// What the Paces view holds besides the plan (Android `PlanPacesViewModel`): the weather, which is never stored, the open
/// time-trial form and what the last change did.
struct PlanPacesState: Equatable, Sendable {
    var weather: ExpectedConditions?
    var form: TimeTrialForm?
    var notice: TimeTrialNotice?
}

/// The open time-trial form.
struct TimeTrialForm: Equatable, Sendable {
    var draft: TimeTrialDraft
    /// Why it could not be saved.
    var error: String?
    var isSaving = false
}

/// What the last change of a time trial did, with what an undo needs.
enum TimeTrialNotice: Equatable, Sendable {
    case saved
    case changed(from: TimeTrial, into: TimeTrial)
    case removed(TimeTrial)
    case failed
}

/// What came of storing a time trial.
private enum TimeTrialSave: Sendable {
    case stored
    case refused(String)
    case stopped
    case failed
}

extension PlanModel {
    // MARK: Weather

    /// Turns the heat on, at a warm summer day, or off.
    func setHeat(_ isOn: Bool) {
        pacing.weather = isOn ? try? engine.startConditions() : nil
    }

    /// Moves the weather by whole degrees, within the engine's limits.
    func moveWeather(warmer: Int = 0, damper: Int = 0) {
        guard let weather = pacing.weather else { return }
        pacing.weather = (try? engine.moved(weather, warmer: warmer, damper: damper)) ?? weather
    }

    /// The plan's paces in the weather entered, in the runner's units.
    func paces(of saved: SavedPlan) -> PlanPaces? {
        guard let paces = saved.paces, let weather = pacing.weather, let units = snapshot?.units else {
            return saved.paces
        }
        return (try? engine.planPaces(vdot: paces.vdot, units: units, weather: weather)) ?? paces
    }

    // MARK: Time trials

    /// Opens the form for a new time trial, or filled in from `trial`.
    func openTrial(_ trial: TimeTrial? = nil) {
        guard let snapshot, !snapshot.isStopped else { return }
        let draft = try? engine.timeTrialDraft(trial, today: snapshot.today, units: snapshot.units)
        guard let draft else { return }
        pacing.notice = nil
        pacing.form = TimeTrialForm(draft: draft)
    }

    func closeTrial() {
        pacing.form = nil
    }

    func editTrial(_ edit: (inout TimeTrialDraft) -> Void) {
        guard var form = pacing.form, !form.isSaving else { return }
        edit(&form.draft)
        form.error = nil
        pacing.form = form
    }

    /// Checks the form and stores it, or says why not.
    func saveTrial() async {
        guard let form = pacing.form, !form.isSaving, let snapshot else { return }
        let check = try? engine.check(form.draft, today: snapshot.today, units: snapshot.units)
        guard let trial = check?.trial else {
            let reason = check.map { PlanPacesText.problem($0, units: snapshot.units) } ?? PlanPacesText.saveFailed
            pacing.form?.error = reason
            announce(reason)
            return
        }
        pacing.form?.isSaving = true
        let old = form.draft.editing
        let result = await store(trial, replacing: old)
        pacing.form?.isSaving = false
        switch result {
        case .stored:
            pacing.form = nil
            await changedTrials(old.map { .changed(from: $0, into: trial) } ?? .saved)
        case .stopped:
            pacing.form = nil
            await load()
        case .refused(let reason):
            pacing.form?.error = reason
            announce(reason)
        case .failed:
            pacing.form?.error = PlanPacesText.saveFailed
            announce(PlanPacesText.saveFailed)
        }
    }

    func removeTrial(_ trial: TimeTrial) async {
        let context = context
        let removed = await Task.detached { (try? context.store()?.deleteTimeTrial(id: trial.id)) != nil }.value
        await changedTrials(removed ? .removed(trial) : .failed)
    }

    /// Takes back the last change or removal.
    func undoTrial() async {
        let result: TimeTrialSave
        switch pacing.notice {
        case .changed(let from, let changed): result = await store(from, replacing: changed)
        case .removed(let trial): result = await store(trial, replacing: nil)
        default: return
        }
        if case .stored = result {
            await changedTrials(nil)
        } else {
            await changedTrials(.failed)
        }
    }

    /// Stores `trial`, in place of `old` when it changes one. Not while a check-in stops training: the answer may be
    /// newer than the page.
    private func store(_ trial: TimeTrial, replacing old: TimeTrial?) async -> TimeTrialSave {
        let context = context
        let engine = engine
        return await Task.detached { () -> TimeTrialSave in
            guard let store = context.store() else { return .failed }
            guard !context.checkIns.summary(store.mode, clock: context.clock).stopped else { return .stopped }
            let now = context.clock.nowLocalISO
            do {
                if let old {
                    let isStored = try store.replaceTimeTrial(old.id, with: trial, now: now)
                    return isStored ? .stored : .refused(engine.timeTrialAlreadyStored)
                }
                try store.saveTimeTrial(TimeTrialRecord(trial, createdAt: now))
                return .stored
            } catch {
                return .failed
            }
        }.value
    }

    /// The fitness score follows a time trial at once; the plan's paces wait for the next sync or a rebuild.
    private func changedTrials(_ notice: TimeTrialNotice?) async {
        pacing.notice = notice
        if notice != .failed { context.checkIns.announce(onlyPlan: true) }
        await load()
        if let notice = pacing.notice { announce(PlanPacesText.notice(notice)) }
    }
}
