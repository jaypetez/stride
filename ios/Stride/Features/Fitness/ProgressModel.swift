import Foundation
import Observation
import StrideEngine

/// One metric's page as the view shows it (docs/design/progress.md §3): the engine's detail for the chosen range,
/// the headline's words, the related metrics' hub tiles and the Fitness cards the page reuses under its chart.
struct MetricPageState: Sendable {
    /// The engine's page: its series and chart, "What it means" and how Stride works it out.
    let page: MetricPage
    let range: MetricRange
    let headline: MetricTileText
    let related: [MetricTile]
    /// The Fitness screen at the page's range, for the cards it reuses (VDOT, calendar, intensity, zones).
    let cards: FitnessScreenModel?

    var detail: MetricDetail { page.detail }
    /// Training is stopped, and this page would show a pace or a race time.
    var isStopped: Bool { detail.headline.stopped }
}

/// The Fitness tab's state, as the Progress hub (NAV-031; Android `ProgressHubViewModel` and
/// `MetricDetailViewModel`): it loads the rows off the main thread, keeps the engine's tiles, and asks the engine for
/// a metric's page at the range chosen for it. It holds no numbers of its own.
@MainActor
@Observable
final class ProgressModel {
    /// What the hub shows.
    enum Phase: Equatable {
        case loading
        /// The rows could not be read: an error with "Try again".
        case failed
        /// Runs are stored but their daily loads are not computed yet (a sync in flight).
        case calculating
        case ready
    }

    /// A group heading with its tiles.
    struct TileGroup: Identifiable, Equatable {
        let group: MetricGroup
        let tiles: [MetricTile]

        var id: MetricGroup { group }
    }

    /// The range a metric page opens on (docs/design/progress.md §3).
    static let defaultRange = MetricRange.threeMonths

    /// The app's hub over its database: the hub and every metric page pushed on its stack share it, so a page opens
    /// without reading the rows again.
    static let live = ProgressModel(source: .live)

    private(set) var phase: Phase = .loading
    /// The tiles, their lines and the hero's days, as the engine made them; nil before a load.
    private(set) var hub: ProgressHub?
    /// The Garmin history backfill is still running: older runs are yet to arrive.
    private(set) var importingHistory = false
    /// The weeks in a row the runner did what the plan asked: the main streak.
    private(set) var weeks = WeeksOnPlanState.noPlan
    /// Prints the engine's values in the runner's units.
    private(set) var formatter = MetricFormatter(catalogue: [:], units: .metric, race: nil)
    /// The metric shown beside the hub on a wide iPad window.
    var selected: MetricId = .form
    /// Each page's chosen range, kept for the app session (not stored).
    private var ranges: [MetricId: MetricRange] = [:]
    /// Bumped on every load, so the pages are asked for again.
    private var generation = 0
    @ObservationIgnored private var snapshot: ProgressSnapshot?
    /// What ``snapshot`` was read under.
    @ObservationIgnored private var shown: LoadRevision?
    @ObservationIgnored private var pages: [String: MetricPageState] = [:]
    /// Counts the loads, so that a slow one never replaces what a later one read.
    @ObservationIgnored private var started = 0
    @ObservationIgnored private var running: RunningLoad?
    @ObservationIgnored private var reading: Task<Result<ProgressSnapshot, any Error>, Never>?
    /// How often the rows were read.
    @ObservationIgnored private(set) var reads = 0
    private let source: FitnessSource

    init(source: FitnessSource) {
        self.source = source
    }

    /// Every tile as of today, in hub order.
    var tiles: [MetricTile] { hub?.tiles ?? [] }
    /// The hero's days, oldest first; empty without load.
    var season: [SeasonPoint] { hub?.season ?? [] }
    /// A check-in stops training: no training pace and no race time is shown.
    var isStopped: Bool { hub?.stopped ?? false }
    /// No running today: nothing says what to do with the numbers.
    var isResting: Bool { hub?.resting ?? false }

    /// The hero's three metrics, which have no tile of their own.
    static let heroMetrics: [MetricId] = [.fitness, .fatigue, .form]

    var heroTiles: [MetricTile] { Self.heroMetrics.compactMap(tile) }

    /// The tiles under the hero by group, groups in hub order, tiles in the engine's order.
    var groups: [TileGroup] {
        MetricGroup.allCases.compactMap { group in
            let members = tiles.filter { $0.group == group && !Self.heroMetrics.contains($0.id) }
            return members.isEmpty ? nil : TileGroup(group: group, tiles: members)
        }
    }

    /// The hub tile of `id`.
    func tile(_ id: MetricId) -> MetricTile? {
        tiles.first { $0.id == id }
    }

    /// What the tile or the headline of `tile` says. The streak is the weeks on plan (Android `CalendarTile`): days or
    /// weeks in a row with a run would reward never resting.
    func tileText(_ tile: MetricTile) -> MetricTileText {
        tile.id == .streak ? WeeksOnPlanText.text(weeks, formatter: formatter) : formatter.tileText(tile)
    }

    /// The name of `id`'s page.
    func name(_ id: MetricId) -> String {
        id == .streak ? WeeksOnPlanText.title : ProgressText.name(id, race: formatter.race)
    }

    /// The small line of `id`'s tile.
    func line(_ id: MetricId) -> MetricLine? {
        id == .streak ? nil : hub?.lines.first { $0.id == id }
    }

