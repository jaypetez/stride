import StrideEngine
import SwiftUI

// The charts in every state, with a full series, one value and none: pages of `FloodlitShowcase`. The numbers are
// samples; screens get theirs, and every text, from the `StrideEngine` facade.

/// The small charts made of bars.
struct BarSamples: View {
    let sample: FloodlitSample

    var body: some View {
        switch sample {
        case .stepBars: stepBars
        case .rangeLanes: rangeLanes
        case .seasonBars: seasonBars
        default: splitBars
        }
    }

    private static func session(_ hard: ColorToken?) -> [StepBar] {
        let warmUp = StepBar(label: "Warm-up, 15 minutes easy", seconds: 900, intensity: 0.4)
        let coolDown = StepBar(label: "Cool-down, 10 minutes easy", seconds: 600, intensity: 0.35)
        let repeats = (1...3).flatMap { number in
            [
                StepBar(label: "Repeat \(number), 8 minutes at threshold", seconds: 480, intensity: 0.85, color: hard),
                StepBar(label: "Recovery, 2 minutes", seconds: 120, intensity: 0.2),
            ]
        }
        return [warmUp] + repeats + [coolDown]
    }

    private static let sessionWords = "Warm-up 15 minutes, 3 times 8 minutes at threshold, cool-down 10 minutes"

    private var stepBars: some View {
        Group {
            StrideHero(tag: "Today", title: "Threshold repeats", supporting: "3 times 8 min at 4:21 /km") {
                StepBars(steps: Self.session(FloodlitColors.achievement), summary: Self.sessionWords)
                    .accessibilityIdentifier("floodlit.steps")
            }
            FloodlitCard(title: "On a card") {
                StepBars(steps: Self.session(ChartColors.routeBandT), summary: Self.sessionWords)
            }
            FloodlitCard(title: "One step") {
                StepBars(
                    steps: [StepBar(label: "50 minutes easy", seconds: 3_000, intensity: 0.4)],
                    summary: "50 minutes easy")
            }
            FloodlitCard(title: "No steps") {
                StepBars(steps: [], summary: "This session has no steps")
            }
        }
    }

    private var rangeLanes: some View {
        FloodlitCard(title: "Body signals") {
            RangeLane(
                label: "Resting HR", valueText: "46", status: "Normal",
                scale: RangeLaneScale(value: 46, low: 44, high: 49), tone: .positive, spoken: "46 beats per minute")
            RangeLane(
                label: "HRV", valueText: "38", status: "Lower than usual",
                scale: RangeLaneScale(value: 38, low: 48, high: 62), tone: .caution)
            RangeLane(
                label: "Sleep", valueText: "8:40", status: "Higher than usual",
                scale: RangeLaneScale(value: 8.7, low: 7.5, high: 8.5), tone: .accent)
            RangeLane(
                label: "Weight", valueText: "–", status: "No reading today",
                scale: RangeLaneScale(value: nil, low: 60, high: 62))
            RangeLane(label: "Breathing", valueText: "14", status: "No range yet", scale: nil)
        }
    }

    /// A season of 17 weeks: eight done, the ninth under way, the race in the last.
    private static let season: [SeasonBar] = {
        let planned = [32, 36, 40, 30, 42, 46, 50, 38, 46, 54, 58, 44, 60, 62, 48, 36, 42]
        return planned.enumerated().map { index, distance in
            let done = index < 8 ? distance - index % 3 * 2 : index == 8 ? 31 : 0
            return SeasonBar(
                label: "Week \(index + 1), \(done) of \(distance) kilometres", planned: Double(distance),
                done: Double(done), kind: index == 8 ? .current : index == 16 ? .race : .normal)
        }
    }()

    private static let seasonWords = "Week 9 of 17, 31 of 46 kilometres done"

    private var seasonBars: some View {
        Group {
            StrideHero(tag: "Week 9", title: "31 of 46 km done") {
                SeasonBars(
                    weeks: Self.season, summary: Self.seasonWords, startLabel: "7 September", endLabel: "Race week")
            }
            FloodlitCard(title: "On a card") {
                SeasonBars(
                    weeks: Self.season, summary: Self.seasonWords, startLabel: "7 September", endLabel: "Race week")
            }
            FloodlitCard(title: "One week") {
                SeasonBars(
                    weeks: [
                        SeasonBar(label: "Week 1, 12 of 30 kilometres", planned: 30, done: 12, kind: .current)
                    ], summary: "Week 1 of 1, 12 of 30 kilometres done")
            }
            FloodlitCard(title: "No weeks") {
                SeasonBars(weeks: [], summary: "No plan yet")
            }
        }
    }

