import Charts
import StrideEngine
import SwiftUI

/// Fitness, fatigue and form over the selected range (Android `PmcCard`).
struct PmcCard: View {
    let card: PmcCardModel

    private var series: [ChartSeries] {
        [
            ChartSeries(
                name: "Fitness (CTL)", color: ChartColors.fitness, dash: [], latest: card.latestCtl,
                values: card.points.map { ChartValue(date: $0.date, value: $0.ctl, text: $0.ctlText) }),
            ChartSeries(
                name: "Fatigue (ATL)", color: ChartColors.fatigue, dash: [6, 3], latest: card.latestAtl,
                values: card.points.map { ChartValue(date: $0.date, value: $0.atl, text: $0.atlText) }),
            ChartSeries(
                name: "Form (TSB)", color: ChartColors.form, dash: [2, 3], latest: card.latestTsb,
                values: card.points.map { ChartValue(date: $0.date, value: $0.tsb, text: $0.tsbText) }),
        ]
    }

    private var summary: String {
        guard let ctl = card.latestCtl, let atl = card.latestAtl, let tsb = card.latestTsb else {
            return "Performance management chart, no data"
        }
        let days = card.days == 1 ? "1 day" : "\(card.days) days"
        return "Performance management chart over \(days). Latest fitness \(ctl), fatigue \(atl), form \(tsb)."
    }

    var body: some View {
        let ramp = card.ramp.map { "Fitness ramp \($0) CTL/week" }
        return StrideCard(title: "Fitness, fatigue & form", subtitle: ramp) {
            ChartLegend(series: series)
            FitnessLineChart(
                series: series, xLabels: card.xLabels, yTicks: card.yTicks, height: FitnessLayout.chartHeight,
                zeroLine: true
            )
            .accessibilityElement(children: .combine)
            .accessibilityLabel("\(summary) \(ChartAxisWords.describe(dates: card.xLabels, ticks: card.yTicks))")
            .accessibilityChartDescriptor(
                LineAudioGraph(
                    title: "Fitness, fatigue and form", summary: summary, series: series, ticks: card.yTicks))
            FitnessNote(
                text: "Fitness is your 42-day training load, fatigue the 7-day load; form is yesterday's fitness "
                    + "minus fatigue.")
        }
        .accessibilityIdentifier(FitnessID.pmc)
    }
}

/// The acute:chronic workload ratio with its sweet spot and spike line (Android `AcwrCard`).
struct AcwrCard: View {
    let card: AcwrCardModel

    private var series: [ChartSeries] {
        [
            ChartSeries(
                name: "ACWR", color: ChartColors.fitness, dash: [], latest: card.latest,
                values: card.points.map {
                    ChartValue(date: $0.date, value: $0.acwr, text: $0.acwrText, flagged: $0.spike)
                })
        ]
    }

    private var summary: String {
        let days = card.days == 1 ? "1 day" : "\(card.days) days"
        let spikes = card.spikeDays == 1 ? "1 day" : "\(card.spikeDays) days"
        let now = card.latest.map { ", now \($0)" } ?? ""
        return "Acute to chronic workload ratio over \(days)\(now), \(spikes) above \(card.spikeText)."
    }

    var body: some View {
        StrideCard(title: "Acute:chronic workload", subtitle: card.latest.map { "Now \($0)" }) {
            FitnessLineChart(
                series: series, xLabels: card.xLabels, yTicks: card.yTicks, height: FitnessLayout.smallChartHeight,
                band: ChartBand(low: card.sweetSpotMin, high: card.sweetSpotMax, color: ChartColors.formBandOptimal),
                threshold: ChartThreshold(value: card.spike, color: ChartColors.formBandOverreaching)
            )
            .accessibilityElement(children: .combine)
            .accessibilityLabel("\(summary) \(ChartAxisWords.describe(dates: card.xLabels, ticks: card.yTicks))")
            .accessibilityChartDescriptor(
                LineAudioGraph(title: "Acute:chronic workload", summary: summary, series: series, ticks: card.yTicks))
            FitnessNote(
                text: "Last 7 days of load against the last 28. Between \(card.sweetSpotMinText) and "
                    + "\(card.sweetSpotMaxText) (the shaded band) is the usual sweet spot; above \(card.spikeText) "
                    + "(the dashed line, triangles) load rose quickly. One signal among several, not a prediction.")
        }
        .accessibilityIdentifier(FitnessID.acwr)
    }
}

/// Garmin resting HR over the readiness window with its baseline band (Android `RestingHrCard`, RACE-024).
struct RestingHrCard: View {
    let card: RestingHrCardModel

    private var series: [ChartSeries] {
        [
            ChartSeries(
                name: "Resting HR", color: ChartColors.fatigue, dash: [], latest: card.latestText,
                values: card.points.map { ChartValue(date: $0.date, value: $0.bpm, text: $0.bpmText) })
        ]
    }

