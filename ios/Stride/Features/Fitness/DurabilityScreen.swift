import StrideEngine
import SwiftUI

/// Long-run durability, pushed on the Progress stack.
struct DurabilityRoute: View {
    @State private var loader = ReviewLoader(source: .live) { try $0.durability() }

    var body: some View {
        DurabilityScreen(loader: loader)
            .task { await loader.loadIfOld() }
            .reloadsOnDataChange { await loader.load() }
    }
}

/// Long-run durability (Android `DurabilityScreen`): how much pace per heartbeat was lost late in each comparable long
/// run, where that is heading, the runs that were left out and why, and how far to trust it. Few comparable runs are
/// shown as they are, without a trend.
struct DurabilityScreen: View {
    let loader: ReviewLoader<DurabilityPage>
    @State private var scrubber: ChartScrubber

    init(loader: ReviewLoader<DurabilityPage>, scrubber: ChartScrubber = ChartScrubber()) {
        self.loader = loader
        _scrubber = State(initialValue: scrubber)
    }

    var body: some View {
        LoadedPage(loader: loader) { page in
            if page.points.isEmpty && page.leftOut.isEmpty {
                EmptyState(title: DurabilityText.emptyTitle, message: page.text)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                content(page)
            }
        }
        .navigationTitle(DurabilityText.title)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(ProgressID.page(.durability))
    }

    private func content(_ page: DurabilityPage) -> some View {
        FloodlitPage {
            if !page.points.isEmpty {
                DurabilityTop(page: page, scrubber: scrubber)
                DurabilityChart(page: page, scrubber: scrubber)
            }
            MetricSection(title: ProgressText.meansHeading, text: page.text)
            if !page.points.isEmpty {
                PageRows(title: DurabilityText.compared) {
                    ForEach(Array(page.points.reversed().enumerated()), id: \.offset) { _, point in
                        run(point.activityId, point.date, DurabilityText.loss(point))
                    }
                }
            }
            if page.leftOutCount > 0 {
                PageRows(title: DurabilityText.leftOut, subtitle: DurabilityText.leftOut(count: page.leftOutCount)) {
                    ForEach(Array(page.leftOut.enumerated()), id: \.offset) { _, left in
                        run(left.activityId, left.date, left.text)
                    }
                }
            }
            VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                MetricSection(title: ProgressText.methodHeading, text: DurabilityText.method(weeks: page.blockWeeks))
                PageParagraph(DurabilityText.limits)
                Text(page.caveat)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
                    .fixedSize(horizontal: false, vertical: true)
            }
            AskCoachLink(route: .coach(), id: ProgressID.askCoach(.durability))
        }
        .onChange(of: page.points) {
            scrubber.index = nil
        }
    }

    /// A long run behind the page; it opens its run.
    private func run(_ id: Int64?, _ date: String, _ words: String) -> some View {
        PageRow(
            title: FitnessDates.shortDate(date), subtitle: words, route: id.map { .activityDetail(activityId: $0) },
            hint: DurabilityText.openRun)
    }
}

/// The headline: the last run, or the one picked on the chart. Only this and the chart read the scrubber.
private struct DurabilityTop: View {
    let page: DurabilityPage
    let scrubber: ChartScrubber

    var body: some View {
        if let point = scrubber.picked(of: page.points.count).map({ page.points[$0] }) ?? page.points.last {
            PageHeadline(
                value: point.percentText, unit: ProgressText.unitPercent, status: DurabilityText.word(page.direction),
                tone: DurabilityText.tone(page.direction), detail: DurabilityText.lateOn(point),
                spoken: DurabilityText.spoken(point, page.direction))
        }
    }
}

/// One point per comparable run in date order; lower on the chart is more lost, so up is better.
struct DurabilityChart: View {
    let page: DurabilityPage
    let scrubber: ChartScrubber

    var body: some View {
        let points = page.points
        LineChart(
            series: [
                LineSeries(name: DurabilityText.series, values: points.map(\.lossPct), color: ChartColors.fitness) {
                    DurabilityText.loss(points[$0])
                }
            ],
            summary: DurabilityText.chart(runs: points.count),
            valueLabels: page.ticks.map { ValueLabel(value: $0.value, text: $0.label) },
            sampleLabels: MetricDetailChart.labelled(points.count)
                .map { SampleLabel(index: $0, text: FitnessDates.shortDate(points[$0].date)) },
            bands: page.bands.map { band in
                ValueBand(
                    name: DurabilityText.band(band.key), low: band.low, high: band.high, color: Self.color(band.key))
            },
            isInverted: true, showsPickedWords: false, height: FitnessLayout.chartHeight, scrubber: scrubber
        ) { FitnessDates.shortDate(points[$0].date) }
        .accessibilityIdentifier(ProgressID.chart(.durability))
    }

    private static func color(_ key: String) -> ColorToken {
        switch key {
        case "held": ChartColors.formBandOptimal
        case "faded": StrideTone.caution.markColor
        default: ChartColors.formBandNeutral
        }
    }
}

#Preview("Long-run durability") {
    NavigationStack {
        DurabilityRoute()
    }
}
