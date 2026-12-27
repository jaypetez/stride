import Foundation
import Observation
import StrideEngine

/// The "create a plan" form (Android `PlanForm`): a race (distance, date, optional goal time) or a fitness build of
/// `buildWeeks` weeks, plus the run days and the long-run day (1 Monday ... 7 Sunday).
struct PlanFormState: Equatable, Sendable {
    var kind: PlanKind = .race
    var distance: RaceDistance = .tenK
    /// YYYY-MM-DD.
    var raceDate: String
    var goalTime = ""
    /// A custom race's distance as typed, in the display units.
    var customDistance = ""
    var buildWeeks: Int
    var runDays = 5
    var longRunDay = 7
}

/// The plan screen's state (Android `PlanUiState`).
enum PlanPhase: Equatable, Sendable {
    case loading
    /// The store could not be read: an error with "Try again".
    case failed
    case loaded(PlanSnapshot)
}

/// The plan screen's model (Android `PlanViewModel`): it holds the form and runs the loader off the main actor.
/// It decides nothing about plans; the engine does (through ``PlanLoader``).
@MainActor
@Observable
final class PlanModel {
    private(set) var phase: PlanPhase = .loading
    var form: PlanFormState
    private(set) var creating = false
    /// Why the form could not become a plan (a bad goal time, a race too soon...).
    private(set) var error: String?
    /// A plan that broke the guardrails even after repair: nothing was saved.
    private(set) var notSaved: String?
    /// The fixes the guardrails made to the plan just created.
    private(set) var repairs: [String] = []

    // The adaptive plan (IOS-047); its actions are in PlanModel+Adapt.swift.

    /// A "Re-plan now" or an undo is running.
    var replanning = false
    /// The outcome of the last re-plan, undo or mark, in words.
    var adaptMessage: String?
    /// The illness check-in sheet.
    var checkIn = PlanCheckInState()
    /// Counts the changes to the kept answer: Today reads its data again after each.
    var checkInRevision = 0

    let context: PlanContext
    let engine: StrideEngine
    private var formStarted = false
    /// The newest ``load()``: an older one that ends later must not bring back the plan of an older check-in answer.
    private var latestLoad = 0
    @ObservationIgnored private var running: RunningLoad?
    /// How often the store was read.
    @ObservationIgnored private(set) var reads = 0

    init(context: PlanContext, engine: StrideEngine = .shared) {
        self.context = context
        self.engine = engine
        form = PlanFormState(raceDate: context.clock.today, buildWeeks: 8)
    }

    /// For previews and snapshots: a model already showing `snapshot`.
    init(snapshot: PlanSnapshot, form: PlanFormState? = nil, context: PlanContext, engine: StrideEngine = .shared) {
        self.context = context
        self.engine = engine
        self.form =
            form
            ?? PlanFormState(
                raceDate: snapshot.defaults.defaultRaceDate, buildWeeks: snapshot.defaults.defaultBuildWeeks)
        formStarted = true
        phase = .loaded(snapshot)
    }

    var snapshot: PlanSnapshot? {
        if case .loaded(let snapshot) = phase { return snapshot }
        return nil
    }

    /// Reads the store again. The first open of a new day runs the adaptation loop first (as Android's app start
    /// does), so the plan shown is today's.
    /// While a load runs and nothing has changed since it began, a second call waits for that one.
    func load() async {
        let revision = context.revision()
        if let running, running.revision == revision {
            await running.task.value
            return
        }
        latestLoad += 1
        let ours = latestLoad
        let task = Task { await read(ours) }
        running = RunningLoad(revision: revision, task: task)
        await task.value
    }

    private func read(_ ours: Int) async {
        guard ours == latestLoad else { return }
        reads += 1
        let context = context
        let engine = engine
        let result = await Task.detached {
            if let store = context.store() {
                _ = try? PlanAdaptLoader.adaptIfNewDay(
                    store, preferences: context.preferences, clock: context.clock, engine: engine,
                    checkIns: context.checkIns)
            }
            return try? PlanLoader.load(context: context, engine: engine)
        }.value
        guard ours == latestLoad else { return }
        running = nil
        guard let result else {
            phase = .failed
            return
        }
        if !formStarted {
            formStarted = true
            form.raceDate = result.defaults.defaultRaceDate
            form.buildWeeks = result.defaults.defaultBuildWeeks
        }
        phase = .loaded(result)
        // A new plan, a re-plan, an undo or a mark changes today's session: the Today widget follows (IOS-092).
        await TodayWidgetPublisher.refresh()
    }

    // MARK: - Form

    /// Race or build (MVP-026); clears a stale error or rejection.
    func setKind(_ kind: PlanKind) {
        form.kind = kind
        clearMessages()
    }

    func setDistance(_ distance: RaceDistance) {
        form.distance = distance
        error = nil
    }

    /// A build plan's length, kept within the engine's limits.
    func setBuildWeeks(_ weeks: Int) {
        guard let defaults = snapshot?.defaults else { return }
        form.buildWeeks = min(max(weeks, defaults.minBuildWeeks), defaults.maxBuildWeeks)
    }

    func setRunDays(_ days: Int) {
        form.runDays = days
    }

    func setLongRunDay(_ day: Int) {
        form.longRunDay = day
    }

    /// The request for the form, or nil with `error` set when a field does not parse.
    func request() -> PlanFormRequest? {
        let preferences = PlanPreferences(runDaysPerWeek: form.runDays, longRunDay: form.longRunDay)
        if form.kind == .build {
            return PlanFormRequest(kind: .build, weeks: form.buildWeeks, preferences: preferences)
        }
        let goalText = form.goalTime.trimmingCharacters(in: .whitespaces)
        let goal = goalText.isEmpty ? nil : engine.parseGoalTime(goalText)
        if !goalText.isEmpty && goal == nil {
            error = PlanText.goalTimeError
            return nil
        }
        var custom: Double?
        if form.distance == .custom {
            custom = engine.parseCustomDistance(form.customDistance, units: snapshot?.units ?? .metric)
            if custom == nil {
                error = PlanText.customDistanceError
                return nil
            }
        }
        return PlanFormRequest(
            kind: .race, distance: form.distance, customDistanceM: custom, raceDate: form.raceDate,
            goalTimeSec: goal, preferences: preferences)
    }

    /// "Create plan": builds, checks and saves the plan, then shows it.
    func create() async {
        guard !creating else { return }
        clearMessages()
        guard let request = request() else { return }
        creating = true
        let context = context
        let engine = engine
        let outcome = await Task.detached { try? PlanLoader.create(request, context: context, engine: engine) }.value
        creating = false
        switch outcome {
        case .created(let repairs):
            self.repairs = repairs
            await load()
        case .invalid(let message):
            error = message
        case .notSaved(let message):
            notSaved = message
        case nil:
            error = PlanText.createFailed
        }
    }

    /// Deletes the plan and shows the form again.
    func delete() async {
        let context = context
        let deleted = await Task.detached { (try? PlanLoader.delete(context: context)) != nil }.value
        if deleted {
            clearMessages()
        }
        await load()
    }

    private func clearMessages() {
        error = nil
        notSaved = nil
        repairs = []
    }
}
