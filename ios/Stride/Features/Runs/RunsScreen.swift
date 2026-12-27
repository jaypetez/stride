import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the tests; the filters' are Android's tags
/// (docs/design/revamp/TESTTAGS.md).
enum RunsID {
    static let list = "runs.list"
    static let retry = "runs.retry"
    static let importFit = "runs.import"

    static func row(_ activityId: Int64) -> String { "runs.row.\(activityId)" }
    static func filter(_ key: String) -> String { "progress.runs.filter.\(key)" }
}

/// Runs (IOS-042, IOS-131, Android `ActivitiesScreen`): every synced activity, newest first, by month with its totals,
/// and the filters that would change the list. Progress's Runs view since NAV-032, under the Progress title. On regular
/// width it is a list-detail split (IOS-060): the list on the left, the selected run on the right.
struct RunsScreen: View {
    let title: String
    @Environment(\.runsContext) private var context
    @Environment(AppNavigation.self) private var navigation: AppNavigation?
    @State private var list = NewestLoad<RunsListModel>()
    /// The run shown beside the list on regular width.
    @State private var selection: Int64?
    /// The filter without a window's navigation (previews).
    @State private var fallback = RunsFilterModel.everything

    init(title: String = Route.activities.title) {
        self.title = title
    }

    var body: some View {
        RunsLayout(
            load: list.state, title: title, filter: filter, selection: $selection,
            onRetry: { Task { await reload() } },
            detail: { activityId in
                RunDetailScreen(activityId: activityId, embedded: true)
            }
        )
        .task { await reload() }
        // An import from the toolbar or a finished sync leaves Runs on screen, so `.task` would not run again.
        .reloadsOnDataChange { await reload() }
    }

    /// The window keeps the filter, so it is still there when the runner comes back to the list.
    private var filter: Binding<String> {
        guard let navigation else { return $fallback }
        return Bindable(navigation).runsFilter
    }

    private func reload() async {
        let context = context
        await list.load { try RunsLoader.list(context: context) }
    }
}

/// The runs list for a loaded (or loading, or failed) model. With a `selection`, its rows select a run for the
/// detail beside it (regular width, IOS-060), and the arrow keys move the selection; without, each row opens its run.
struct RunsListView: View {
    let load: RunsLoad<RunsListModel>
    var title = Route.activities.title
    /// The picked filter's key.
    @Binding var filter: String
    var selection: Binding<Int64?>?
    var onRetry: () -> Void = {}
    /// The window's FIT import (IOS-034); absent in previews and snapshots, which then show no import button.
    @Environment(ImportCenter.self) private var importCenter: ImportCenter?

    var body: some View {
        content
            .background(FloodlitColors.background.color.ignoresSafeArea())
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                // Races and records are Progress's Records view since NAV-032, so the trophy button is gone.
                if let importCenter {
                    ToolbarItem(placement: .primaryAction) {
                        Button {
                            importCenter.isPicking = true
                        } label: {
                            Image(systemName: "square.and.arrow.down")
                                .foregroundStyle(FloodlitColors.action.color)
                        }
                        .disabled(importCenter.isImporting)
                        .accessibilityLabel(ImportText.button)
                        .accessibilityIdentifier(RunsID.importFit)
                    }
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.activities.screenID)
    }

    @ViewBuilder private var content: some View {
        switch load {
        case .loading:
            FloodlitPage { SkeletonScreen(label: RunsListText.loading, cards: 4, heroHeight: Spacing.step10) }
        case .failed:
            FloodlitPage {
                ErrorState(
                    message: RunsListText.loadErrorMessage, title: RunsListText.loadErrorTitle, onRetry: onRetry)
            }
        case .loaded(let model):
            if let shown = model.filter(filter) {
                list(shown, of: model.filters)
            } else {
                FloodlitPage { EmptyState(title: RunsListText.emptyTitle, message: RunsListText.emptyMessage) }
            }
        }
    }

    private func list(_ shown: RunsFilterModel, of filters: [RunsFilterModel]) -> some View {
        rows(shown, of: filters)
            .listStyle(.plain)
            .scrollContentBackground(.hidden)
            // Where the system fills a selected row itself, it does so in the row's own colour.
            .tint(FloodlitColors.accentContainer.color)
            .accessibilityIdentifier(RunsID.list)
    }

