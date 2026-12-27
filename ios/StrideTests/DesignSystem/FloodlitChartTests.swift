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
    private static let days: [Double?] = [2, 5, nil, 9, 4]

    private static func chart(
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

    // MARK: Scrubbing

    @Test("Two charts with one scrubber show the same moment, however it is moved")
    func sharedScrubber() {
        let scrubber = ChartScrubber()
        let first = Self.chart(scrubber: scrubber)
        let second = Self.chart([1, 2, 3, 4, 5], scrubber: scrubber)
        func moments() -> [String] {
            [first, second].map { chart in
                chart.scrubber?.picked(of: 5).map { chart.words(at: $0)[0] } ?? "none"
            }
        }
        #expect(moments() == ["none", "none"])
        scrubber.pick(at: 0.3, of: 5)
        #expect(moments() == ["Day 2", "Day 2"])
        scrubber.step(1, of: 5, from: 4)
        #expect(moments() == ["Day 3", "Day 3"])
        #expect(first.words(at: 2) == ["Day 3", FloodlitText.noValue])
        #expect(second.words(at: 2) == ["Day 3", "form 2"])
    }

    @Test("Steps start at the latest sample, stop at both ends and cross a long series in a hundred")
    func steps() {
        let scrubber = ChartScrubber()
        scrubber.step(-1, of: 5, from: 4)
        #expect(scrubber.index == 3)
        for _ in 0..<9 { scrubber.step(-1, of: 5, from: 4) }
        #expect(scrubber.index == 0)
        for _ in 0..<100 { scrubber.step(1, of: 3_600) }
        #expect(scrubber.index == 3_599)
        scrubber.step(1, of: 0, from: 0)
        #expect(scrubber.index == 3_599, "an empty chart moves nothing")
        #expect(scrubber.picked(of: 5) == nil, "a shorter chart shows no moment it does not have")
    }

    @Test("Without readings on the last days, the first step goes on from the last reading")
    func firstStepAfterAGap() {
        let values = (0..<30).map { $0 < 21 ? Double($0) : nil }
        let model = Self.chart(values).model
        #expect(model.latest == 20)
        for (direction, expected) in [(-1, 19), (1, 21)] {
            let scrubber = ChartScrubber()
            scrubber.step(direction, of: 30, from: model.latest)
            #expect(scrubber.index == expected)
        }
    }

    @Test("In a long series steps stop at every mark, and the summary names each with its moment")
    func marksInALongSeries() {
        let marks = [50, 1_801].map { SampleMark(index: $0, name: "Hill", color: ChartColors.fatigue) }
        let chart = LineChart(
            series: [LineSeries(name: "Pace", values: Array(repeating: 1, count: 3_600), color: ChartColors.form) { _ in "5:20" }],
            summary: "Pace", valueLabels: [], marks: marks + [SampleMark(index: 3_600, name: "Gone", color: ChartColors.fatigue)]
        ) { "Second \($0)" }
        #expect(chart.spokenSummary == "Pace. Hill, Second 50. Hill, Second 1801")
        let stops = chart.model.marks.map(\.index)
        #expect(stops == [50, 1_801])
        for direction in [-1, 1] {
            let scrubber = ChartScrubber(index: direction > 0 ? 0 : 3_599)
            var visited: Set<Int> = []
            for _ in 0..<110 {
                scrubber.step(direction, of: 3_600, from: chart.model.latest, stops: stops)
                visited.insert(scrubber.index ?? -1)
            }
            #expect(visited.isSuperset(of: stops))
            #expect(visited.contains(direction > 0 ? 3_599 : 0), "a mark does not hold the scrubber")
        }
        #expect(chart.words(at: 50) == ["Second 50", "5:20", "Hill"])
    }

    @Test("Escape lets go of a picked moment, and is left to the page when there is none")
    func lettingGo() {
        let scrubber = ChartScrubber(index: 2)
        #expect(scrubber.letGo(of: 5))
        #expect(scrubber.index == nil)
        #expect(!scrubber.letGo(of: 5))
    }

    @Test("A value that is not a number is a gap, drawn and spoken")
    func notANumber() {
        let chart = Self.chart([2, .nan, 4])
        #expect(chart.words(at: 1) == ["Day 2", FloodlitText.noValue])
        #expect(chart.model.lines[0].places[1] == nil)
    }

    @Test("A tap on the picked moment lets it go")
    func taps() {
        let scrubber = ChartScrubber()
        scrubber.tap(at: 0.5, of: 5, reach: 0.04)
        #expect(scrubber.index == 2)
        scrubber.tap(at: 0.52, of: 5, reach: 0.04)
        #expect(scrubber.index == nil)
        scrubber.tap(at: 1, of: 5, reach: 0.04)
        scrubber.tap(at: 0, of: 5, reach: 0.04)
        #expect(scrubber.index == 0)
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
