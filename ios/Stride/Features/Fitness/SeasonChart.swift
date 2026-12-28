import StrideEngine
import SwiftUI

// Chart geometry for the hub's hero (ADR 0012): the engine's 7-day averages scaled to points on the screen. Nothing
// here computes a training number.

/// The hero's chart: fitness as a solid line, fatigue as a dashed one, and the space between them light while fitness
/// leads and dark while fatigue does, which is form. Press or drag to pick a day.
struct SeasonChart: View {
    /// At least two days, oldest first.
    let season: [SeasonPoint]
    let formatter: MetricFormatter
    let scrubber: ChartScrubber

    private static let height: CGFloat = 120

    var body: some View {
        let lines = SeasonLines(season: season)
        let picked = scrubber.picked(of: season.count)
        PlotLayout(plotHeight: Self.height) {
            ZStack {
                lines.equatable()
                SeasonDay(lines: lines, index: picked ?? season.count - 1, isPicked: picked != nil)
                ScrubSurface(scrubber: scrubber, count: season.count, latest: season.count - 1, stops: [])
            }
            .layoutValue(key: PlotRole.self, value: .plot)
            ForEach(labels(picked), id: \.self) { label in
                Text(label.text)
                    .font(StrideFont.body(TypeScale.xSmall))
                    .foregroundStyle(FloodlitColors.onHeroMuted.color)
                    .lineLimit(1)
                    .fixedSize()
                    .layoutValue(key: PlotRole.self, value: .sampleLabel(label.place))
            }
        }
        .ownHeight()
        // Time runs from left to right in every language.
        .environment(\.layoutDirection, .leftToRight)
        .modifier(
            ScrubVoice(
                label: summary, graph: graph, scrubber: scrubber, count: season.count, latest: season.count - 1,
                stops: [], text: Self.words(season, formatter)))
    }

    /// The window's ends with what the lines are between them, or the picked day alone.
    private func labels(_ picked: Int?) -> [PlotLabel] {
        if let picked {
            let date = FitnessDates.shortDate(season[picked].date)
            return [PlotLabel(place: SamplePlaces.along(picked, of: season.count), text: date)]
        }
        return [
            PlotLabel(place: 0, text: season.first.map { FitnessDates.shortDate($0.date) } ?? ""),
            PlotLabel(place: 0.5, text: ProgressText.trend), PlotLabel(place: 1, text: ProgressText.today),
        ]
    }

    /// The three months in words.
    var summary: String {
        guard let first = season.first, let now = season.last else { return "" }
        return HeroText.chart(
            from: FitnessDates.shortDate(first.date), until: FitnessDates.shortDate(now.date),
            fitness: (first: formatter.spoken(first.fitness), now: formatter.spoken(now.fitness)),
            fatigue: formatter.spoken(now.fatigue))
    }

    /// One day in words: its date and its own three numbers.
    static func words(_ season: [SeasonPoint], _ formatter: MetricFormatter) -> @Sendable (Int) -> String {
        { index in
            let day = season[index]
            return HeroText.day(
                FitnessDates.shortDate(day.date), fitness: formatter.spoken(day.fitness),
                fatigue: formatter.spoken(day.fatigue), form: formatter.spoken(day.form))
        }
    }

    private var graph: ChartAudioGraph {
        let season = season
        let formatter = formatter
        let scale = PlotScale(covering: season.flatMap { [$0.fitness, $0.fatigue] })
        return ChartAudioGraph(
            title: [MetricId.fitness, .fatigue].map { ProgressText.name($0) }.joined(separator: ", "),
            summary: summary, alongTitle: FloodlitText.moment, count: season.count,
            along: { FitnessDates.shortDate(season[$0].date) }, valueTitle: ProgressText.name(.fitness),
            values: scale.low...scale.high, value: { formatter.spoken($0) },
            series: [MetricId.fitness, .fatigue].map { id in
                ChartAudioGraph.Series(
                    name: ProgressText.name(id),
                    points: ChartAudioGraph.thinned(season.count).map { index in
                        let value = season[index].value(of: id)
                        return ChartAudioPoint(index: index, value: value, text: formatter.spoken(value))
                    }, isContinuous: true)
            })
    }
}

/// Both lines and the space between them: the part that does not follow the finger.
private struct SeasonLines: View, Equatable {
    let fitness: [CGFloat]
    let fatigue: [CGFloat]

    init(season: [SeasonPoint]) {
        let scale = PlotScale(covering: season.flatMap { [$0.fitnessTrend, $0.fatigueTrend] })
        fitness = season.map { scale.place(of: $0.fitnessTrend) }
        fatigue = season.map { scale.place(of: $0.fatigueTrend) }
    }

