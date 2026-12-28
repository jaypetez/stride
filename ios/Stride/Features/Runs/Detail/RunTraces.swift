import StrideEngine
import SwiftUI

/// Pace, heart rate and elevation over the run (Android `RunTraces`): one line each over the same moments, so that one
/// drag reads all of them. The small route shows the moment too, as the map has usually scrolled away.
struct RunTracesCard: View {
    let page: RunPage
    let route: RouteModel?
    let scrubber: ChartScrubber

    var body: some View {
        FloodlitCard {
            RunTracesHeading(moments: page.moments, route: route, scrubber: scrubber)
            ForEach(page.traces, id: \.kind) { trace in
                RunTraceLane(
                    trace: trace, moments: page.moments,
                    timeLabels: trace.kind == page.traces.last?.kind ? page.timeLabels : [], scrubber: scrubber)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RunDetailID.traces)
    }
}

/// The card's title with the picked moment under it, "4.20 km · 23:10". Its own view, so that a drag only draws this.
private struct RunTracesHeading: View {
    let moments: [String]
    let route: RouteModel?
    let scrubber: ChartScrubber

    var body: some View {
        SideBySide(alignment: .center) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                Text(RunsText.traces)
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                    .accessibilityAddTraits(.isHeader)
                Text(scrubber.picked(of: moments.count).map { moments[$0] } ?? RunsText.tracesHint)
                    .font(StrideFont.body(TypeScale.small))
                    .monospacedDigit()
                    .foregroundStyle(FloodlitColors.textMuted.color)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            if let route, route.small.spots.contains(where: { $0 != nil }) {
                RunSmallRoute(route: route.small, scrubber: scrubber)
            }
        }
    }
}

/// The route in a small box, with the picked moment on it.
private struct RunSmallRoute: View {
    let route: SmallRoute
    let scrubber: ChartScrubber

    var body: some View {
        Path { path in
            path.addLines(route.line.points)
        }
        .stroke(RouteColors.line.color, style: StrokeStyle(lineWidth: 2.5, lineCap: .round, lineJoin: .round))
        .overlay { RunSpot(spots: route.spots, scrubber: scrubber, radius: 5) }
        .frame(width: SmallRoute.side, height: SmallRoute.side)
        .background(FloodlitColors.surfaceRaised.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.medium))
        .accessibilityHidden(true)
    }
}

/// One line with its name and range over it.
private struct RunTraceLane: View {
    let trace: RunTrace
    let moments: [String]
    let timeLabels: [RunTimeLabel]
    let scrubber: ChartScrubber

    @ScaledMetric(relativeTo: .caption) private var swatch: CGFloat = 14

    private var name: String { RunsText.label(trace.kind) }

    private var color: ColorToken {
        switch trace.kind {
        case .pace: ChartColors.fitness
        case .heartRate: ChartColors.fatigue
        case .elevation: ChartColors.axis
        }
    }

    var body: some View {
        let (texts, unit, moments) = (trace.texts, trace.unit, moments)
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            EndsOrStacked(spacing: FloodlitSpacing.medium, lineSpacing: FloodlitSpacing.xxSmall) {
                HStack(spacing: FloodlitSpacing.small) {
                    Capsule(style: .circular)
                        .fill(color.color)
                        .frame(width: swatch, height: 4)
                    Text(name)
                        .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                }
                UnitText(["\(trace.from) – \(trace.to)", unit].compactMap { $0 }.joined(separator: " "))
                    .font(StrideFont.body(TypeScale.small, weight: .semiBold))
            }
            // The chart's own summary says the same.
            .accessibilityHidden(true)
            LineChart(
                series: [
                    LineSeries(name: name, values: trace.values, color: color) { index in
                        guard texts.indices.contains(index), let text = texts[index] else { return "" }
                        return [text, unit].compactMap { $0 }.joined(separator: " ")
                    }
                ],
                summary: RunsText.summary(trace),
                valueLabels: trace.ticks.map { ValueLabel(value: $0.value, text: $0.label) },
                sampleLabels: timeLabels.map { SampleLabel(index: $0.index, text: $0.text) },
                isInverted: trace.inverted, height: 96, scrubber: scrubber
            ) { index in
                moments.indices.contains(index) ? moments[index] : ""
            }
        }
    }
}
