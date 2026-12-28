import StrideEngine
import SwiftUI

/// The running-load page over every range of the switch, so that a range shows at once.
struct RunningLoadPages: Sendable {
    let ranges: [MetricRange: RunningLoadPage]

    init(_ rows: ReviewSnapshot) throws {
        ranges = Dictionary(
            uniqueKeysWithValues: try MetricRange.allCases.map { ($0, try rows.session.runningLoad($0)) })
    }
}

/// Running load beside total load, pushed on the Progress stack.
struct RunningLoadRoute: View {
    @State private var loader = ReviewLoader(source: .live) { try RunningLoadPages($0) }

    var body: some View {
        RunningLoadScreen(loader: loader)
            .task { await loader.loadIfOld() }
            .reloadsOnDataChange { await loader.load() }
    }
}

/// Running load beside total load (Android `RunningLoadScreen`): this week in words, the weeks as bars, how running
/// compares with usual, and any jump. Every number and sentence is the engine's.
struct RunningLoadScreen: View {
    let loader: ReviewLoader<RunningLoadPages>
    @State private var range = ProgressModel.defaultRange
    @State private var scrubber: ChartScrubber

    init(
        loader: ReviewLoader<RunningLoadPages>, range: MetricRange = ProgressModel.defaultRange,
        scrubber: ChartScrubber = ChartScrubber()
    ) {
        self.loader = loader
        _range = State(initialValue: range)
        _scrubber = State(initialValue: scrubber)
    }

    var body: some View {
        LoadedPage(loader: loader) { pages in
            if let page = pages.ranges[range] {
                if let headline = page.headline {
                    content(page, headline)
                } else {
                    EmptyState(title: RunningLoadText.emptyTitle, message: page.emptyText ?? "")
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
        }
        .navigationTitle(RunningLoadText.title)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(ProgressID.page(.runningLoad))
    }

    private func content(_ page: RunningLoadPage, _ headline: RunningLoadHeadline) -> some View {
        FloodlitPage {
            RunningLoadTop(page: page, headline: headline, scrubber: scrubber)
            MetricRangeSwitch(page: ExtraPage.runningLoad.rawValue, selected: range) { range = $0 }
            if !page.weeks.isEmpty {
                RunningLoadChart(page: page, scrubber: scrubber)
            }
            MetricSection(title: ProgressText.meansHeading, text: page.sentence ?? "")
            PageParagraph(RunningLoadText.ratio(page))
            LongestRunCard(page: page)
            VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                MetricSection(title: ProgressText.methodHeading, text: page.method)
                PageParagraph(RunningLoadText.notConverted)
                NavigationLink(value: Route.methods(anchor: "load-series")) {
                    Text(ProgressText.readMethod)
                }
                .buttonStyle(.floodlit(.text))
                .accessibilityIdentifier(ProgressID.methods(.runningLoad))
            }
            // The coach's facts about load are those of the load ratio.
            AskCoachLink(route: .coach(metric: MetricId.loadRatio.rawValue), id: ProgressID.askCoach(.runningLoad))
        }
        // Another range or newer data has other weeks: the picked one is not among them.
        .onChange(of: page.weeks) {
            scrubber.index = nil
        }
    }
}

/// The headline. Only this and the chart read the scrubber.
private struct RunningLoadTop: View {
    let page: RunningLoadPage
    let headline: RunningLoadHeadline
    let scrubber: ChartScrubber

    var body: some View {
        let week = scrubber.picked(of: page.weeks.count).map { page.weeks[$0] }
        let words = RunningLoadHeadlineWords(headline, week: week)
        PageHeadline(
            value: words.value, status: words.status, tone: words.tone, detail: words.detail, spoken: words.spoken)
    }
}

/// The weeks as bars: all load, with the running part of it in front.
struct RunningLoadChart: View {
    let page: RunningLoadPage
    let scrubber: ChartScrubber

    var body: some View {
        let weeks = page.weeks
        LineChart(
            series: [
                LineSeries(
                    name: RunningLoadText.allSports, values: weeks.map { $0.running + $0.other },
                    color: ChartColors.formBandNeutral
                ) { weeks[$0].totalText },
                LineSeries(
                    name: RunningLoadText.running, values: weeks.map(\.running), color: ChartColors.fitness
                ) { weeks[$0].runningText },
            ],
            summary: RunningLoadText.chart(weeks: weeks.count),
            valueLabels: page.ticks.map { ValueLabel(value: $0.value, text: $0.label) },
            sampleLabels: MetricDetailChart.labelled(weeks.count)
                .map { SampleLabel(index: $0, text: FitnessDates.shortDate(weeks[$0].to)) },
            hasBars: true, showsPickedWords: false, height: FitnessLayout.chartHeight, scrubber: scrubber
        ) { RunningLoadText.dates(weeks[$0].from, weeks[$0].to) }
        .accessibilityIdentifier(ProgressID.chart(.runningLoad))
    }
}

/// The longest-run check of the last week: what jumped, that nothing did, or that it is too early to
/// say, and what the evidence is worth.
private struct LongestRunCard: View {
    let page: RunningLoadPage

    var body: some View {
        FloodlitCard(title: RunningLoadText.spikeTitle) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
                Text(page.spike?.word ?? RunningLoadText.noSpike)
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                    .foregroundStyle(
                        (page.spike?.jumped == true ? StrideTone.caution.textColor : FloodlitColors.text).color)
                Text(page.spike?.sentence ?? RunningLoadText.noSpikeMeans)
                    .font(StrideFont.body(TypeScale.small))
                Text(page.spikeEvidence)
                    .font(StrideFont.body(TypeScale.xSmall))
                    .foregroundStyle(FloodlitColors.textMuted.color)
            }
        }
    }
}

/// A paragraph of a page under Progress.
struct PageParagraph: View {
    private let text: String

    init(_ text: String) {
        self.text = text
    }

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle(FloodlitColors.text.color)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// "Ask the coach about this" at the end of a page.
struct AskCoachLink: View {
    let route: Route
    let id: String

    var body: some View {
        NavigationLink(value: route) {
            Text(ProgressText.askCoach)
                .frame(maxWidth: .infinity)
        }
        .buttonStyle(.floodlit(.tonal))
        .accessibilityIdentifier(id)
    }
}

#Preview("Running load") {
    NavigationStack {
        RunningLoadRoute()
    }
}
