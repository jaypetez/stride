import Foundation
import StrideEngine

/// What the form was when its preview was worked out, and the read of the store it was worked out from.
struct PlanFormKey: Equatable, Sendable {
    var form: PlanFormState
    let reads: Int
}

/// The answer to one form: what its plan would be, or nil when that could not be worked out.
struct PlanFormAnswer: Equatable, Sendable {
    let key: PlanFormKey
    let preview: PlanFormPreview?
    /// It could not be worked out, though every field parses.
    var failed = false
}

/// Why the form cannot be asked for yet.
enum PlanFormProblem: Error, Equatable {
    case goalTime
    case customDistance
}

/// The plan builder (IOS-128; Android `PlanBuilderViewModel`): the form, what its plan would be, and making it.
extension PlanModel {
    /// Race or build (MVP-026).
    func setKind(_ kind: PlanKind) {
        form.kind = kind
        if kind == .build { form.extraLongRuns = false }
        clearMessages()
    }

    /// A race over `distance`. Another race starts without longer long runs.
    func setDistance(_ distance: RaceDistance) {
        if distance != form.distance { form.extraLongRuns = false }
        form.kind = .race
        form.distance = distance
        clearMessages()
    }

    /// A build plan's length, kept within the engine's limits.
    func setBuildWeeks(_ weeks: Int) {
        guard let defaults = snapshot?.defaults else { return }
        form.buildWeeks = min(max(weeks, defaults.minBuildWeeks), defaults.maxBuildWeeks)
        clearMessages()
    }

    func setRunDays(_ days: Int) {
        form.runDays = days
        clearMessages()
    }

    func setLongRunDay(_ day: Int) {
        form.longRunDay = day
        clearMessages()
    }

    /// Longer long runs in a marathon plan (#1219).
    func setExtraLongRuns(_ isOn: Bool) {
        form.extraLongRuns = isOn
        clearMessages()
    }

    /// Something typed: what was said about the form before is no longer about this one.
    func edit(_ path: WritableKeyPath<PlanFormState, String>, _ value: String) {
        guard form[keyPath: path] != value else { return }
        form[keyPath: path] = value
        clearMessages()
    }

    /// The request for the form, or what is wrong with it.
    private func parsed() -> Result<PlanFormRequest, PlanFormProblem> {
        var preferences = PlanPreferences(runDaysPerWeek: form.runDays, longRunDay: form.longRunDay)
        if form.kind == .build {
            return .success(PlanFormRequest(kind: .build, weeks: form.buildWeeks, preferences: preferences))
        }
        if form.asksForLongRuns { preferences.extraLongRuns = true }
        let goalText = form.goalTime.trimmingCharacters(in: .whitespaces)
        let goal = goalText.isEmpty ? nil : engine.parseGoalTime(goalText)
        if !goalText.isEmpty && goal == nil { return .failure(.goalTime) }
        var custom: Double?
        if form.distance == .custom {
            custom = engine.parseCustomDistance(form.customDistance, units: snapshot?.units ?? .metric)
            if custom == nil { return .failure(.customDistance) }
        }
        return .success(
            PlanFormRequest(
                kind: .race, distance: form.distance, customDistanceM: custom, raceDate: form.raceDate,
                goalTimeSec: goal, preferences: preferences))
    }

    /// The request for the form, or nil with `error` set when a field does not parse.
    func request() -> PlanFormRequest? {
        switch parsed() {
        case .success(let request): return request
        case .failure(.goalTime): fail(PlanBuilderText.goalTimeError)
        case .failure(.customDistance):
            fail(PlanBuilderText.customDistanceError(snapshot?.units ?? .metric))
        }
        return nil
    }

    // MARK: - Before it is made

    /// The length and first day of the plan on the form.
    var length: PlanFormLength? {
        try? engine.planFormLength(
            raceDate: form.kind == .build ? nil : form.raceDate, weeks: form.buildWeeks,
            today: snapshot?.today ?? context.clock.today)
    }

    var previewKey: PlanFormKey { PlanFormKey(form: form, reads: reads) }

    /// The plan of this form is still being worked out. "Build my plan" waits for it: what is said about the plan can
    /// be read before it is made.
    var isPreviewing: Bool { answer?.key != previewKey }