    /// A `List` builds only the rows on the screen, so years of runs open as fast as a month.
    @ViewBuilder private func rows(_ shown: RunsFilterModel, of filters: [RunsFilterModel]) -> some View {
        if let selection {
            List(selection: selection) {
                chips(shown, of: filters)
                months(shown) { row in
                    RunRow(row: row, isSelected: selection.wrappedValue == row.id)
                        .tag(row.id as Int64?)
                }
            }
        } else {
            List {
                chips(shown, of: filters)
                months(shown) { row in
                    NavigationLink(value: Route.activityDetail(activityId: row.id)) {
                        RunRow(row: row)
                    }
                }
            }
        }
    }

    @ViewBuilder private func chips(_ shown: RunsFilterModel, of filters: [RunsFilterModel]) -> some View {
        if filters.count > 1 {
            ChoiceChips(
                filters.map { SwitchSegment(value: $0.id, label: $0.label, id: RunsID.filter($0.id)) },
                selected: shown.id, groupLabel: RunsListText.filters
            ) { picked in
                filter = picked
            }
            .listRowInsets(
                EdgeInsets(
                    top: FloodlitSpacing.medium, leading: FloodlitSpacing.screen, bottom: FloodlitSpacing.small,
                    trailing: FloodlitSpacing.screen)
            )
            .listRowSeparator(.hidden)
            .listRowBackground(FloodlitColors.background.color)
            .selectionDisabled()
        }
    }

    private func months<Row: View>(
        _ shown: RunsFilterModel, @ViewBuilder row content: @escaping (RunRowModel) -> Row
    ) -> some View {
        ForEach(shown.months) { month in
            Section {
                ForEach(month.rows) { row in
                    content(row)
                        .listRowInsets(RunRowSurface.insets)
                        .listRowSeparator(.hidden)
                        .listRowBackground(
                            RunRowSurface(
                                isFirst: row.id == month.rows.first?.id, isLast: row.id == month.rows.last?.id,
                                isSelected: selection?.wrappedValue == row.id)
                        )
                        .accessibilityIdentifier(RunsID.row(row.id))
                }
            } header: {
                RunsMonthHeader(month: month)
            }
        }
    }
}

/// A month's header in the runs list: "November 2026" and its totals, on one line where they fit.
struct RunsMonthHeader: View {
    let month: RunsMonthSection

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(alignment: .firstTextBaseline, spacing: FloodlitSpacing.medium) {
                title
                Spacer(minLength: 0)
                totals
            }
            VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                title
                totals
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.horizontal, FloodlitSpacing.screen + FloodlitSpacing.xSmall)
        .padding(.top, FloodlitSpacing.large)
        .padding(.bottom, FloodlitSpacing.small)
        .ownHeight()
        .background(FloodlitColors.background.color)
        .listRowInsets(EdgeInsets())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("\(month.title), \(month.totals)")
        .accessibilityAddTraits(.isHeader)
    }

    private var title: some View {
        Text(month.title)
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .foregroundStyle(FloodlitColors.text.color)
    }

    private var totals: some View {
        Text(month.totals)
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(FloodlitColors.textMuted.color)
    }
}

/// What a row is drawn on: a month's rows read as one card, with a hairline of page between them. The selected row is
/// filled and has a bar at its start, as a `LinkRow`.
private struct RunRowSurface: View {
    let isFirst: Bool
    let isLast: Bool
    let isSelected: Bool

    /// The row's text stays clear of the card's edges.
    static let insets = EdgeInsets(
        top: 0, leading: FloodlitSpacing.screen + FloodlitSpacing.medium, bottom: FloodlitSpacing.xxSmall,
        trailing: FloodlitSpacing.screen + FloodlitSpacing.medium)

    var body: some View {
        let top = isFirst ? FloodlitRadius.xLarge : FloodlitSpacing.xSmall
        let bottom = isLast ? FloodlitRadius.xLarge : FloodlitSpacing.xSmall
        UnevenRoundedRectangle(
            topLeadingRadius: top, bottomLeadingRadius: bottom, bottomTrailingRadius: bottom, topTrailingRadius: top
        )
        .fill((isSelected ? FloodlitColors.accentContainer : FloodlitColors.surface).color)
        .overlay(alignment: .leading) {
            if isSelected {
                Capsule(style: .circular)
                    .fill(FloodlitColors.onAccentContainer.color)
                    .frame(width: 4)
                    .padding(.vertical, FloodlitSpacing.medium)
                    .padding(.leading, FloodlitSpacing.xSmall)
            }
        }
        .padding(.horizontal, FloodlitSpacing.screen)
        .padding(.bottom, FloodlitSpacing.xxSmall)
        .background(FloodlitColors.background.color)
    }
}