    private var splitBars: some View {
        let texts = ["5:31", "5:24", "5:18", "4:22", "4:20", "4:24", "5:26", "5:40"]
        let seconds: [Double] = [331, 324, 318, 262, 260, 264, 326, 340]
        let splits = zip(texts, seconds).enumerated().map { index, split in
            let isFast = split.1 < 300
            return SplitBar(
                label: "\(index + 1)", value: split.1, valueText: split.0,
                color: isFast ? ChartColors.routeBandT : ChartColors.routeBandE, band: isFast ? "T" : "E")
        }
        return Group {
            FloodlitCard(title: "Splits", subtitle: "Per kilometre") {
                SplitBars(splits: splits, summary: "8 splits, from 4:20 to 5:40 per kilometre, the fifth the fastest")
                    .accessibilityIdentifier("floodlit.splits")
            }
            FloodlitCard(title: "One split") {
                SplitBars(
                    splits: [SplitBar(label: "1", value: 312, valueText: "5:12", color: ChartColors.routeBandE)],
                    summary: "1 split, 5:12 per kilometre")
            }
            FloodlitCard(title: "No splits") {
                SplitBars(splits: [], summary: "This run has no splits")
            }
        }
    }
}

/// The line chart: named lanes, several lines, a gap, one value, none, and two charts that move together.
struct LineChartSamples: View {
    let sample: FloodlitSample

    @State private var scrubber = ChartScrubber(index: 24)

    private static let days = 36
    private static let form = wave(low: -14, high: 14, length: 14)
    private static let fitness = (0..<days).map { day in 40 + Double(day) / 4 }
    private static let fatigue = wave(low: 36, high: 56, length: 16)
    private static let dates = [
        SampleLabel(index: 0, text: "27 Sep"), SampleLabel(index: 14, text: "11 Oct"),
        SampleLabel(index: 28, text: "25 Oct"), SampleLabel(index: 35, text: "1 Nov"),
    ]
    private static let distances = [
        SampleLabel(index: 0, text: "0 km"), SampleLabel(index: 18, text: "5 km"),
        SampleLabel(index: 35, text: "10 km"),
    ]

    private static func wave(low: Double, high: Double, length: Double) -> [Double] {
        (0..<days).map { low + (high - low) * (1 + sin(Double($0) * 2 * .pi / length)) / 2 }
    }

    private static func labels(_ values: [Int]) -> [ValueLabel] {
        values.map { ValueLabel(value: Double($0), text: "\($0)") }
    }

    private static func series(
        _ name: String, _ values: [Double?], _ color: ColorToken, latest: String? = nil, isFaint: Bool = false
    ) -> LineSeries {
        LineSeries(name: name, values: values, color: color, latest: latest, isFaint: isFaint) { index in
            "\(Int((values[index] ?? 0).rounded()))"
        }
    }

    private static func paceSeries(_ values: [Double?]) -> LineSeries {
        LineSeries(name: "Pace", values: values, color: ChartColors.fitness) { index in
            "\(StrideEngine.shared.pace(secPerKm: values[index], units: .metric)) /km"
        }
    }

    private static let paceLabels = [300, 330, 360].map { seconds in
        ValueLabel(value: Double(seconds), text: StrideEngine.shared.pace(secPerKm: Double(seconds), units: .metric))
    }

    nonisolated private static func day(_ index: Int) -> String { "Day \(index + 1)" }

    nonisolated private static func distance(_ index: Int) -> String { "Point \(index + 1)" }

    var body: some View {
        switch sample {
        case .lineCharts: lineCharts
        case .lineChartStates: states
        default: linked
        }
    }