    nonisolated static func == (left: SeasonLines, right: SeasonLines) -> Bool {
        left.fitness == right.fitness && left.fatigue == right.fatigue
    }

    var body: some View {
        ChartEntry { progress in
            ZStack {
                LeadShape(fitness: fitness, fatigue: fatigue, isFitness: true)
                    .fill(Color.white.opacity(0.22))
                    .opacity(progress)
                LeadShape(fitness: fitness, fatigue: fatigue, isFitness: false)
                    .fill(Color.black.opacity(0.22))
                    .opacity(progress)
                CurveShape(places: fatigue)
                    .trim(from: 0, to: progress)
                    .stroke(FloodlitColors.onHeroMuted.color, style: SeasonStroke.fatigue)
                CurveShape(places: fitness)
                    .trim(from: 0, to: progress)
                    .stroke(FloodlitColors.onHero.color, style: SeasonStroke.fitness)
            }
        }
    }
}

private enum SeasonStroke {
    static let fitness = StrokeStyle(lineWidth: 3, lineCap: .round, lineJoin: .round)
    static let fatigue = StrokeStyle(lineWidth: 1.5, lineCap: .round, lineJoin: .round, dash: [5, 4])
}

/// A dot on each line at the picked day or today, and a line down the plot at a picked one.
private struct SeasonDay: View {
    let lines: SeasonLines
    let index: Int
    let isPicked: Bool

    var body: some View {
        let along = SamplePlaces.along(index, of: lines.fitness.count)
        ZStack {
            if isPicked {
                VerticalLine(along: along).stroke(FloodlitColors.onHeroMuted.color, lineWidth: 1.5)
            }
            PlaceMark(along: along, place: lines.fatigue[index], radius: 4)
                .fill(FloodlitColors.onHeroMuted.color)
            PlaceMark(along: along, place: lines.fitness[index], radius: 5)
                .fill(FloodlitColors.onHero.color)
        }
        .allowsHitTesting(false)
    }
}

/// The space between the two lines wherever fitness is the higher one (`isFitness`), or wherever fatigue is.
struct LeadShape: Shape {
    /// Places down the plot: a smaller one is higher.
    let fitness: [CGFloat]
    let fatigue: [CGFloat]
    let isFitness: Bool

    func path(in rect: CGRect) -> Path {
        var path = Path()
        let step = rect.width / CGFloat(max(fitness.count - 1, 1))
        func point(_ days: CGFloat, _ place: CGFloat) -> CGPoint {
            CGPoint(x: rect.minX + days * step, y: rect.minY + place * rect.height)
        }
        for index in fitness.indices.dropLast() {
            let start = lead(index)
            let end = lead(index + 1)
            guard start > 0 || end > 0 else { continue }
            let day = CGFloat(index)
            // Where the lines cross between the two days, if they do.
            let cross = day + start / (start - end)
            var corners: [CGPoint] = []
            if start > 0 {
                corners += [point(day, fatigue[index]), point(day, fitness[index])]
            } else {
                corners.append(point(cross, crossing(index, cross - day)))
            }
            if end > 0 {
                corners += [point(day + 1, fitness[index + 1]), point(day + 1, fatigue[index + 1])]
            } else {
                corners.append(point(cross, crossing(index, cross - day)))
            }
            path.addLines(corners)
            path.closeSubpath()
        }
        return path
    }

    /// How far this shape's line is above the other one on a day; below zero while the other leads.
    private func lead(_ index: Int) -> CGFloat {
        isFitness ? fatigue[index] - fitness[index] : fitness[index] - fatigue[index]
    }

    private func crossing(_ index: Int, _ share: CGFloat) -> CGFloat {
        fitness[index] + (fitness[index + 1] - fitness[index]) * share
    }
}

/// How the chart draws one of the hero's numbers: a solid line, a dashed one, or the space between them.
struct SeasonLineKey: View {
    let id: MetricId
    @ScaledMetric(relativeTo: .caption) private var width: CGFloat = 14

    var body: some View {
        Group {
            switch id {
            case .fitness:
                HorizontalLines(places: [0.5]).stroke(FloodlitColors.onHero.color, lineWidth: 3)
            case .fatigue:
                HorizontalLines(places: [0.5])
                    .stroke(FloodlitColors.onHeroMuted.color, style: StrokeStyle(lineWidth: 2, dash: [4, 3]))
            default:
                Rectangle().fill(FloodlitColors.onHero.color.opacity(0.45))
            }
        }
        .frame(width: width, height: width * 0.7)
        .accessibilityHidden(true)
    }
}
