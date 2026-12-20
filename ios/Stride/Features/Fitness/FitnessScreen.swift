import StrideEngine
import SwiftUI

/// Accessibility identifiers of the Fitness cards the metric pages reuse, shared with the UI tests.
enum FitnessID {
    static let pmc = "fitness.pmc"
    static let acwr = "fitness.acwr"
    static let restingHr = "fitness.restingHr"
    static let intensity = "fitness.intensity"
    static let vdot = "fitness.vdot"
    static let vdotChart = "fitness.vdot.chart"
    static let vdotTable = "fitness.vdot.table"
    static let vdotTableRows = "fitness.vdot.tableRows"
    static let calendar = "fitness.calendar"
    static let zones = "fitness.zones"
}

/// The Fitness destination: the Progress hub over the app's database, loaded when it appears and again after a
/// sync, an import or a pull to refresh (a demo switch in You shows when the tab appears again).
struct FitnessRoute: View {
    let title: String
    @Environment(SyncController.self) private var sync: SyncController?
    @Environment(ImportCenter.self) private var importCenter: ImportCenter?
    private let model = ProgressModel.live

    init(title: String = Route.fitness.title) {
        self.title = title
    }

    var body: some View {
        FitnessScreen(model: model, title: title)
            .task { await model.load() }
            .refreshable { await model.load() }
            .onChange(of: sync?.progress) { _, progress in
                // A sync (pull, launch or background) changed the data: show it.
                if case .succeeded? = progress {
                    Task { await model.load() }
                }
            }
            .onChange(of: importCenter?.isImporting) { _, importing in
                // A FIT import finished: its runs are in the database.
                if importing == false {
                    Task { await model.load() }
                }
            }
    }
}

/// Fitness as the Progress hub (NAV-031, docs/design/progress.md; Android `ProgressHubScreen`): the engine's metric
/// tiles in four groups, each opening its metric's page. On a wide iPad window the hub and the selected metric's page
/// sit side by side (the first tile's, Form, until one is picked); elsewhere the page is pushed. Progress's Overview
/// view since NAV-032. Every value, status, change and sparkline point comes from the engine; this only lays it out.
struct FitnessScreen: View {
    let model: ProgressModel
    var title = Route.fitness.title
    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    var body: some View {
        content
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .background(BrandColors.background.color.ignoresSafeArea())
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
            FitnessMessage(title: ProgressText.loading, message: nil, showsProgress: true)
                .accessibilityIdentifier(ProgressID.loading)
        case .calculating:
            FitnessMessage(title: ProgressText.calculating, message: nil, showsProgress: true)
        case .failed:
            FitnessMessage(
                title: ProgressText.failedTitle, message: ProgressText.failedMessage,
                retry: { Task { await model.retry() } })
        case .ready:
            GeometryReader { proxy in
                if sideBySide(proxy.size.width) {
                    HStack(spacing: 0) {
                        ProgressHubView(model: model, action: select, showsSelection: true)
                            .frame(width: proxy.size.width * FitnessLayout.hubShare)
                        Divider()
                        MetricDetailView(model: model, id: model.selected, showsName: true, tileAction: select)
                            .id(model.selected)
                    }
                } else {
                    ProgressHubView(model: model, action: .push)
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
    static let smallChartHeight: CGFloat = 160
    static let minimumHitTarget: CGFloat = 44
    static let lineWidth: CGFloat = 2
    /// From this width a regular-width window shows the hub and a metric page side by side.
    static let sideBySideWidth: CGFloat = 700
    /// The hub's share of the width beside a metric page.
    static let hubShare: CGFloat = 0.45
}

/// A full-screen state: loading, calculating or failed (with "Try again").
struct FitnessMessage: View {
    let title: String
    let message: String?
    var showsProgress = false
    var icon: StrideIcon?
    var retry: (() -> Void)?

    var body: some View {
        ScrollView {
            VStack(spacing: Spacing.step4) {
                if showsProgress {
                    ProgressView()
                        .tint(BrandColors.accentText.color)
                }
                if let icon {
                    icon.image
                        .resizable()
                        .scaledToFit()
                        .frame(width: Spacing.step10, height: Spacing.step10)
                        .foregroundStyle(BrandColors.accentText.color)
                        .accessibilityHidden(true)
                }
                Text(title)
                    .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                    .foregroundStyle(BrandColors.text.color)
                    .multilineTextAlignment(.center)
                if let message {
                    Text(message)
                        .font(StrideFont.body(TypeScale.medium))
                        .foregroundStyle(BrandColors.textMuted.color)
                        .multilineTextAlignment(.center)
                }
                if let retry {
                    Button(ProgressText.tryAgain, action: retry)
                        .buttonStyle(StridePrimaryButtonStyle())
                        .accessibilityIdentifier(ProgressID.retry)
                }
            }
            .padding(Spacing.step7)
            .frame(maxWidth: .infinity)
        }
    }
}
