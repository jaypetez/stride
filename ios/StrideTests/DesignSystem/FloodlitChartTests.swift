import Accessibility
import SwiftUI
import Testing
import UIKit

@testable import Stride

/// The shared charts (IOS-111): where their marks go, what one scrubber does to several charts, and what VoiceOver
/// gets. The pictures are in `FloodlitSnapshotTests`.
@MainActor
@Suite("Floodlit charts")
struct FloodlitChartTests {
    static let days: [Double?] = [2, 5, nil, 9, 4]

    static func chart(
        _ values: [Double?] = days, scrubber: ChartScrubber? = nil, latest: String? = nil
    ) -> LineChart {
        LineChart(
            series: [
                LineSeries(name: "Form", values: values, color: ChartColors.form, latest: latest) { "form \($0)" }
            ],
            summary: "Form over 5 days",
            valueLabels: [ValueLabel(value: 0, text: "0"), ValueLabel(value: 10, text: "10")],
            scrubber: scrubber
        ) { "Day \($0 + 1)" }
    }

    // MARK: Places

    @Test("A value's place runs from the top, turned over for paces, and stays on the plot")
    func scale() {
        let scale = PlotScale(covering: [0, 10, .infinity])
        #expect([0.0, 5, 10, 25, .infinity].map(scale.place) == [1, 0.5, 0, 0, 0])
        #expect(PlotScale(covering: [0, 10], isInverted: true).place(of: 10) == 1)
        #expect(PlotScale(covering: [4]).place(of: 4) == 0.5)
        #expect(PlotScale(covering: []).place(of: 0) == 1)
    }

    @Test("Samples run from edge to edge, a lone one sits in the middle, and gaps break the line")
    func samples() {
        #expect((0..<5).map { SamplePlaces.along($0, of: 5) } == [0, 0.25, 0.5, 0.75, 1])
        #expect(SamplePlaces.along(0, of: 1) == 0.5)
        #expect(SamplePlaces.nearest(to: 0.6, of: 5) == 2)
        #expect(SamplePlaces.nearest(to: -1, of: 5) == 0)
        #expect(SamplePlaces.nearest(to: 2, of: 5) == 4)
        #expect(SamplePlaces.runs([nil, 1, 1, nil, 1]) == [1..<3, 4..<5])
        #expect(SamplePlaces.runs([nil, nil]).isEmpty)
    }

    @Test("Bars stand in the middle of equal slots, and a finger anywhere in a slot picks its bar")
    func slots() {
        #expect((0..<4).map { SamplePlaces.along($0, of: 4, inSlots: true) } == [0.125, 0.375, 0.625, 0.875])
        #expect([0, 0.24, 0.26, 1, 2].map { SamplePlaces.nearest(to: $0, of: 4, inSlots: true) } == [0, 0, 1, 3, 3])
        #expect(SamplePlaces.nearest(to: 0.9, of: 0, inSlots: true) == 0)
        var bars = Self.chart()
        bars.hasBars = true
        #expect(bars.model.along(0) == 0.1 && Self.chart().model.along(0) == 0)
    }

    @Test("A picked bar turns to the text's colour, and one in front of it keeps its own")
    func pickedBars() {
        let bars = LineChart(
            series: [
                LineSeries(name: "All sports", values: [5, 9], color: ChartColors.formBandNeutral) { "\($0)" },
                LineSeries(name: "Running", values: [3, 4], color: ChartColors.fitness) { "\($0)" },
            ],
            summary: "Load over 2 weeks", valueLabels: [], hasBars: true
        ) { "Week \($0 + 1)" }
        #expect(PickedMoment.barColor(of: 0, in: bars.model) == FloodlitColors.text)
        #expect(PickedMoment.barColor(of: 1, in: bars.model) == ChartColors.fitness)
    }

    @Test(
        "A picked week with only running looks picked: the bar in front covers the one behind",
        arguments: [
            ColorScheme.light, .dark,
        ])
    func pickedBarThatIsCovered(scheme: ColorScheme) throws {
        let bars = LineChart(
            series: [
                LineSeries(name: "All sports", values: [9, 5], color: ChartColors.formBandNeutral) { "\($0)" },
                LineSeries(name: "Running", values: [9, 4], color: ChartColors.fitness) { "\($0)" },
            ],
            summary: "Load over 2 weeks", valueLabels: [], hasBars: true
        ) { "Week \($0 + 1)" }
        let model = bars.model
        #expect(PickedMoment.tops(in: model) == model.lines[0].places)
        let size = CGSize(width: 200, height: 100)
        let text = try Self.pixels(FloodlitColors.text.color, CGSize(width: 1, height: 1), scheme)
        let picked = try Self.pixels(PickedMoment(model: model, index: 0), size, scheme)
        // Two points round a bar as high as the plot; at the edges of a covered bar there would only be a blend.
        #expect(picked.count(where: { $0 == text.first }) > 200)
    }

