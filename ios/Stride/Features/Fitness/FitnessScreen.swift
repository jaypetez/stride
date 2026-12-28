import StrideEngine
import SwiftUI

/// Accessibility identifiers of the Fitness cards the metric pages reuse, shared with the UI tests.
enum FitnessID {
    static let intensity = "fitness.intensity"
    static let vdot = "fitness.vdot"
    static let vdotChart = "fitness.vdot.chart"
    static let vdotTable = "fitness.vdot.table"
    static let vdotTableRows = "fitness.vdot.tableRows"
    static let calendar = "fitness.calendar"
    static let zones = "fitness.zones"
}

/// The Fitness destination: the Progress hub over the app's database, loaded when it appears and again after a sync,
/// an import, a pull to refresh, a new check-in answer or a new day (a demo switch shows when the tab appears again).
struct FitnessRoute: View {
    let title: String
    private let model = ProgressModel.live
    private let review = HubReviews.live

    init(title: String = Route.fitness.title) {
        self.title = title
    }

    var body: some View {
        FitnessScreen(model: model, review: review, title: title)
            .task { await model.load() }
            .task { await review.loadIfOld() }
            .refreshable {
                await model.load()
                await review.load()
            }
            .reloadsOnDataChange { await model.load() }
            .reloadsOnDataChange { await review.load() }
    }
}

/// Fitness as the Progress hub (docs/design/progress.md; Android `ProgressHubScreen`): the hero over the engine's
/// metric tiles in four groups, each opening its metric's page. On a wide iPad window the hub and the selected metric's
/// page sit side by side (Form until one is picked); elsewhere the page is pushed. Progress's Overview view since
/// NAV-032. Every value, status, change and point comes from the engine; this only lays it out.
struct FitnessScreen: View {
    let model: ProgressModel
    let review: ReviewLoader<HubReview>
    var title = Route.fitness.title
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .background(FloodlitColors.background.color.ignoresSafeArea())
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.fitness.screenID)
    }

    /// The hub and a metric page side by side: a regular-width window wide enough for both.
    private func sideBySide(_ width: CGFloat) -> Bool {
        horizontalSizeClass == .regular && width >= FitnessLayout.sideBySideWidth
    }

    @ViewBuilder private var content: some View {
        switch model.phase {
        case .loading:
            FloodlitPage {
                SkeletonScreen(label: ProgressText.loading, heroHeight: 360)
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(ProgressID.loading)
        case .calculating:
            LoadingState(label: ProgressText.calculating)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        case .failed:
            ErrorState(message: ProgressText.failedMessage, title: ProgressText.failedTitle) {
                Task { await model.retry() }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
        case .ready:
            GeometryReader { proxy in
                if sideBySide(proxy.size.width) {
                    HStack(spacing: 0) {
                        ProgressHubView(model: model, review: review, action: select, showsSelection: true)
                            .frame(width: proxy.size.width * FitnessLayout.hubShare)
                        Divider()
                        MetricDetailView(model: model, id: model.selected, showsName: true, tileAction: select)
                            .id(model.selected)
                    }
                } else {
                    ProgressHubView(model: model, review: review, action: .push)
                }
            }
        }
    }

    /// A tile shows its metric beside the hub.
    private var select: MetricTileAction {
        .select { [model] id in model.selected = id }
    }
}

/// Layout constants of the Fitness tab (points, not training numbers).
enum FitnessLayout {
    static let maxContentWidth: CGFloat = 720
    static let chartHeight: CGFloat = 200
    static let lineWidth: CGFloat = 2
    /// From this width a regular-width window shows the hub and a metric page side by side.
    static let sideBySideWidth: CGFloat = 700
    /// The hub's share of the width beside a metric page.
    static let hubShare: CGFloat = 0.45
}
