import SwiftUI

/// The line chart: smooth lines with a soft glow and a dot at the latest value, over named bands and dashed limits.
/// The engine gives every value, label and text; the chart only scales them to the screen (ADR 0012).
///
///     LineChart(
///         series: [LineSeries(name: "Form", values: card.form, color: ChartColors.form) { card.texts[$0] }],
///         summary: "Form over 6 weeks, now +6, fresh.",
///         valueLabels: card.ticks, sampleLabels: card.dates,
///         bands: [ValueBand(name: "Fresh", low: 5, high: 20, color: ChartColors.formBandFresh, rangeText: "5 to 20")],
///         scrubber: scrubber
///     ) { card.days[$0] }
///
/// Two or three lines are named at their ends; more, or at a large text size, in the key under the chart. Up to
/// four lines have a stroke of their own, so none depends on its colour. Press or drag sideways to pick a moment, and
/// tap it again to let go; the arrow keys and VoiceOver's swipe up and down move it too. Pass one `ChartScrubber` to
/// several charts and they move together. The chart is as high as `height`, its plot, plus its labels.
struct LineChart: View {
    let series: [LineSeries]
    let summary: String
    let valueLabels: [ValueLabel]
    var sampleLabels: [SampleLabel] = []
    var bands: [ValueBand] = []
    var limits: [ValueLine] = []
    var marks: [SampleMark] = []
    var hasZeroLine = false
    /// Draws larger values lower, for paces: faster is higher.
    var isInverted = false
    /// Bars instead of a line, for amounts such as weekly distance, with 0 among the `valueLabels`. A second series
    /// stands in front of the first, so it must be a part of it: running load in all load.
    var hasBars = false
    /// False when the screen itself shows the picked moment, e.g. in its headline.
    var showsPickedWords = true
    /// The plot's height, without the labels under it.
    var height: CGFloat = 160
    /// Nil: the chart keeps a scrubber of its own.
    var scrubber: ChartScrubber?
    /// The words for the moment of sample `index`: a date, a distance, a time.
    let moment: @Sendable (Int) -> String

    @State private var ownScrubber = ChartScrubber()
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ScaledMetric(relativeTo: .caption) private var bandNameHeight: CGFloat = 18

    /// From here on names and the picked values stand under the plot instead of in it.
    private var hasRoomInPlot: Bool { dynamicTypeSize < .xxxLarge }
    private var count: Int { series.map(\.values.count).max() ?? 0 }
    private var strong: [LineSeries] { series.filter { !$0.isFaint } }
    private var namesAtEnds: Bool { !hasBars && hasRoomInPlot && (2...3).contains(strong.count) }

