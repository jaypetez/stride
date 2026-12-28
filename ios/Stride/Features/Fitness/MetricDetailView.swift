import StrideEngine
import SwiftUI

/// A metric's page pushed on the Progress stack (`Route.metric(id:)`): it reads the app's shared hub, and loads it when
/// it is not there yet or older than the day or the last answer to "How do you feel?".
struct MetricDetailRoute: View {
    let id: String
    private let model = ProgressModel.live

    var body: some View {
        if let metric = MetricId(rawValue: id) {
            MetricDetailScreen(model: model, id: metric)
                .task { await model.loadIfOld() }
                .reloadsOnDataChange { await model.load() }
        } else if let extra = ExtraPage(rawValue: id) {
            switch extra {
            case .runningLoad: RunningLoadRoute()
            case .durability: DurabilityRoute()
            }
        } else {
            ErrorState(message: ProgressText.notFound)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(FloodlitColors.background.color.ignoresSafeArea())
        }
    }
}

/// A metric's page as its own screen: the metric's name in the navigation bar over ``MetricDetailView``.
struct MetricDetailScreen: View {
    let model: ProgressModel
    let id: MetricId
    var scrubber = ChartScrubber()

    var body: some View {
        MetricDetailView(model: model, id: id, scrubber: scrubber)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .background(FloodlitColors.background.color.ignoresSafeArea())
            .navigationTitle(model.name(id))
            .navigationBarTitleDisplayMode(.inline)
    }
}

/// One metric's page (docs/design/progress.md §3; Android `MetricDetailScreen`): the headline as on the tile, the
/// range switch, the engine's chart for that range, "What it means", the Fitness cards that belong to the metric, how
/// Stride works it out with a link to the Methods page, the related metrics' tiles and "Ask the coach about this".
/// While a check-in stops training, a page of paces or race times has the stop as its headline, and no chart.
struct MetricDetailView: View {
    let model: ProgressModel
    let id: MetricId
    /// The page's own heading with the metric's name, when no navigation bar shows it (beside the hub on iPad).
    let showsName: Bool
    /// How a related tile opens its metric.
    let tileAction: MetricTileAction
    @State private var scrubber: ChartScrubber

    init(
        model: ProgressModel, id: MetricId, showsName: Bool = false, tileAction: MetricTileAction = .push,
        scrubber: ChartScrubber = ChartScrubber()
    ) {
        self.model = model
        self.id = id
        self.showsName = showsName
        self.tileAction = tileAction
        _scrubber = State(initialValue: scrubber)
    }

    var body: some View {
        Group {
            if let page = model.page(id) {
                GeometryReader { proxy in
                    content(page, width: ProgressPage.contentWidth(proxy.size.width))
                }
                // Another range or newer data has other days: the picked one is not among them.
                .onChange(of: page.detail) {
                    scrubber.index = nil
                }
            } else if model.phase == .loading || model.phase == .calculating {
                FloodlitPage {
                    SkeletonScreen(label: ProgressText.loading)
                }
            } else {
                ErrorState(message: ProgressText.failedMessage, title: ProgressText.failedTitle) {
                    Task { await model.retry() }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(ProgressID.page(id))
    }

    private var name: String { model.name(id) }
    /// The page of the weeks on plan: a count and its rule, without a chart to fill, a target or the coach.
    private var isWeeks: Bool { id == .streak }

    private func content(_ page: MetricPageState, width: CGFloat) -> some View {
        FloodlitPage {
            if showsName {
                Text(name)
                    .font(StrideFont.body(TypeScale.xLarge, weight: .semiBold))
                    .foregroundStyle(FloodlitColors.text.color)
                    .accessibilityAddTraits(.isHeader)
            }
            MetricHeadline(page: page, name: name, formatter: model.formatter, scrubber: scrubber)
            // Nothing to look back over while the headline says that training is stopped.
            if !page.isStopped && !isWeeks {
                MetricRangeSwitch(page: id.rawValue, selected: page.range) { range in
                    model.select(range, for: id)
                }
            }
            if let chart = page.page.chart, !isWeeks {
                MetricDetailChart(
                    detail: page.detail, chart: chart, formatter: model.formatter, name: name,
                    rangeSpoken: ProgressText.range(page.range).spoken, scrubber: scrubber)
            }
            if let explanation = page.page.explanation, !isWeeks {
                MetricSection(title: ProgressText.meansHeading, text: explanation)
            }
            if id == .loadRatio || id == .fatigue {
                NavigationLink(value: Route.metric(id: ExtraPage.runningLoad.rawValue)) {
                    Text(ProgressText.seeRunningLoad)
                }
                .buttonStyle(.floodlit(.text))
                .accessibilityIdentifier(ProgressID.seeRunningLoad(id))
            }
            if let cards = page.cards {
                MetricFitnessCards(
                    id: id, cards: cards, isStopped: model.isStopped,
                    weeks: isWeeks ? nil : WeeksOnPlanText.text(model.weeks, formatter: model.formatter))
            }
            sections(page, width: width)
        }
    }

    @ViewBuilder private func sections(_ page: MetricPageState, width: CGFloat) -> some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            MetricSection(title: ProgressText.methodHeading, text: isWeeks ? WeeksOnPlanText.method : page.page.method)
            if let anchor = isWeeks ? WeeksOnPlanText.methodsAnchor : page.detail.methodsAnchor {
                NavigationLink(value: Route.methods(anchor: anchor)) {
                    Text(ProgressText.readMethod)
                }
                .buttonStyle(.floodlit(.text))
                .accessibilityIdentifier(ProgressID.methods(id))
            }
        }
        if !page.related.isEmpty {
            VStack(alignment: .leading, spacing: FloodlitSpacing.medium) {
                SectionHeader(ProgressText.relatedHeading)
                ProgressTileGrid(tiles: page.related, model: model, action: tileAction, width: width)
            }
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(ProgressID.related(id))
        }
        // The coach about this metric, with the page's own numbers over the range it shows (NAV-033).
        if !isWeeks {
            NavigationLink(value: Route.coach(metric: id.rawValue, range: page.range.rawValue)) {
                Text(ProgressText.askCoach)
                    .frame(maxWidth: .infinity)
            }
            .buttonStyle(.floodlit(.tonal))
            .accessibilityIdentifier(ProgressID.askCoach(id))
        }
    }
}

/// What the headline says: today's value with its status and change, or the day picked on the chart.
struct MetricHeadlineWords: Equatable {
    /// Why there is no value at all: the engine's empty reason, or that training is stopped.
    let empty: String?
    let value: String
    let unit: String?
    /// Today's status word, or the picked day's date.
    let status: String?
    /// The change, or how to get back from the picked day.
    let detail: String?
    let spoken: String

