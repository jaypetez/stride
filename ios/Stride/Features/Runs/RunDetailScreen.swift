import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the tests.
enum RunDetailID {
    static let askCoach = "run.askCoach"
    static let route = "run.route"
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
        RunDetailView(load: load, embedded: embedded) {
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

/// The detail for a loaded (or loading, missing or failed) activity.
struct RunDetailView: View {
    let load: RunsLoad<RunDetailModel?>
    var embedded = false
    var onRetry: () -> Void = {}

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

    private func details(_ model: RunDetailModel) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                if embedded {
                    Text(model.name)
                        .font(StrideFont.display(TypeScale.xLarge))
                        .foregroundStyle(BrandColors.text.color)
                        .accessibilityAddTraits(.isHeader)
                        .padding(.horizontal, Spacing.step5)
                        .padding(.top, Spacing.step4)
                }
                RunDetailContent(model: model)
            }
        }
    }
}

/// The detail's cards, top to bottom, as Android orders them.
struct RunDetailContent: View {
    let model: RunDetailModel
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step4) {
            Text(model.subtitle)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.textMuted.color)
            tiles
            if let route = model.route {
                RouteCard(route: route)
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

    /// Three stats a row, one a row at the accessibility text sizes.
    private var tiles: some View {
        let columns = dynamicTypeSize.isAccessibilitySize ? 1 : 3
        return LazyVGrid(
            columns: Array(repeating: GridItem(.flexible(), spacing: Spacing.step3, alignment: .top), count: columns),
            alignment: .leading, spacing: Spacing.step3
        ) {
            ForEach(model.tiles) { tile in
                StatTile(label: tile.label, value: tile.value, unit: tile.unit, icon: tile.icon)
            }
        }
    }
}