    /// Loads (or reloads) the rows off the main thread. After a new answer to "How do you feel?" nothing of before it
    /// stays on the screen while it loads: it could be a pace.
    ///
    /// The hub and a pushed page both ask for a load after the same event: while one runs and nothing has changed since
    /// it began, the second waits for it. Otherwise the new load replaces the running one.
    func load() async {
        let revision = source.revision()
        if let running, running.revision == revision {
            await running.task.value
            return
        }
        started += 1
        let mine = started
        reading?.cancel()
        if hasNewAnswer {
            forget()
        }
        let task = Task { await read(mine) }
        running = RunningLoad(revision: revision, task: task)
        await task.value
    }

    private func read(_ mine: Int) async {
        let source = source
        while mine == started {
            reads += 1
            // Taken before the rows are read: what changes from here on is not in them for certain.
            let revision = source.revision()
            running?.revision = revision
            let reading = Task.detached(priority: .userInitiated) {
                Result { try source.snapshot() }
            }
            self.reading = reading
            let result = await reading.value
            guard mine == started else { return }
            // Answered while this load ran: it was read under the answer before.
            if case .success(let loaded) = result, isOutdated(loaded) {
                forget()
                continue
            }
            running = nil
            self.reading = nil
            apply(result, readUnder: revision)
            return
        }
    }

    /// Loads if nothing is loaded yet or if what is shown was read under something else: a new day, a new answer, other
    /// units, the demo's rows or new ones. For a page that comes back on the screen.
    func loadIfOld() async {
        if phase == .loading || shown != source.revision() {
            await load()
        }
    }

    private var hasNewAnswer: Bool {
        snapshot.map(isOutdated) ?? false
    }

    private func isOutdated(_ snapshot: ProgressSnapshot) -> Bool {
        (try? source.keptNow()) != snapshot.kept
    }

    private func forget() {
        snapshot = nil
        shown = nil
        hub = nil
        pages = [:]
        generation += 1
        phase = .loading
    }

    /// Loads on the calling thread: previews and snapshot tests.
    func loadNow() {
        started += 1
        reading?.cancel()
        running = nil
        let revision = source.revision()
        apply(Result { try source.snapshot() }, readUnder: revision)
    }

    /// After a failure: back to loading, then load again.
    func retry() async {
        phase = .loading
        await load()
    }

    /// The range chosen for `id`'s page this session; 3 months until one is chosen.
    func range(for id: MetricId) -> MetricRange {
        ranges[id] ?? Self.defaultRange
    }

    /// Shows `id`'s page over `range`, for the rest of the session.
    func select(_ range: MetricRange, for id: MetricId) {
        ranges[id] = range
    }

    /// `id`'s page at its chosen range; nil before a load or when the engine fails.
    func page(_ id: MetricId) -> MetricPageState? {
        let chosen = self.range(for: id)
        let key = "\(generation).\(id.rawValue).\(chosen.rawValue)"
        if let cached = pages[key] {
            return cached
        }
        guard let snapshot, let page = try? makePage(id, range: chosen, snapshot: snapshot) else { return nil }
        pages[key] = page
        return page
    }

    private func makePage(
        _ id: MetricId, range: MetricRange, snapshot: ProgressSnapshot
    ) throws -> MetricPageState {
        let page = try snapshot.metrics.page(
            id, range: range, hold: snapshot.hold, units: snapshot.units)
        let cards = try Self.cardsRange(id, range).map {
            try snapshot.fitness.cards(range: $0, stopped: snapshot.hub.stopped, units: snapshot.units)
        }
        return MetricPageState(
            page: page, range: range, headline: tileText(page.detail.headline),
            related: related(page.detail).compactMap { tile($0) }, cards: cards)
    }

    /// The weekly distance's calendar says the weeks on plan already.
    private func related(_ detail: MetricDetail) -> [MetricId] {
        guard detail.id == .weeklyVolume, weeks.hasWeeks else { return detail.related }
        return detail.related.filter { $0 != .streak }
    }

    private func apply(_ result: Result<ProgressSnapshot, any Error>, readUnder revision: LoadRevision) {
        switch result {
        case .failure:
            shown = nil
            phase = .failed
        case .success(let loaded):
            snapshot = loaded
            shown = revision
            pages = [:]
            generation += 1
            hub = loaded.hub
            importingHistory = loaded.importingHistory
            weeks = loaded.weeks
            formatter = MetricFormatter(
                catalogue: loaded.catalogue, units: loaded.units, race: Self.raceName(loaded))
            phase = loaded.calculating ? .calculating : .ready
        }
    }

    /// The race the race estimate is for, from the engine's detail (the goal race's distance, else 10 km).
    private static func raceName(_ loaded: ProgressSnapshot) -> String? {
        guard
            let detail = try? loaded.metrics.detail(.racePrediction, range: defaultRange),
            let metres = detail.explanationValues["distanceM"]
        else { return nil }
        return VdotText.race(metres: metres, units: loaded.units)
    }

    private static let metricsWithCards: Set<MetricId> = [
        .vdot, .racePrediction, .trainingPaces, .weeklyVolume, .intensity, .streak,
    ]

    /// For a metric whose page reuses Fitness cards, the Fitness range key its page range shows them at (the
    /// Fitness screen's windows are 6 weeks, 3 and 6 months and a year); nil for a page without cards.
    private static func cardsRange(_ id: MetricId, _ range: MetricRange) -> String? {
        guard Self.metricsWithCards.contains(id) else { return nil }
        switch range {
        case .fourWeeks: return "SIX_WEEKS"
        case .threeMonths: return "THREE_MONTHS"
        case .oneYear, .all: return "ONE_YEAR"
        }
    }
}
