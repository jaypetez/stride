import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the tests.
enum RunDetailID {
    static let askCoach = "run.askCoach"
    static let route = "run.route"
    static let openMap = "run.openMap"
    static let attribution = "run.attribution"
}

/// One activity (IOS-042, Android `ActivityDetailScreen`): stats, route, load, HR and pace over time, HR zones,
/// splits and efficiency, then the coach and the data's source. `embedded` is the detail beside the Runs list on
/// regular width (IOS-060): the list keeps the navigation title, and the run's name heads the detail instead.
struct RunDetailScreen: View {
    let activityId: Int64
    var embedded = false
    @Environment(\.runsContext) private var context
    @State private var load = RunsLoad<RunDetailModel?>.loading

    var body: some View {
        RunDetailView(load: load, embedded: embedded, asksFeel: true) {
            Task { await reload() }
        }
        .task(id: activityId) { await reload() }
    }

    private func reload() async {
        let context = context
        let activityId = activityId
        let result = await Task.detached { () -> RunsLoad<RunDetailModel?> in
            guard let model = try? RunsLoader.detail(activityId: activityId, context: context) else {
                return .failed
            }
            return .loaded(model)
        }.value
        load = result
    }
}

/// The detail for a loaded (or loading, missing or failed) activity. "Full-screen map" (MAP-022) covers the screen on
/// iPhone; on iPad it opens beside the stats where there is room for both (`WideLayout`).
struct RunDetailView: View {
    let load: RunsLoad<RunDetailModel?>
    let embedded: Bool
    /// "How did it feel?" is on the page; it reads and stores its own answer.
    let asksFeel: Bool
    let onRetry: () -> Void
    @Environment(\.horizontalSizeClass) private var sizeClass
    @State private var mapOpen: Bool

    init(
        load: RunsLoad<RunDetailModel?>, embedded: Bool = false, asksFeel: Bool = false,
        mapOpen: Bool = false, onRetry: @escaping () -> Void = {}
    ) {
        self.load = load
        self.embedded = embedded
        self.asksFeel = asksFeel
        self.onRetry = onRetry
        _mapOpen = State(initialValue: mapOpen)
    }

    var body: some View {
        if embedded {
            screen
        } else {
            screen
                .navigationTitle(title)
                .navigationBarTitleDisplayMode(.inline)
        }
    }

    private var screen: some View {
        content
            .background(BrandColors.background.color.ignoresSafeArea())
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.activityDetail(activityId: 0).screenID)
    }

    private var title: String {
        if case .loaded(let model?) = load {
            return model.name
        }
        return Route.activityDetail(activityId: 0).title
    }

    @ViewBuilder private var content: some View {
        switch load {
        case .loading:
            ProgressView()
                .frame(maxWidth: .infinity, maxHeight: .infinity)
        case .failed:
            RunsMessage(
                title: "Couldn't load this screen",
                message: "Stride couldn't read your data. It is still on this device; try again.",
                icon: .personSimpleRun, onRetry: onRetry)
        case .loaded(.none):
            RunsMessage(
                title: "Run not found", message: "This activity is no longer on your device.",
                icon: .personSimpleRun)
        case .loaded(let model?):
            details(model)
        }
    }

    @ViewBuilder
    private func details(_ model: RunDetailModel) -> some View {
        if sizeClass == .regular {
            GeometryReader { geometry in
                details(model, sideBySide: WideLayout.splits(sizeClass, width: geometry.size.width))
            }
        } else {
            details(model, sideBySide: false)
        }
    }

    /// The stats, with the open map beside them (`sideBySide`) or covering the screen.
    @ViewBuilder
    private func details(_ model: RunDetailModel, sideBySide: Bool) -> some View {
        if sideBySide, mapOpen, let route = model.route {
            RunDetailSplit(model: model, route: route, embedded: embedded, asksFeel: asksFeel) { mapOpen = false }
        } else {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    if embedded {
                        RunDetailHeading(name: model.name)
                    }
                    RunDetailContent(
                        model: model, onOpenMap: model.route == nil ? nil : { mapOpen = true }, asksFeel: asksFeel)
                }
            }
            .fullScreenCover(isPresented: Binding(get: { mapOpen && !sideBySide }, set: { mapOpen = $0 })) {
                if let route = model.route {
                    RouteMapCover(title: model.name, route: route) { mapOpen = false }
                }
            }
        }
    }
}