    var body: some View {
        let scale = scale
        let model = plotModel(scale)
        let current = scrubber ?? ownScrubber
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            ScrubbedPlot(
                model: model, height: height, scrubber: current,
                pickedWords: !showsPickedWords ? .elsewhere : hasRoomInPlot ? .bubble : .underPlot,
                valueLabels: model.isEmpty
                    ? [] : valueLabels.map { PlotLabel(place: scale.place(of: $0.value), text: $0.text) },
                sampleLabels: sampleLabels.filter { (0..<count).contains($0.index) }
                    .map { PlotLabel(place: model.along($0.index), text: $0.text) },
                endLabels: endLabels(model), words: { words(at: $0) })
            let items = keyItems(model)
            if !items.isEmpty && !model.isEmpty {
                ChartKey(items: items)
            }
        }
        .ownHeight()
        .modifier(
            ScrubVoice(
                label: spokenSummary, graph: graph, scrubber: current, count: model.isEmpty ? 0 : count,
                latest: model.latest, stops: model.marks.map(\.index),
                text: { words(at: $0).joined(separator: ", ") }))
    }

    /// The picked moment in words: when it was, then each line's value there.
    func words(at index: Int) -> [String] {
        let read = series.filter(\.isRead)
        let values = read.compactMap { line in
            line.words(at: index).map { read.count > 1 ? "\(line.name) \($0)" : $0 }
        }
        let names = marks.filter { $0.index == index }.map(\.name)
        return [moment(index)] + (values.isEmpty ? [FloodlitText.noValue] : values) + names
    }

    /// The summary, then what the bands and the dashed lines are, and what is marked when.
    var spokenSummary: String {
        let marked = marks.filter { (0..<count).contains($0.index) }.map { "\($0.name), \(moment($0.index))" }
        return ([summary] + bands.map(\.words) + limits.map(\.words) + marked).joined(separator: ". ")
    }

    /// The still picture as it is drawn.
    var model: PlotModel { plotModel(scale) }

    private var scale: PlotScale {
        var values = series.flatMap(\.values).compactMap { $0 }
        values += valueLabels.map(\.value)
        values += limits.map(\.value)
        values += bands.flatMap { [$0.low, $0.high] }
        return PlotScale(covering: hasZeroLine ? values + [0] : values, isInverted: isInverted)
    }

    private func plotModel(_ scale: PlotScale) -> PlotModel {
        let dashes = PlotModel.dashes(for: series)
        let lines = zip(series, dashes).map { line, dash in
            PlotLine(
                color: line.color, dash: dash, isFaint: line.isFaint,
                places: line.values.map { value in value.flatMap { $0.isFinite ? scale.place(of: $0) : nil } })
        }
        let first = lines.first?.places ?? []
        // Without values there is no scale to show: the words "Nothing to show yet" stand alone.
        let isEmpty = lines.allSatisfy { $0.latest == nil }
        return PlotModel(
            count: count, lines: lines, bands: bands.map { band($0, scale: scale, lines: lines) },
            grid: isEmpty ? [] : valueLabels.map { scale.place(of: $0.value) },
            zero: hasZeroLine && !isEmpty ? scale.place(of: 0) : nil,
            rules: limits.map { PlotModel.Rule(color: $0.color, place: scale.place(of: $0.value)) },
            marks: marks.compactMap { mark in
                guard first.indices.contains(mark.index), let place = first[mark.index] else { return nil }
                return PlotModel.Mark(color: mark.color, index: mark.index, place: place)
            },
            hasBars: hasBars)
    }

    /// A band with its name in the corner no line runs through, if it is high enough to hold it.
    private func band(_ band: ValueBand, scale: PlotScale, lines: [PlotLine]) -> PlotModel.Band {
        let edges = [scale.place(of: band.low), scale.place(of: band.high)].sorted()
        let nameHeight = bandNameHeight / max(height, 1)
        // A name takes about a third of the plot's width; exact enough to keep clear of the lines.
        let corner = LabelRoom.clearCorner(
            top: edges[0], bottom: edges[1], label: CGSize(width: 0.3, height: nameHeight), lines: lines.map(\.places))
        let hasRoom = hasRoomInPlot && edges[1] - edges[0] >= nameHeight
        return PlotModel.Band(
            color: band.color, top: edges[0], bottom: edges[1], name: hasRoom ? band.name : nil, corner: corner)
    }

    private func endLabels(_ model: PlotModel) -> [PlotLabel] {
        guard namesAtEnds else { return [] }
        return zip(series, model.lines).compactMap { line, drawn in
            guard !line.isFaint, let latest = drawn.latest, let place = drawn.places[latest] else { return nil }
            return PlotLabel(place: place, text: [line.name, line.latest].compactMap { $0 }.joined(separator: " "))
        }
    }

    private func keyItems(_ model: PlotModel) -> [ChartKeyItem] {
        var items: [ChartKeyItem] = []
        if series.count > 1 || series.contains(where: { $0.latest != nil }) {
            for (line, drawn) in zip(series, model.lines) where line.isFaint || !namesAtEnds {
                let text = [line.name, line.latest].compactMap { $0 }.joined(separator: " ")
                items.append(
                    ChartKeyItem(
                        text: text, color: line.color,
                        swatch: hasBars ? .bar : .line(dash: drawn.dash, isFaint: line.isFaint)))
            }
        }
        for (band, drawn) in zip(bands, model.bands) where drawn.name == nil {
            items.append(ChartKeyItem(text: band.words, color: band.color, swatch: .band))
        }
        items += limits.map { ChartKeyItem(text: $0.words, color: $0.color, swatch: .limit) }
        for mark in marks where !items.contains(where: { $0.swatch == .mark && $0.text == mark.name }) {
            items.append(ChartKeyItem(text: mark.name, color: mark.color, swatch: .mark))
        }
        return items
    }

    var graph: ChartAudioGraph {
        let scale = scale
        let labels = valueLabels
        return ChartAudioGraph(
            title: strong.map(\.name).joined(separator: ", "), summary: summary, alongTitle: FloodlitText.moment,
            count: count, along: moment, valueTitle: strong.first?.name ?? "", values: scale.low...scale.high,
            // The nearest label's text: the engine wrote it, so no number is formatted here.
            value: { value in
                labels.min { abs($0.value - value) < abs($1.value - value) }?.text ?? ""
            },
            series: series.filter(\.isRead).map { line in
                ChartAudioGraph.Series(
                    name: line.name,
                    points: ChartAudioGraph.thinned(line.values.count).compactMap { index in
                        guard let value = line.values[index], value.isFinite else { return nil }
                        return ChartAudioPoint(index: index, value: value, text: line.text(index))
                    }, isContinuous: !hasBars)
            })
    }
}
