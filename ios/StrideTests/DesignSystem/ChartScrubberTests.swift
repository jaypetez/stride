import SwiftUI
import Testing

@testable import Stride

/// The moment picked on a chart (IOS-111): how a tap, a step and Escape move it, and what is said of it.
@MainActor
@Suite("Chart scrubber")
struct ChartScrubberTests {
    @Test("Two charts with one scrubber show the same moment, however it is moved")
    func sharedScrubber() {
        let scrubber = ChartScrubber()
        let first = FloodlitChartTests.chart(scrubber: scrubber)
        let second = FloodlitChartTests.chart([1, 2, 3, 4, 5], scrubber: scrubber)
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

    @Test("A faint line that is read says its value beside its trend's")
    func faintLines() {
        var days = LineSeries(name: "Each day", values: [48, 50], color: ChartColors.form) { "\($0) bpm" }
        days.isFaint = true
        let trend = LineSeries(name: "Average", values: [49, 49], color: ChartColors.form) { _ in "49" }
        func words() -> [String] {
            LineChart(series: [days, trend], summary: "", valueLabels: []) { "Day \($0)" }.words(at: 1)
        }
        #expect(words() == ["Day 1", "49"])
        days.isFaintRead = true
        #expect(words() == ["Day 1", "Each day 1 bpm", "Average 49"])
    }

    @Test("A tap on the picked bar lets go of it, wherever in its slot")
    func tappingBars() {
        let scrubber = ChartScrubber(index: 1)
        scrubber.tap(at: 0.45, of: 4, reach: 0.01, inSlots: true)
        #expect(scrubber.index == nil)
        scrubber.tap(at: 0.45, of: 4, reach: 0.01, inSlots: true)
        #expect(scrubber.index == 1)
        scrubber.tap(at: 0.55, of: 4, reach: 0.01, inSlots: true)
        #expect(scrubber.index == 2)
    }

    @Test("Steps start at the latest sample, stop at both ends and cross a long series in a hundred")
    func steps() {
        let scrubber = ChartScrubber()
        scrubber.step(-1, of: 5, from: 4)
        #expect(scrubber.index == 3)
        for _ in 0..<9 { scrubber.step(-1, of: 5, from: 4) }
        #expect(scrubber.index == 0)
        for _ in 0..<100 { scrubber.step(1, of: 3_600, from: 3_599) }
        #expect(scrubber.index == 3_599)
        scrubber.step(1, of: 0, from: 0)
        #expect(scrubber.index == 3_599, "an empty chart moves nothing")
        #expect(scrubber.picked(of: 5) == nil, "a shorter chart shows no moment it does not have")
    }

    @Test("Without readings on the last days, the first step goes on from the last reading")
    func firstStepAfterAGap() {
        let values = (0..<30).map { $0 < 21 ? Double($0) : nil }
        let model = FloodlitChartTests.chart(values).model
        #expect(model.latest == 20)
        for (direction, expected) in [(-1, 19), (1, 21)] {
            let scrubber = ChartScrubber()
            scrubber.step(direction, of: 30, from: model.latest)
            #expect(scrubber.index == expected)
        }
    }

    @Test("In a long series steps stop at every mark, and the summary names each with its moment")
    func marksInALongSeries() {
        let pace = LineSeries(
            name: "Pace", values: Array(repeating: 1, count: 3_600), color: ChartColors.form
        ) { _ in "5:20" }
        // The last one lies after the end.
        let marks = [50, 1_801, 3_600].map { SampleMark(index: $0, name: "Hill", color: ChartColors.fatigue) }
        let chart = LineChart(series: [pace], summary: "Pace", valueLabels: [], marks: marks) { "Second \($0)" }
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
        let chart = FloodlitChartTests.chart([2, .nan, 4])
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
}