    private var lineCharts: some View {
        let raw = Self.form.enumerated().map { index, value in value + (index.isMultiple(of: 2) ? 3 : -3) }
        return Group {
            FloodlitCard(title: "Form", subtitle: "The last 5 weeks") {
                LineChart(
                    series: [
                        Self.series("Each day", raw, ChartColors.form, isFaint: true),
                        Self.series("Form", Self.form, ChartColors.form),
                    ],
                    summary: "Form over 5 weeks, now 0", valueLabels: Self.labels([-20, -10, 0, 10, 20]),
                    sampleLabels: Self.dates,
                    bands: [
                        ValueBand(
                            name: "Fresh", low: 5, high: 20, color: ChartColors.formBandFresh, rangeText: "5 to 20"),
                        ValueBand(
                            name: "Building", low: -20, high: -10, color: ChartColors.fatigue, rangeText: "-20 to -10"),
                    ],
                    hasZeroLine: true, scrubber: scrubber, moment: Self.day
                )
                .accessibilityIdentifier("floodlit.chart.form")
            }
            FloodlitCard(title: "Three lines") {
                LineChart(
                    series: [
                        Self.series("Fitness", Self.fitness, ChartColors.fitness, latest: "49"),
                        Self.series("Fatigue", Self.fatigue, ChartColors.fatigue, latest: "55"),
                        Self.series("Form", Self.form, ChartColors.form, latest: "0"),
                    ],
                    summary: "Fitness 49, fatigue 55, form 0", valueLabels: Self.labels([-20, 0, 20, 40, 60]),
                    sampleLabels: Self.dates, hasZeroLine: true, moment: Self.day)
            }
        }
    }

    private var states: some View {
        let speeds: [Double?] = Self.wave(low: 305, high: 355, length: 20).enumerated().map { index, value in
            (15...19).contains(index) || index == 30 || index == 32 ? nil : value
        }
        return Group {
            FloodlitCard(title: "Gaps, a goal and a mark") {
                LineChart(
                    series: [Self.paceSeries(speeds)], summary: "Pace over 10 km, with a stop after 4 km",
                    valueLabels: Self.paceLabels, sampleLabels: Self.distances,
                    limits: [
                        ValueLine(name: "Goal", value: 320, color: ChartColors.formBandNeutral, valueText: "5:20 /km")
                    ],
                    marks: [SampleMark(index: 25, name: "Hill", color: ChartColors.formBandOverreaching)],
                    isInverted: true, moment: Self.distance
                )
                .accessibilityIdentifier("floodlit.chart.pace")
            }
            FloodlitCard(title: "One value") {
                LineChart(
                    series: [Self.series("Form", [6], ChartColors.form)], summary: "One day so far: form 6",
                    valueLabels: Self.labels([0, 5, 10]), sampleLabels: [SampleLabel(index: 0, text: "1 Nov")],
                    moment: Self.day)
            }
            FloodlitCard(title: "No values") {
                LineChart(
                    series: [Self.series("Form", [], ChartColors.form)], summary: "No runs yet",
                    valueLabels: Self.labels([0, 5, 10]), moment: Self.day)
            }
        }
    }

    private var linked: some View {
        FloodlitCard(title: "Two charts, one moment") {
            LineChart(
                series: [Self.paceSeries(Self.wave(low: 305, high: 355, length: 20))],
                summary: "Pace over 10 km, from 5:05 to 5:55 per kilometre", valueLabels: Self.paceLabels,
                sampleLabels: Self.distances, isInverted: true, height: 120, scrubber: scrubber, moment: Self.distance
            )
            .accessibilityIdentifier("floodlit.linked.pace")
            LineChart(
                series: [Self.series("Heart rate", Self.wave(low: 138, high: 162, length: 24), ChartColors.zone5)],
                summary: "Heart rate over 10 km, from 138 to 162", valueLabels: Self.labels([130, 150, 170]),
                sampleLabels: Self.distances, height: 120, scrubber: scrubber, moment: Self.distance
            )
            .accessibilityIdentifier("floodlit.linked.heartRate")
        }
    }
}

/// Weekly bars, a trend over the days it is made of, and the small lines of tiles.
struct TrendSamples: View {
    @State private var week = ChartScrubber(index: 4)
    @State private var coveredWeek = ChartScrubber(index: 5)

    private static let load: [Double?] = [42, 38, 0, 45, 51, 47, nil, 55]
    private static let running: [Double?] = [30, 38, 0, 20, 36, 47, nil, 41]
    private static let days: [Double?] = [49, 52, 47, 50, 46, 48, 51, 45, 47, 44, 46, 43]
    private static let trend: [Double?] = [nil, nil, nil, 49.5, 49, 48.5, 48, 47.5, 47, 46.5, 46, 45.5]