    init(page: MetricPageState, name: String, day index: Int?, formatter: MetricFormatter) {
        let today = page.headline
        empty = today.empty
        guard let index, today.empty == nil, page.detail.series.indices.contains(index) else {
            value = today.value?.text ?? HeroStatWords.noValue
            unit = today.value?.unit
            status = today.status
            detail = today.change?.shown
            spoken = today.spoken
            return
        }
        let day = page.detail.series[index]
        let picked = day.value.map { formatter.value(page.detail.id, $0) }
        value = picked?.text ?? HeroStatWords.noValue
        unit = picked?.unit
        status = FitnessDates.shortDate(day.date)
        detail = ProgressText.pickedDay
        spoken = [name, picked?.spoken ?? FloodlitText.noValue, FitnessDates.shortDate(day.date)]
            .joined(separator: ", ")
    }
}

/// The page's headline, one spoken label. Only this and the chart read the scrubber.
struct MetricHeadline: View {
    let page: MetricPageState
    let name: String
    let formatter: MetricFormatter
    let scrubber: ChartScrubber

    var body: some View {
        let picked = scrubber.picked(of: page.detail.series.count)
        let words = MetricHeadlineWords(page: page, name: name, day: picked, formatter: formatter)
        PageHeadline(
            value: words.value, unit: words.unit, status: words.status,
            tone: picked == nil ? page.detail.headline.tone : .neutral, detail: words.detail, empty: words.empty,
            spoken: words.spoken)
    }
}

/// The answer at the top of a page under Progress: the value, its word and a line under it, read as one.
struct PageHeadline: View {
    let value: String
    var unit: String?
    var status: String?
    var tone: MetricTone = .neutral
    var detail: String?
    /// Stands in place of all of it.
    var empty: String?
    let spoken: String

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
            if let empty {
                Text(empty)
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(FloodlitColors.textMuted.color)
            } else {
                HeroNumber(value: value, unit: unit, size: .display, animatesChanges: false)
                if let status {
                    Text(status)
                        .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                        .foregroundStyle(tone.textColor.color)
                }
                if let detail {
                    Text(detail)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                }
            }
        }
        .fixedSize(horizontal: false, vertical: true)
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spoken)
    }
}

/// A heading of the page over a paragraph.
struct MetricSection: View {
    let title: String
    let text: String

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            SectionHeader(title)
            Text(text)
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(FloodlitColors.text.color)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// The range switch (docs/design/progress.md §4): it filters the page, so it is a group of buttons labelled "Range".
struct MetricRangeSwitch: View {
    /// The page's id, for the test identifiers.
    let page: String
    let selected: MetricRange
    let onSelect: (MetricRange) -> Void

    var body: some View {
        FloodlitSwitch(
            segments: MetricRange.allCases.map { range -> SwitchSegment<MetricRange> in
                let words = ProgressText.range(range)
                return SwitchSegment(
                    value: range, label: words.label, spoken: words.spoken, id: ProgressID.range(page, range))
            },
            selected: selected, groupLabel: ProgressText.rangeLabel, onSelect: onSelect)
    }
}

/// The Fitness cards that belong to a metric (docs/design/progress.md, Android `FitnessCardsFor`): the VDOT
/// progression and race estimates under VDOT and the race estimate, the training calendar under weekly volume and
/// streak, the intensity split and heart-rate zones under intensity, and the pace zones under training paces.
struct MetricFitnessCards: View {
    let id: MetricId
    let cards: FitnessScreenModel
    /// The race page has nothing but the stop then; the steps stay on the VDOT page.
    var isStopped = false
    /// The weeks on plan, for the calendar.
    var weeks: MetricTileText?

    var body: some View {
        switch id {
        case .vdot:
            if let vdot = cards.vdot { VdotCard(card: vdot, isStopped: isStopped) }
        case .racePrediction:
            if let vdot = cards.vdot, !isStopped { VdotCard(card: vdot) }
        case .weeklyVolume, .streak:
            if let calendar = cards.calendar { TrainingCalendarCard(card: calendar, weeks: weeks) }
        case .intensity:
            if let intensity = cards.intensity { IntensityCard(card: intensity) }
            if let zones = cards.zones, !zones.hr.isEmpty { FitnessZonesCard(card: zones, shows: .heartRate) }
        case .trainingPaces:
            if let zones = cards.zones, !zones.pace.isEmpty { FitnessZonesCard(card: zones, shows: .pace) }
        case .form, .fitness, .fatigue, .loadRatio, .restingHr, .hrv, .sleep:
            EmptyView()
        }
    }
}
