import StrideEngine
import SwiftUI

/// A metric's page pushed on the Fitness stack (`Route.metric(id:)`): it reads the app's shared hub, loading it
/// first when the page was restored before the hub ever appeared.
struct MetricDetailRoute: View {
    let id: String
    private let model = ProgressModel.live

    var body: some View {
        if let metric = MetricId(rawValue: id) {
            MetricDetailScreen(model: model, id: metric)
                .task {
                    if model.phase == .loading {
                        await model.load()
                    }
                }
        } else {
            FitnessMessage(title: ProgressText.notFound, message: nil)
        }
    }
}

/// A metric's page as its own screen: the metric's name in the navigation bar over ``MetricDetailView``.
struct MetricDetailScreen: View {
    let model: ProgressModel
    let id: MetricId

    var body: some View {
        MetricDetailView(model: model, id: id)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .background(BrandColors.background.color.ignoresSafeArea())
            .navigationTitle(ProgressText.name(id, race: model.formatter.race))
            .navigationBarTitleDisplayMode(.inline)
    }
}

/// One metric's page (docs/design/progress.md §3; Android `MetricDetailScreen`): the headline as on the tile, the
/// range switch and the engine's series for that range, the Fitness cards that belong to the metric, "What it means"
/// from the engine's template, how Stride works it out with a link to the Methods page (hidden without an anchor),
/// the related metrics' tiles and "Ask the coach about this".
struct MetricDetailView: View {
    let model: ProgressModel
    let id: MetricId
    /// The page's own heading with the metric's name, when no navigation bar shows it (beside the hub on iPad).
    var showsName = false
    /// How a related tile opens its metric.
    var tileAction: MetricTileAction = .push
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        Group {
            if let page = model.page(id) {
                GeometryReader { proxy in
                    content(page, width: proxy.size.width)
                }
            } else if model.phase == .loading {
                FitnessMessage(title: ProgressText.loading, message: nil, showsProgress: true)
            } else {
                FitnessMessage(
                    title: ProgressText.failedTitle, message: ProgressText.failedMessage,
                    retry: { Task { await model.retry() } })
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(ProgressID.page(id))
    }

    private var name: String { ProgressText.name(id, race: model.formatter.race) }

    private func content(_ page: MetricPage, width: CGFloat) -> some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.step4) {
                if showsName {
                    Text(name)
                        .font(StrideFont.body(TypeScale.xLarge, weight: .semiBold))
                        .foregroundStyle(BrandColors.text.color)
                        .accessibilityAddTraits(.isHeader)
                }
                MetricHeadline(text: page.headline, tone: page.detail.headline.tone)
                MetricRangeSwitch(id: id, selected: page.range) { range in
                    model.select(range, for: id)
                }
                MetricChartSection(
                    detail: page.detail, formatter: model.formatter, name: name,
                    rangeSpoken: ProgressText.range(page.range).spoken,
                    wide: width >= ProgressTileGrid.mediumWidth)
                if let cards = page.cards {
                    MetricFitnessCards(id: id, cards: cards)
                }
                sections(page)
            }
            .padding(.horizontal, ProgressPage.sidePadding(width: width))
            .padding(.vertical, Spacing.step3)
            .frame(maxWidth: FitnessLayout.maxContentWidth, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
    }

    @ViewBuilder private func sections(_ page: MetricPage) -> some View {
        MetricSectionHeading(text: ProgressText.meansHeading)
        if let text = page.explanation ?? page.headline.empty {
            MetricBodyText(text: text)
        }
        MetricSectionHeading(text: ProgressText.methodHeading)
        if let method = page.method {
            MetricBodyText(text: method)
        }
        if let anchor = page.detail.methodsAnchor {
            NavigationLink(value: Route.methods(anchor: anchor)) {
                Text(ProgressText.readMethod)
            }
            .buttonStyle(.strideText)
            .accessibilityIdentifier(ProgressID.methods(id))
        }
        if !page.related.isEmpty {
            MetricSectionHeading(text: ProgressText.relatedHeading)
            ProgressTileGrid(oneColumn: dynamicTypeSize.isAccessibilitySize) {
                ForEach(page.related, id: \.id) { tile in
                    MetricTileControl(tile: tile, formatter: model.formatter, action: tileAction)
                }
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(ProgressID.related(id))
        }
        // The coach reads its own engine facts; opening it about this one metric is NAV-021's.
        NavigationLink(value: Route.coach(activityId: nil)) {
            Text(ProgressText.askCoach)
                .frame(maxWidth: .infinity)
        }
        .buttonStyle(.strideOutlined)
        .padding(.top, Spacing.step4)
        .accessibilityIdentifier(ProgressID.askCoach(id))
    }
}

/// The page's headline: the tile's parts at the larger sizes, one spoken label; the empty reason when the metric has
/// no data.
struct MetricHeadline: View {
    let text: MetricTileText
    let tone: MetricTone

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step1) {
            if let empty = text.empty {
                MetricBodyText(text: empty, muted: true)
            } else {
                MetricValueLine(
                    value: text.value, valueFont: StrideFont.display(TypeScale.display),
                    unitFont: StrideFont.body(TypeScale.large))
                if let status = text.status {
                    Text(status)
                        .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                        .foregroundStyle(tone.textColor.color)
                }
                if let change = text.change {
                    Text(change.shown)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(BrandColors.textMuted.color)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(text.spoken)
    }
}

/// A page section's heading (type.xl semibold), a heading for assistive technology.
struct MetricSectionHeading: View {
    let text: String

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.xLarge, weight: .semiBold))
            .foregroundStyle(BrandColors.text.color)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.top, Spacing.step4)
            .accessibilityAddTraits(.isHeader)
    }
}