    private static func text(_ values: [Double?]) -> @Sendable (Int) -> String {
        { StrideEngine.shared.number(values[$0] ?? 0, decimals: 0) }
    }

    private static let ticks = [0, 20, 40, 60].map { ValueLabel(value: $0, text: text([$0])(0)) }

    var body: some View {
        FloodlitCard(title: "Weekly distance", subtitle: "Week 5 is picked, and shown here") {
            LineChart(
                series: [
                    LineSeries(
                        name: "Distance", values: Self.load, color: ChartColors.fitness, text: Self.text(Self.load))
                ],
                summary: "Weekly distance over 8 weeks", valueLabels: Self.ticks,
                sampleLabels: [SampleLabel(index: 0, text: "1 Nov"), SampleLabel(index: 7, text: "20 Dec")],
                hasBars: true, showsPickedWords: false, height: 120, scrubber: week
            ) { "Week \($0 + 1)" }
        }
        FloodlitCard(title: "A part of the whole", subtitle: "The picked week, 6, has nothing but its part") {
            LineChart(
                series: [
                    LineSeries(
                        name: "All sports", values: Self.load, color: ChartColors.formBandNeutral,
                        text: Self.text(Self.load)),
                    LineSeries(
                        name: "Running", values: Self.running, color: ChartColors.fitness, text: Self.text(Self.running)
                    ),
                ],
                summary: "Load over 8 weeks", valueLabels: Self.ticks, hasBars: true, showsPickedWords: false,
                height: 120, scrubber: coveredWeek
            ) { "Week \($0 + 1)" }
        }
        FloodlitCard(title: "A trend over its days") {
            LineChart(
                series: [
                    LineSeries(
                        name: "Each day", values: Self.days, color: ChartColors.fatigue, isFaint: true,
                        isFaintRead: true, text: Self.text(Self.days)),
                    LineSeries(
                        name: "7-day average", values: Self.trend, color: ChartColors.fatigue,
                        text: Self.text(Self.trend)),
                ],
                summary: "Resting heart rate over 12 days", valueLabels: Self.ticks.suffix(2),
                marks: [SampleMark(index: 11, name: "Latest day", color: FloodlitColors.text)], height: 120
            ) { "Day \($0 + 1)" }
        }
        FloodlitCard(title: "Small lines", subtitle: "With a normal range, with a gap, and with one value") {
            Sparkline(values: Self.days, color: ChartColors.fatigue, normal: 44...50)
            Sparkline(values: Self.load, color: ChartColors.fitness, height: 56)
            Sparkline(values: [48], color: ChartColors.fitness)
        }
    }
}

/// A sample on the page, for the previews.
private struct ChartPreview: View {
    let sample: FloodlitSample

    var body: some View {
        FloodlitPage { FloodlitSampleView(sample: sample) }
    }
}

#Preview("Step bars") { ChartPreview(sample: .stepBars) }

#Preview("Step bars, dark") { ChartPreview(sample: .stepBars).preferredColorScheme(.dark) }

#Preview("Range lanes") { ChartPreview(sample: .rangeLanes) }

#Preview("Range lanes, dark") { ChartPreview(sample: .rangeLanes).preferredColorScheme(.dark) }

#Preview("Season bars") { ChartPreview(sample: .seasonBars) }

#Preview("Season bars, dark") { ChartPreview(sample: .seasonBars).preferredColorScheme(.dark) }

#Preview("Split bars") { ChartPreview(sample: .splitBars) }

#Preview("Split bars, dark") { ChartPreview(sample: .splitBars).preferredColorScheme(.dark) }

#Preview("Line charts") { ChartPreview(sample: .lineCharts) }

#Preview("Line charts, dark") { ChartPreview(sample: .lineCharts).preferredColorScheme(.dark) }

#Preview("Gaps, one value, none") { ChartPreview(sample: .lineChartStates) }

#Preview("Linked charts") { ChartPreview(sample: .linkedCharts) }

#Preview("Trends") { ChartPreview(sample: .trends) }

#Preview("Trends, dark") { ChartPreview(sample: .trends).preferredColorScheme(.dark) }

#Preview("Largest text") {
    ChartPreview(sample: .lineCharts)
        .dynamicTypeSize(.accessibility5)
}