    private var subtitle: String {
        let days = card.days == 1 ? "Last 1 day" : "Last \(card.days) days"
        return card.baselineText.map { "\(days) · baseline \($0) bpm" } ?? days
    }

    private var summary: String {
        let days = card.days == 1 ? "1 day" : "\(card.days) days"
        let latest = card.latestText ?? "–"
        return "Resting heart rate over the last \(days): \(card.readings) readings, latest \(latest) bpm"
    }

    private var band: ChartBand? {
        guard let low = card.bandLow, let high = card.bandHigh else { return nil }
        return ChartBand(low: low, high: high, color: ChartColors.formBandOptimal)
    }

    private var baseline: ChartThreshold? {
        card.baseline.map { ChartThreshold(value: $0, color: ChartColors.formBandNeutral) }
    }

    var body: some View {
        StrideCard(title: "Resting heart rate", subtitle: subtitle) {
            RestingHrStatus(flag: card.flag)
            FitnessLineChart(
                series: series, xLabels: card.xLabels, yTicks: card.yTicks, height: FitnessLayout.smallChartHeight,
                band: band, threshold: baseline, showsPoints: true
            )
            .accessibilityElement(children: .combine)
            .accessibilityLabel("\(summary) \(ChartAxisWords.describe(dates: card.xLabels, ticks: card.yTicks))")
            .accessibilityChartDescriptor(
                LineAudioGraph(title: "Resting heart rate", summary: summary, series: series, ticks: card.yTicks))
            Text(card.reason)
                .font(StrideFont.body(TypeScale.medium))
                .foregroundStyle(BrandColors.text.color)
            FitnessNote(
                text: "From your Garmin. The band is your 30-day baseline, ± 5 bpm or 2 standard deviations "
                    + "(whichever is tighter). A reading or a 7-day average above it can mean illness, poor recovery "
                    + "or overreaching, and lowers readiness.")
        }
        .accessibilityIdentifier(FitnessID.restingHr)
    }
}

/// The resting-HR flag as a pill: an icon and a word, so colour never carries it alone.
struct RestingHrStatus: View {
    let flag: String

    /// The pill's word, icon and colour.
    private struct Look {
        let text: String
        let icon: StrideIcon
        let color: ColorToken
    }

    private var label: Look {
        switch flag {
        case "normal": Look(text: "Normal", icon: .heartbeat, color: BrandColors.accent2Text)
        case "elevated": Look(text: "Elevated", icon: .thermometer, color: BrandColors.dangerText)
        default: Look(text: "Not enough data", icon: .hourglassMedium, color: BrandColors.textMuted)
        }
    }

    var body: some View {
        HStack(spacing: Spacing.step2) {
            label.icon.image
                .resizable()
                .scaledToFit()
                .frame(width: Spacing.step5, height: Spacing.step5)
                .accessibilityHidden(true)
            Text(label.text)
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
        }
        .foregroundStyle(label.color.color)
        .padding(.horizontal, Spacing.step4)
        .padding(.vertical, Spacing.step2)
        .overlay {
            Capsule().strokeBorder(label.color.color, lineWidth: 1)
        }
        .accessibilityElement(children: .combine)
        .accessibilityLabel("Status: \(label.text)")
    }
}

/// An explanation under a chart.
struct FitnessNote: View {
    let text: String

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(BrandColors.textMuted.color)
            .fixedSize(horizontal: false, vertical: true)
    }
}

/// The legend: each series' line style, name and latest value, so the lines are told apart without colour.
struct ChartLegend: View {
    let series: [ChartSeries]

    var body: some View {
        // One item per line: the names grow with Dynamic Type and wrap instead of being cut.
        VStack(alignment: .leading, spacing: Spacing.step2) { items }
            .accessibilityElement(children: .combine)
    }

    private var items: some View {
        ForEach(series) { line in
            HStack(spacing: Spacing.step2) {
                LegendSwatch(color: line.color, dash: line.dash)
                Text(line.latest.map { "\(line.name) \($0)" } ?? line.name)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(BrandColors.text.color)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}

/// A short sample of a series' line.
struct LegendSwatch: View {
    let color: ColorToken
    let dash: [CGFloat]

    var body: some View {
        Path { path in
            path.move(to: CGPoint(x: 0, y: Spacing.step3 / 2))
            path.addLine(to: CGPoint(x: Spacing.step7, y: Spacing.step3 / 2))
        }
        .stroke(color.color, style: StrokeStyle(lineWidth: FitnessLayout.lineWidth, dash: dash))
        .frame(width: Spacing.step7, height: Spacing.step3)
        .accessibilityHidden(true)
    }
}