/// The run's name at the top of the detail beside the Runs list, whose title keeps the navigation bar.
struct RunDetailHeading: View {
    let name: String

    var body: some View {
        Text(name)
            .font(StrideFont.display(TypeScale.xLarge))
            .foregroundStyle(BrandColors.text.color)
            .accessibilityAddTraits(.isHeader)
            .padding(.horizontal, Spacing.step5)
            .padding(.top, Spacing.step4)
    }
}

/// iPad with the map open and room for two panes: the stats scroll on the leading side, the full map fills the rest.
struct RunDetailSplit: View {
    let model: RunDetailModel
    let route: RouteModel
    var embedded = false
    var asksFeel = false
    var onClose: () -> Void

    var body: some View {
        HStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    if embedded {
                        RunDetailHeading(name: model.name)
                    }
                    RunDetailContent(model: model, showsRoute: false, asksFeel: asksFeel)
                }
            }
            .frame(maxWidth: 440)
            Divider()
            // A map of its own for each run: picking another in the Runs list starts on that run's route.
            RouteFullMap(route: route)
                .id(model.id)
        }
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Button("Close map", action: onClose)
                    .accessibilityIdentifier(RouteFullMapID.close)
            }
        }
    }
}

/// The full-screen map on iPhone: the run's name and "Done" over the map and its controls.
struct RouteMapCover: View {
    let title: String
    let route: RouteModel
    var onClose: () -> Void

    var body: some View {
        NavigationStack {
            RouteFullMap(route: route)
                .ignoresSafeArea(.container, edges: .horizontal)
                .background(BrandColors.background.color.ignoresSafeArea())
                .navigationTitle(title)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Done", action: onClose)
                            .accessibilityIdentifier(RouteFullMapID.close)
                    }
                }
        }
    }
}

/// The detail's cards, top to bottom, as Android orders them.
struct RunDetailContent: View {
    let model: RunDetailModel
    /// Opens the full-screen map from the route card; nil: no button.
    var onOpenMap: (() -> Void)?
    /// False beside the open map on iPad, which already shows the route.
    var showsRoute = true
    var asksFeel = false
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step4) {
            Text(model.subtitle)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
            tiles
            if asksFeel {
                // An answer of its own for each run: picking another in the Runs list never shows the last one's.
                RunFeelCard(activityId: model.id)
                    .id(model.id)
            }
            if showsRoute, let route = model.route {
                RouteCard(route: route, onOpenMap: onOpenMap)
            }
            if let load = model.load {
                LoadCard(load: load)
            }
            if let heartRate = model.heartRate {
                RunChartCard(series: heartRate)
            }
            if let pace = model.pace {
                RunChartCard(series: pace)
            }
            if let zones = model.zones {
                ZonesCard(zones: zones)
            }
            if let splits = model.splits {
                SplitsCard(splits: splits)
            }
            if !model.efficiency.isEmpty {
                EfficiencyCard(rows: model.efficiency)
            }
            NavigationLink(value: Route.coach(activityId: model.id)) {
                Text("Ask the coach about this run")
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.stridePrimary)
            .accessibilityIdentifier(RunDetailID.askCoach)
            Text(RunsText.attribution(source: model.source))
                .font(StrideFont.body(TypeScale.xSmall))
                .foregroundStyle(BrandColors.textMuted.color)
                .padding(.vertical, Spacing.step3)
                .accessibilityIdentifier(RunDetailID.attribution)
        }
        .padding(.horizontal, Spacing.step5)
        .padding(.vertical, Spacing.step3)
    }

    /// Three stats a row where they fit, one a row at the accessibility text sizes.
    private var tiles: some View {
        StatTileGrid(maxColumns: dynamicTypeSize.isAccessibilitySize ? 1 : 3, spacing: Spacing.step3) {
            ForEach(model.tiles) { tile in
                StatTile(label: tile.label, value: tile.value, unit: tile.unit, icon: tile.icon)
            }
        }
    }
}