    /// The colours of `view` at one pixel a point.
    private static func pixels(_ view: some View, _ size: CGSize, _ scheme: ColorScheme) throws -> [UInt32] {
        let framed = view.frame(width: size.width, height: size.height).environment(\.colorScheme, scheme)
        let image = try #require(ImageRenderer(content: framed).cgImage)
        var pixels = [UInt32](repeating: 0, count: image.width * image.height)
        let drawn = pixels.withUnsafeMutableBytes { bytes in
            let context = CGContext(
                data: bytes.baseAddress, width: image.width, height: image.height, bitsPerComponent: 8,
                bytesPerRow: image.width * 4, space: CGColorSpaceCreateDeviceRGB(),
                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
            context?.draw(image, in: CGRect(x: 0, y: 0, width: image.width, height: image.height))
            return context != nil
        }
        #expect(drawn)
        return pixels
    }

    @Test("A small line keeps its normal range on the plot, and turns over for paces")
    func sparkline() {
        let line = Sparkline(values: [40, nil, 60], color: ChartColors.form, normal: 30...50).places
        #expect(line.line.count == 3 && line.line[1] == nil)
        #expect(line.normal?.contains(line.line[0] ?? -1) == true && line.normal?.contains(line.line[2] ?? -1) == false)
        let pace = Sparkline(values: [300, 330], color: ChartColors.form, isInverted: true).places.line
        #expect((pace[0] ?? 0) < (pace[1] ?? 0))
        #expect(Sparkline(values: [], color: ChartColors.form).places.normal == nil)
    }

    @Test("A curve goes through every sample and never beyond one")
    func curve() {
        let heights: [CGFloat] = [10, 60, 60, 20, 90]
        let points = heights.enumerated().map { CGPoint(x: CGFloat($0) * 20, y: $1) }
        let box = MonotoneCurve.path(points).boundingRect
        #expect(box.minY >= 9.99 && box.maxY <= 90.01, "\(box)")
        #expect(MonotoneCurve.slopes(points)[1] == 0, "flat at a turn")
        #expect(MonotoneCurve.path([]).isEmpty)
    }

    @Test("Labels keep the first and the last, and never touch")
    func labelRoom() {
        let spans = [0, 20, 60, 70, 100].map { LabelRoom.Span(start: $0, length: 25) }
        #expect(LabelRoom.kept(spans, gap: 5) == [0, 2, 4])
        #expect(LabelRoom.kept([], gap: 5).isEmpty)
        #expect(LabelRoom.kept([spans[0]], gap: 5) == [0])

        let spread = LabelRoom.spread([50, 48, 5], gap: 20, in: 0...100)
        #expect(spread == [68, 48, 10])
        #expect(LabelRoom.spread([95, 99], gap: 20, in: 0...100) == [70, 90])
    }

    @Test("A band's name keeps clear of the lines")
    func bandNames() {
        let label = CGSize(width: 0.3, height: 0.1)
        func corner(_ line: [CGFloat?]) -> UnitPoint {
            LabelRoom.clearCorner(top: 0.2, bottom: 0.6, label: label, lines: [line])
        }
        #expect(corner([0.9, 0.9, 0.9, 0.9, 0.9]) == .topLeading)
        #expect(corner([0.25, 0.25, 0.9, 0.9, 0.9]) == .bottomLeading)
        #expect(corner([0.25, 0.55, 0.9, 0.9, 0.9]) == .topTrailing)
    }

    @Test("Step bars fill the width, and a short recovery is still seen")
    func stepBarWidths() throws {
        let size = CGSize(width: 300, height: 48)
        let slots = StepBarGeometry.slots(seconds: [900, 5, 600], in: size)
        let last = try #require(slots.last)
        #expect(abs(last.left + last.width - (300 - 48 * LeanShape.shift)) < 0.01)
        #expect(slots.allSatisfy { $0.width >= 3 })
        #expect(slots[0].width > slots[2].width)
        #expect(StepBarGeometry.slots(seconds: [0, 0], in: size).isEmpty)
    }

    @Test("A split's bar runs from 35% to the full width, and a range's band takes the middle of its lane")
    func shares() {
        #expect(SplitBars.share(of: 300, among: [300, 340]) == 0.35)
        #expect(SplitBars.share(of: 340, among: [300, 340]) == 1)
        #expect(SplitBars.share(of: 300, among: [300]) == 1)
        let scale = RangeLaneScale(value: 46, low: 40, high: 50)
        #expect(abs(scale.place(of: 40) - 0.3) < 0.001)
        #expect(abs(scale.place(of: 50) - 0.7) < 0.001)
        #expect(scale.place(of: 500) == 1)
        #expect(RangeLaneScale(value: 5, low: 5, high: 5).place(of: 5) == 0.5)
    }

    // MARK: VoiceOver

    @Test("Every chart has an audio graph with a point per value and the engine's words")
    func audioGraphs() {
        let steps = StepBars(
            steps: [
                StepBar(label: "Warm-up", seconds: 900, intensity: 0.4),
                StepBar(label: "Hard", seconds: 60, intensity: 1),
            ], summary: "Two steps")
        let weeks = SeasonBars(weeks: [SeasonBar(label: "Week 1", planned: 40, done: 20)], summary: "One week")
        let splits = SplitBars(
            splits: [SplitBar(label: "1", value: 312, valueText: "5:12", color: ChartColors.routeBandE, band: "E")],
            summary: "One split")
        let lane = RangeLane(
            label: "HRV", valueText: "38", status: "Lower than usual",
            scale: RangeLaneScale(value: 38, low: 48, high: 62))
        let lane38 = "HRV, Lower than usual, 38"
        let expected: [(ChartAudioGraph, [[String]])] = [
            (steps.graph, [["Two steps"], ["Warm-up", "Hard"]]),
            (weeks.graph, [["One week"], ["Week 1"], ["Week 1"]]),
            (splits.graph, [["One split"], ["1, 5:12, E"]]),
            (lane.graph, [[lane38], [lane38]]),
            (Self.chart().graph, [["Form over 5 days"], ["form 0", "form 1", "form 3", "form 4"]]),
        ]
        for (graph, words) in expected {
            let descriptor = graph.makeChartDescriptor()
            let points = descriptor.series.map { series in series.dataPoints.map { $0.label ?? "" } }
            #expect([[descriptor.summary ?? ""]] + points == words)
        }
        #expect(steps.graph.value(0.4) == "40 percent")
        #expect(weeks.graph.value(20) == "50 percent")
        #expect(lane.graph.value(0.1) == FloodlitText.belowRange)
        #expect(lane.graph.value(0.5) == FloodlitText.inRange)
        #expect(Self.chart().graph.value(9) == "10", "the nearest label of the axis")
    }

    @Test("Charts without values have an empty audio graph")
    func emptyAudioGraphs() {
        let graphs = [
            StepBars(steps: [], summary: "").graph, SeasonBars(weeks: [], summary: "").graph,
            SplitBars(splits: [], summary: "").graph,
            RangeLane(label: "HRV", valueText: "", status: "No range yet", scale: nil).graph, Self.chart([]).graph,
            Self.chart([nil, nil]).graph,
        ]
        for graph in graphs {
            #expect(graph.makeChartDescriptor().series.allSatisfy { $0.dataPoints.isEmpty })
        }
        // What the system asks for when there is no point to measure.
        #expect(FloodlitText.percent(.nan).isEmpty)
    }

    @Test("A long series is thinned for the ear and keeps its last sample")
    func thinning() {
        #expect(ChartAudioGraph.thinned(3) == [0, 1, 2])
        let long = ChartAudioGraph.thinned(3_600)
        #expect(long.count <= ChartAudioGraph.mostPoints + 1)
        #expect(long.first == 0 && long.last == 3_599)
    }

    // MARK: Looks

    @Test("Four lines have four different strokes, and a faint one is whole")
    func strokes() {
        func line(isFaint: Bool = false) -> LineSeries {
            LineSeries(name: "", values: [], color: ChartColors.form, isFaint: isFaint) { _ in "" }
        }
        let dashes = PlotModel.dashes(for: [line(isFaint: true), line(), line(), line(), line()])
        #expect(dashes[0].isEmpty)
        #expect(Set(dashes.dropFirst()).count == 4)
    }

    @Test("A chart keeps its own height when it is offered less, and grows with the text")
    func ownHeights() {
        let charts: [(String, AnyView)] = [
            ("steps", AnyView(StepBars(steps: [StepBar(label: "", seconds: 9, intensity: 1)], summary: ""))),
            ("season", AnyView(SeasonBars(weeks: [SeasonBar(label: "", planned: 9)], summary: "", startLabel: "May"))),
            (
                "splits",
                AnyView(
                    SplitBars(
                        splits: [SplitBar(label: "1", value: 1, valueText: "5:12", color: ChartColors.form)],
                        summary: ""))
            ),
            ("lane", AnyView(RangeLane(label: "HRV", valueText: "38", status: "Low", scale: nil))),
            ("line", AnyView(Self.chart(latest: "4"))),
        ]
        for (name, chart) in charts {
            let lost = FloodlitComponentTests.lostHeight(of: chart, width: 300)
            #expect(lost < 0.5, "\(name) gives up \(lost) points")
        }
        let normal = FloodlitComponentTests.size(of: Self.chart(latest: "4"), width: 300)
        let large = FloodlitComponentTests.size(of: Self.chart(latest: "4"), width: 300, text: .accessibility5)
        #expect(large.height > normal.height)
        #expect(large.width <= 300.5)
    }
}