/// A paragraph of the page.
struct MetricBodyText: View {
    let text: String
    var muted = false

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle((muted ? BrandColors.textMuted : BrandColors.text).color)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// The range switch (docs/design/progress.md §4): four equal segments in a track, the selected one filled, bold and
/// announced as selected; it filters the page, so it is a group of buttons labelled "Range".
struct MetricRangeSwitch: View {
    let id: MetricId
    let selected: MetricRange
    let onSelect: (MetricRange) -> Void

    var body: some View {
        HStack(spacing: Spacing.step1) {
            ForEach(MetricRange.allCases, id: \.self) { range in
                segment(range)
            }
        }
        .padding(Spacing.step1)
        .background(BrandColors.surface.color, in: RoundedRectangle(cornerRadius: Radius.medium))
        .overlay {
            RoundedRectangle(cornerRadius: Radius.medium)
                .strokeBorder(BrandColors.border.color, lineWidth: 1)
        }
        .accessibilityElement(children: .contain)
        .accessibilityLabel(ProgressText.rangeLabel)
    }

    private func segment(_ range: MetricRange) -> some View {
        let isSelected = range == selected
        let words = ProgressText.range(range)
        return Button {
            onSelect(range)
        } label: {
            Text(words.label)
                .font(StrideFont.body(TypeScale.small, weight: isSelected ? .semiBold : .regular))
                .foregroundStyle((isSelected ? BrandColors.text : BrandColors.textMuted).color)
                .frame(maxWidth: .infinity, minHeight: Spacing.step10)
                .background(
                    isSelected ? BrandColors.surfaceRaised.color : Color.clear,
                    in: RoundedRectangle(cornerRadius: Radius.small)
                )
                .contentShape(Rectangle())
                // A pointer over the range lifts it (IOS-060).
                .hoverEffect(.highlight)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(words.spoken)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
        .accessibilityIdentifier(ProgressID.range(id, range))
    }
}

/// The Fitness cards that belong to a metric (docs/design/progress.md, iOS tab map): the PMC under form, fitness and
/// fatigue, the ACWR under the load ratio, resting HR under resting HR, the VDOT progression and race estimates
/// under VDOT and the race estimate, the training calendar under weekly volume and streak, the intensity split and
/// zones under intensity, and the zones under training paces.
struct MetricFitnessCards: View {
    let id: MetricId
    let cards: FitnessScreenModel

    var body: some View {
        switch id {
        case .form, .fitness, .fatigue:
            if let pmc = cards.pmc { PmcCard(card: pmc) }
        case .loadRatio:
            if let acwr = cards.acwr { AcwrCard(card: acwr) }
        case .restingHr:
            if let restingHr = cards.restingHr { RestingHrCard(card: restingHr) }
        case .vdot, .racePrediction:
            if let vdot = cards.vdot { VdotCard(card: vdot) }
        case .weeklyVolume, .streak:
            if let calendar = cards.calendar { TrainingCalendarCard(card: calendar) }
        case .intensity:
            if let intensity = cards.intensity { IntensityCard(card: intensity) }
            if let zones = cards.zones { FitnessZonesCard(card: zones) }
        case .trainingPaces:
            if let zones = cards.zones { FitnessZonesCard(card: zones) }
        case .hrv, .sleep:
            EmptyView()
        }
    }
}
