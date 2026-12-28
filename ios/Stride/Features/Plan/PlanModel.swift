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
    /// The runner asked for longer long runs (#1219); only a marathon plan can have them.
    var extraLongRuns = false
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
    /// The plan is being built; set by PlanModel+Form.swift, as the two below.
    var creating = false
    /// Why the form could not become a plan (a bad goal time, a race too soon...).
    private(set) var error: String?
    /// Why no plan passed the guardrails, as far as that is known; nil when none was refused. Nothing was saved then.
    private(set) var notSaved: [String]?
    /// What the plan of the form would be.
    var answer: PlanFormAnswer?
    /// Counts the reads of the store: what a plan is made from may have changed with each.
    private(set) var reads = 0
    /// The list of what was changed to keep the plan safe is open.
    var safetyOpen = false

    // The pages (IOS-124); what they do is in PlanModel+Pages.swift.

    var segment: PlanSegment = .week
    /// The week picked by hand, for one plan and one open week: a new plan and a new day go back to the week that matters.
    var pickedWeek: PlanWeekPick?

    /// The Paces view's weather, time-trial form and last change (IOS-127); its actions are in PlanModel+Paces.swift.
    var pacing = PlanPacesState()

    // The adaptive plan (IOS-047); its actions are in PlanModel+Adapt.swift.

    /// A "Re-plan now" or an undo is running.
    var replanning = false
    /// The outcome of the last re-plan, undo or mark, in words.
    var adaptMessage: String?
    /// The check-in sheet: illness, pain and energy (IOS-121; `Features/CheckIn`).
    var checkIn = PlanCheckInState()
    /// Counts the times the sheet was opened or closed: what was asked for in an earlier one is not shown in this one.
    var sheet = 0
    /// Counts the reads of the kept answers: an older one that ends later is dropped.
    var keptReads = 0
    /// What the last pain answer offers to save, as long as its sheet is open.
    var painDraft: PainDraft?
    /// The answer whose question about a warning sign is open. Its note is never stored.
    var painReport: PainReport?

    let context: PlanContext
    let engine: StrideEngine
    /// Reads the saved plan off the main actor; nil when the store cannot be read. A test can hold a read back.
    typealias Reader = @Sendable (PlanContext, StrideEngine) async -> PlanSnapshot?
    private let read: Reader
    /// Which database the form was opened for: the demo's opens without the runner's own race. Nil until it was.
    private var formMode: StoreMode?
    /// The newest load: an older one that ends later must not bring back the plan of an older check-in answer.
    private var latestLoad = 0
    @ObservationIgnored private var running: RunningLoad?

    init(context: PlanContext, engine: StrideEngine = .shared, read: @escaping Reader = PlanModel.readStore) {
        self.context = context
        self.engine = engine
        self.read = read
        form = PlanFormState(raceDate: context.clock.today, buildWeeks: 8)
    }

    /// For previews and snapshots: a model already showing `snapshot`.
    init(snapshot: PlanSnapshot, form: PlanFormState? = nil, context: PlanContext, engine: StrideEngine = .shared) {
        self.context = context
        self.engine = engine
        read = Self.readStore
        self.form =
            form
            ?? PlanFormState(
                raceDate: snapshot.defaults.defaultRaceDate, buildWeeks: snapshot.defaults.defaultBuildWeeks)
        formMode = context.storeMode
        phase = .loaded(snapshot)
    }

    var snapshot: PlanSnapshot? {
        if case .loaded(let snapshot) = phase { return snapshot }
        return nil
    }

    /// The first open of a new day runs the adaptation loop first (as Android's app start does), so the plan shown is
    /// today's.
    nonisolated static let readStore: Reader = { context, engine in
        await Task.detached {
            if let store = context.store() {
                _ = try? PlanAdaptLoader.adaptIfNewDay(
                    store, preferences: context.preferences, clock: context.clock, engine: engine,
                    checkIns: context.checkIns)
            }
            return try? PlanLoader.load(context: context, engine: engine)
        }.value
    }

    /// Reads the store again. While a load runs and nothing has changed since it began, a second call waits for that
    /// one.
    func load() async {
        _ = await loadOnce()
    }

    /// Reads the store until what it holds now is on the screen, also when another read starts meanwhile.
    func loadUntilShown() async {
        while await !loadOnce() {}
    }

    /// False when a newer read was started: this one shows nothing then.
    private func loadOnce() async -> Bool {
        let revision = context.revision()
        if let running, running.revision == revision {
            let ours = latestLoad
            await running.task.value
            return ours == latestLoad
        }
        latestLoad += 1
        let ours = latestLoad
        let task = Task { await run(ours) }
        running = RunningLoad(revision: revision, task: task)
        await task.value
        return ours == latestLoad
    }

    private func run(_ ours: Int) async {
        guard ours == latestLoad else { return }
        let result = await read(context, engine)
        guard ours == latestLoad else { return }
        running = nil
        guard let result else {
            phase = .failed
            // The widget knows a stop without the plan.
            await TodayWidgetPublisher.refresh()
            return
        }
        let mode = context.storeMode
        if formMode != mode {
            formMode = mode
            form = PlanFormState(raceDate: context.clock.today, buildWeeks: 8)
            let profile = mode == .demo ? RunnerProfile() : context.preferences.profile
            form.start(with: result.defaults, profile: profile, engine: engine)
        }
        if result.isStopped {
            pacing = PlanPacesState()
            answer = nil
        }
        reads += 1
        phase = .loaded(result)
        // A new plan, a re-plan, an undo or a mark changes today's session: the Today widget follows (IOS-092).
        await TodayWidgetPublisher.refresh()
    }

    /// Deletes the plan and shows the form again.
    func delete() async {
        let context = context
        let deleted = await Task.detached { (try? PlanLoader.delete(context: context)) != nil }.value
        if deleted {
            clearMessages()
            adaptMessage = nil
            planChanged()
        }
        await load()
        if deleted { announce(PlanPageText.deleted) }
    }

    func clearMessages() {
        error = nil
        notSaved = nil
    }

    /// Says why the form could not become a plan.
    func fail(_ message: String) {
        error = message
        announce(message)
    }

    /// No plan passed the guardrails.
    func refuse(_ reasons: [String]) {
        notSaved = reasons
        announce(([PlanBuilderText.refusedTitle] + reasons + [PlanBuilderText.refusedHint]).joined(separator: " "))
    }
}