    /// What this form's plan would be; nil while that is worked out, and when it could not be.
    var preview: PlanFormPreview? { isPreviewing ? nil : answer?.preview }

    /// This form's plan could not be worked out. It cannot be made then: the runner has not seen what is light, held or
    /// changed in it.
    var previewFailed: Bool { !isPreviewing && answer?.failed == true }

    /// "Build my plan" can be tapped. A field that does not parse says so then.
    var canCreate: Bool { !isPreviewing && !previewFailed && !creating }

    /// The switch for longer long runs. It stays on the form while a change is worked out, but cannot be turned then.
    var longRuns: LongRunSwitch? {
        form.kind == .race && form.distance == .marathon ? answer?.preview?.longRuns : nil
    }

    /// The runner may turn the switch now. It was asked for this form, with longer long runs or without.
    var canTurnLongRuns: Bool {
        longRuns?.available == true && answer?.key.withNormalLongRuns == previewKey.withNormalLongRuns
    }

    /// Works out what the plan of the form would be, a moment after the last change. A newer form cancels this.
    func refreshPreview(after pause: Duration = .milliseconds(300)) async {
        let key = previewKey
        guard isPreviewing, let snapshot, snapshot.saved == nil, !snapshot.isStopped else { return }
        guard case .success(let request) = parsed() else {
            answer = PlanFormAnswer(key: key, preview: nil)
            return
        }
        if pause > .zero {
            guard (try? await Task.sleep(for: pause)) != nil else { return }
        }
        let context = context
        let engine = engine
        let result = await Task.detached {
            Result { try PlanLoader.preview(request, context: context, engine: engine) }
        }.value
        guard !Task.isCancelled, key == previewKey else { return }
        guard case .success(let preview) = result else {
            answer = PlanFormAnswer(key: key, preview: nil, failed: true)
            announce(PlanBuilderText.previewFailed)
            return
        }
        answer = PlanFormAnswer(key: key, preview: preview)
        // The switch the runner turned on went off again: say so.
        if form.asksForLongRuns, let refused = preview?.longRuns, !refused.available {
            announce("\(refused.title). \(refused.detail)")
        }
    }

    /// "Try again" after the plan could not be worked out.
    func retryPreview() async {
        guard previewFailed else { return }
        answer = nil
        await refreshPreview(after: .zero)
    }

    // MARK: - Making it

    /// "Build my plan": builds, checks and saves the plan, then shows it. Never with longer long runs that the switch
    /// refuses for this form. It is busy until the saved plan is on the screen, so a second tap makes no second plan.
    func create() async {
        guard !creating, !previewFailed else { return }
        clearMessages()
        guard var request = request() else { return }
        if preview?.longRuns?.available == false { request.preferences?.extraLongRuns = nil }
        creating = true
        defer { creating = false }
        let asksForLongRuns = form.asksForLongRuns
        let context = context
        let engine = engine
        let outcome = await Task.detached { try? PlanLoader.create(request, context: context, engine: engine) }.value
        await finish(outcome, asksForLongRuns: asksForLongRuns)
    }

    /// Shows what came of it. The words are the saved plan's own, whatever the screen shows meanwhile.
    func finish(_ outcome: PlanCreation?, asksForLongRuns: Bool) async {
        switch outcome {
        case .created(_, let hasLongerLongRuns, let isChanged):
            adaptMessage = nil
            segment = .week
            planChanged()
            await loadUntilShown()
            if asksForLongRuns && !hasLongerLongRuns {
                adaptMessage = PlanBuilderText.createdNormalLongRuns
            } else if isChanged {
                adaptMessage = PlanSeasonText.createdChanged
            }
            announce(adaptMessage ?? PlanSeasonText.created)
        case .stopped:
            // Answered elsewhere while the form was open: the stop takes its place.
            await loadUntilShown()
        case .invalid(let message):
            fail(message)
        case .notSaved(let reasons):
            refuse(reasons)
        case nil:
            fail(PlanBuilderText.createFailed)
        }
    }
}

extension PlanFormState {
    /// Longer long runs are asked for, in a plan that can have them.
    var asksForLongRuns: Bool { extraLongRuns && kind == .race && distance == .marathon }
}

extension PlanFormKey {
    fileprivate var withNormalLongRuns: PlanFormKey {
        var key = self
        key.form.extraLongRuns = false
        return key
    }
}
