import Foundation
import Observation
import StrideEngine

/// One metric's page as the view shows it (docs/design/progress.md §3): the engine's detail for the chosen range,
/// the headline's words, "What it means" filled in by the engine, the related metrics' hub tiles and the Fitness
/// cards the page reuses under its chart.
struct MetricPage: Sendable {
    let detail: MetricDetail
    let range: MetricRange
    let headline: MetricTileText
    /// The engine's explanation with its numbers filled in; nil when the metric has no data.
    let explanation: String?
    /// How Stride works it out: the engine's method sentence with its constants (NAV-004).
    let method: String?
    let related: [MetricTile]
    /// The Fitness screen at the page's range, for the cards it reuses (PMC, ACWR, VDOT, calendar, zones).
    let cards: FitnessScreenModel?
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
    /// Every tile as of today, in hub order.
    private(set) var tiles: [MetricTile] = []
    /// The Garmin history backfill is still running: older runs are yet to arrive.
    private(set) var importingHistory = false
    /// Prints the engine's values in the runner's units.
    private(set) var formatter = MetricFormatter(catalogue: [:], units: .metric, race: nil)
    /// The metric shown beside the hub on a wide iPad window.
    var selected: MetricId = .form
    /// Each page's chosen range, kept for the app session (not stored).
    private var ranges: [MetricId: MetricRange] = [:]
    /// Bumped on every load, so the pages are asked for again.
    private var generation = 0
    @ObservationIgnored private var snapshot: ProgressSnapshot?
    @ObservationIgnored private var pages: [String: MetricPage] = [:]
    private let source: FitnessSource

    init(source: FitnessSource) {
        self.source = source
    }

    /// The tiles by group, groups in hub order, tiles in the engine's order.
    var groups: [TileGroup] {
        MetricGroup.allCases.compactMap { group in
            let members = tiles.filter { $0.group == group }
            return members.isEmpty ? nil : TileGroup(group: group, tiles: members)
        }
    }

    /// The hub tile of `id`.
    func tile(_ id: MetricId) -> MetricTile? {
        tiles.first { $0.id == id }
    }

    /// Loads (or reloads) the rows off the main thread.
    func load() async {
        let source = source
        let result = await Task.detached(priority: .userInitiated) {
            Result { try source.snapshot() }
        }.value
        apply(result)
    }

    /// Loads on the calling thread: previews and snapshot tests.
    func loadNow() {
        apply(Result { try source.snapshot() })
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
    func page(_ id: MetricId) -> MetricPage? {
        let chosen = self.range(for: id)
        let key = "\(generation).\(id.rawValue).\(chosen.rawValue)"
        if let cached = pages[key] {
            return cached
        }
        guard let snapshot, let page = try? makePage(id, range: chosen, snapshot: snapshot) else { return nil }
        pages[key] = page
        return page
    }

    private func makePage(_ id: MetricId, range: MetricRange, snapshot: ProgressSnapshot) throws -> MetricPage {
        let detail = try snapshot.metrics.detail(id, range: range)
        let cards = try Self.cardsRange(id, range).map {
            try snapshot.fitness.screen(range: $0, imperial: snapshot.units == .imperial)
        }
        return MetricPage(
            detail: detail, range: range, headline: formatter.tileText(detail.headline),
            explanation: try snapshot.metrics.explanation(of: detail, units: snapshot.units),
            method: try snapshot.metrics.method(of: detail),
            related: detail.related.compactMap { tile($0) }, cards: cards)
    }

    private func apply(_ result: Result<ProgressSnapshot, any Error>) {
        switch result {
        case .failure:
            phase = .failed
        case .success(let loaded):
            snapshot = loaded
            pages = [:]
            generation += 1
            tiles = loaded.tiles.tiles
            importingHistory = loaded.importingHistory
            formatter = MetricFormatter(
                catalogue: loaded.catalogue, units: loaded.units, race: Self.raceName(loaded))
            phase = loaded.calculating ? .calculating : .ready
        }
    }

    /// The race the race estimate is for, from the engine's detail (the goal race's distance, else 10 km).
    private static func raceName(_ loaded: ProgressSnapshot) -> String? {
        let engine = StrideEngine.shared
        guard
            let detail = try? loaded.metrics.detail(.racePrediction, range: defaultRange),
            let metres = detail.explanationValues["distanceM"]
        else { return nil }
        return VdotText.race(
            engine.raceDistance(forMetres: metres)?.rawValue,
            distanceKm: engine.distance(metres, units: .metric, decimals: 1))
    }

    /// For a metric whose page reuses Fitness cards, the Fitness range key its page range shows them at (the
    /// Fitness screen's windows are 6 weeks, 3 and 6 months and a year); nil for a page without cards.
    private static func cardsRange(_ id: MetricId, _ range: MetricRange) -> String? {
        if id == .hrv || id == .sleep {
            return nil
        }
        switch range {
        case .fourWeeks: return "SIX_WEEKS"
        case .threeMonths: return "THREE_MONTHS"
        case .oneYear, .all: return "ONE_YEAR"
        }
    }
}
