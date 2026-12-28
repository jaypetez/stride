import StrideEngine
import SwiftUI

/// The pages under Progress that are not metrics of the engine's list (Android's `MetricDetailRoute.EXTRA_PAGES`).
enum ExtraPage: String, CaseIterable, Sendable {
    case runningLoad
    case durability
}

/// The hub's tile of an ``ExtraPage``, in words.
struct ExtraTile: Equatable {
    let page: ExtraPage
    let words: TileWords
    let spoken: String
    var values: [Double?] = []
    var isInverted = false

    /// A tile that says why it has nothing to show.
    init(_ page: ExtraPage, name: String, empty: String, isLoading: Bool = false) {
        self.page = page
        words = TileWords(name: name, empty: empty)
        spoken = (isLoading ? [name, empty] : [name, ProgressText.noData, empty]).joined(separator: ", ")
    }

    init(_ page: ExtraPage, words: TileWords, spoken: String, values: [Double?], isInverted: Bool = false) {
        self.page = page
        self.words = words
        self.spoken = spoken
        self.values = values
        self.isInverted = isInverted
    }
}

/// An ``ExtraTile`` that opens its page. It always covers the hub: only a metric's page stands beside it on iPad.
struct ExtraTileLink: View {
    let tile: ExtraTile
    let isWide: Bool

    var body: some View {
        NavigationLink(value: Route.metric(id: tile.page.rawValue)) {
            TileFace(words: tile.words, values: tile.values, isInverted: tile.isInverted, isWide: isWide)
        }
        .buttonStyle(.floodlitPress)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(tile.spoken)
        .accessibilityHint(ProgressText.opensDetails)
        .accessibilityAddTraits(.isButton)
        .accessibilityIdentifier(ProgressID.tile(tile.page))
    }
}

/// What the hub shows of the pages opened from it: this week in one line, running load and long-run durability. It loads
/// beside the metrics, so that they never wait for the long runs' streams.
struct HubReview: Sendable {
    let weekHeadline: String
    let load: RunningLoadTile
    let durability: DurabilityPage

    init(_ rows: ReviewSnapshot) throws {
        weekHeadline = try rows.week(nil).review.headline
        load = try rows.session.runningLoadTile()
        durability = try rows.durability()
    }
}

/// The hub's own copy of ``HubReview``, kept for the app session as ``ProgressModel/live`` is.
@MainActor
enum HubReviews {
    static let live = loader(.live)

    static func loader(_ source: FitnessSource) -> ReviewLoader<HubReview> {
        ReviewLoader(source: source) { try HubReview($0) }
    }
}

extension ReviewLoader<HubReview> {
    /// The week card's line.
    var weekText: String {
        page?.weekHeadline ?? (phase == .failed ? ProgressText.failedMessage : WeekText.cardLoading)
    }

    /// The tile that ends `group`; nil for a group without one.
    func tile(in group: MetricGroup) -> ExtraTile? {
        switch group {
        case .formLoad: page.map { RunningLoadText.tile($0.load) } ?? waiting(.runningLoad, RunningLoadText.title)
        case .performance: page.map { DurabilityText.tile($0.durability) } ?? waiting(.durability, DurabilityText.title)
        case .body, .history: nil
        }
    }

    private func waiting(_ extra: ExtraPage, _ name: String) -> ExtraTile {
        guard phase != .failed else { return ExtraTile(extra, name: name, empty: ProgressText.failedMessage) }
        let words = extra == .durability ? DurabilityText.reading : ProgressText.loading
        return ExtraTile(extra, name: name, empty: words, isLoading: true)
    }
}

/// This week in one line, opening the week review.
struct WeekCard: View {
    let text: String

    var body: some View {
        NavigationLink(value: Route.week()) {
            RowGroup {
                LinkRowLabel(WeekText.cardTitle, subtitle: text)
            }
        }
        .buttonStyle(.floodlitPress)
        .accessibilityIdentifier(ProgressID.week)
    }
}