/// One run: its route (or its sport's icon), the name, the distance with time and pace, the day, and the words "Race"
/// and "Plan: Done" where they apply. Under each other at the accessibility text sizes. VoiceOver reads it as one.
struct RunRow: View {
    let row: RunRowModel
    var isSelected = false

    private var ink: Color {
        (isSelected ? FloodlitColors.onAccentContainer : FloodlitColors.text).color
    }

    private var quietInk: Color {
        (isSelected ? FloodlitColors.onAccentContainer : FloodlitColors.textMuted).color
    }

    var body: some View {
        SideBySide(alignment: .center, spacing: FloodlitSpacing.large) {
            if let thumbnail = row.thumbnail {
                RunThumbnail(drawing: thumbnail)
            } else {
                SportTile(sport: row.sport)
            }
            words
        }
        .padding(.vertical, FloodlitSpacing.medium)
        .contentShape(Rectangle())
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(row.spoken)
        .accessibilityHint(RunsListText.opensRun)
        .accessibilityAddTraits(isSelected ? [.isButton, .isSelected] : .isButton)
    }

    private var words: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
            Text(row.name)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle(ink)
            FlowRows(spacing: FloodlitSpacing.small) {
                Text([row.lead, row.leadUnit].compactMap { $0 }.joined(separator: "\u{00A0}"))
                    .font(StrideFont.display(NumeralScale.row, weight: .semiBold))
                    .foregroundStyle(ink)
                if let rest = row.rest {
                    UnitText(rest)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(quietInk)
                }
            }
            Text(row.when)
                .font(StrideFont.body(TypeScale.xSmall))
                .foregroundStyle(quietInk)
            if row.isRace || row.session != nil {
                FlowRows(spacing: FloodlitSpacing.small) {
                    if row.isRace {
                        LeanTag(text: RunsListText.race)
                    }
                    if let session = row.session {
                        StatusPill(text: session)
                    }
                }
                .padding(.top, FloodlitSpacing.xSmall)
            }
        }
        .multilineTextAlignment(.leading)
        .frame(maxWidth: .infinity, alignment: .leading)
        .ownHeight()
    }
}

/// A run's route in the list (MAP-022, Android's `RouteThumbnail`): the engine's simplified, trimmed line, already
/// projected into this box, stroked offline. No tiles, no network. Decorative: the row's text describes the run.
struct RunThumbnail: View {
    let drawing: RouteDrawing

    var body: some View {
        Canvas { [drawing] context, _ in
            var line = Path()
            line.addLines(drawing.points)
            context.stroke(
                line, with: .color(RouteColors.line.color),
                style: StrokeStyle(lineWidth: 2.5, lineCap: .round, lineJoin: .round))
        }
        .frame(width: RunThumbnailBox.size, height: RunThumbnailBox.size)
        .background(FloodlitColors.surfaceRaised.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.medium))
        .accessibilityHidden(true)
    }
}

/// The sport's icon, where a run has no route to draw.
struct SportTile: View {
    let sport: String

    var body: some View {
        GlyphImage(Self.icon(sport), size: 28)
            .foregroundStyle(FloodlitColors.textMuted.color)
            .frame(minWidth: RunThumbnailBox.size, minHeight: RunThumbnailBox.size)
            .background(FloodlitColors.surfaceRaised.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.medium))
            .accessibilityHidden(true)
    }

    /// Android's `SportType.icon`, with the system's symbols for what the brand has none for.
    static func icon(_ sport: String) -> StrideGlyph {
        switch sport {
        case "RUN": .brand(.personSimpleRun)
        case "TRAIL_RUN": .brand(.mountains)
        case "TREADMILL_RUN": .brand(.sneakerMove)
        case "WALK": .system("figure.walk")
        case "HIKE": .system("figure.hiking")
        case "CYCLE": .system("figure.outdoor.cycle")
        case "SWIM": .system("figure.pool.swim")
        case "STRENGTH": .system("dumbbell.fill")
        default: .brand(.pulse)
        }
    }
}

/// The box the engine projects a thumbnail into, in points (Android's 64 dp).
enum RunThumbnailBox {
    static let size: Double = 64
    static let padding: Double = 8
}

#Preview("Runs") {
    NavigationStack {
        RunsListView(load: .loaded(RunsListModel()), filter: .constant(RunsFilterModel.everything))
    }
}
