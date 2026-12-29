import StrideEngine
import SwiftUI

extension StepStatus {
    /// Every status has its own mark and word, so the colour is never the only cue.
    var tone: StrideTone {
        switch self {
        case .onTarget: .positive
        case .aLittleFast, .aLittleSlow, .cutShort: .caution
        case .notFound, .couldNotCompare: .neutral
        }
    }

    var icon: StrideGlyph {
        switch self {
        case .onTarget: .system("checkmark")
        case .aLittleFast: .system("arrow.up")
        case .aLittleSlow: .system("arrow.down")
        case .cutShort: .system("scissors")
        case .notFound: .system("questionmark")
        case .couldNotCompare: .system("eye.slash")
        }
    }
}

/// A status's mark in a tinted circle.
private struct StatusMark: View {
    let status: StepStatus
    var size: CGFloat = 16

    var body: some View {
        GlyphImage(status.icon, size: size)
            .foregroundStyle(status.tone.textColor.color)
            .padding(FloodlitSpacing.small)
            .background(status.tone.markColor.color.opacity(0.18), in: Circle())
    }
}

/// "Did you hit it?" (Android `ExecutionCard`): the engine's word and sentence, then each step against its target. The
/// faster steps are what the session was about, so the easy ones wait behind a button when there are both.
struct RunResultCard: View {
    let result: RunDetail.Execution
    @State private var showsAll = false

    private var keySteps: [RunDetail.Step] { result.steps.filter(\.key) }
    private var folds: Bool { !keySteps.isEmpty && keySteps.count < result.steps.count }

    var body: some View {
        let steps = showsAll || !folds ? result.steps : keySteps
        FloodlitCard(title: RunsText.result) {
            SideBySide(alignment: .center) {
                StatusMark(status: result.status, size: 24)
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    Text(result.statusText)
                        .font(StrideFont.body(TypeScale.xLarge, weight: .semiBold))
                        .foregroundStyle(result.status.tone.textColor.color)
                    UnitText(result.summary)
                        .font(StrideFont.body(TypeScale.small))
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
            .accessibilityElement(children: .combine)
            ForEach(steps.indices, id: \.self) { index in
                RunStepRow(step: steps[index])
            }
            if folds {
                StrideButton(
                    showsAll ? RunsText.showLess : RunsText.showAll(result.steps.count), kind: .text
                ) { showsAll.toggle() }
                .padding(.leading, -FloodlitSpacing.medium)
                .accessibilityIdentifier(RunDetailID.steps)
            }
            ForEach(result.notes, id: \.self) { note in
                UnitText(note)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RunDetailID.result)
    }
}

private struct RunStepRow: View {
    let step: RunDetail.Step
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var details: String? {
        let parts = [step.gradeAdjustedPaceText.map(RunsText.onTheFlat), step.heartRateText].compactMap { $0 }
        return parts.isEmpty ? nil : parts.joined(separator: " · ")
    }

    var body: some View {
        SideBySide(alignment: .center) {
            StatusMark(status: step.status)
            VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                Text(step.label)
                    .font(StrideFont.body(TypeScale.small, weight: step.key ? .semiBold : .regular))
                Group {
                    UnitText(RunsText.asked(step.plannedText, at: step.targetPaceText))
                    if let details {
                        UnitText(details)
                    }
                }
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(FloodlitColors.textMuted.color)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            VStack(
                alignment: dynamicTypeSize.isAccessibilitySize ? .leading : .trailing, spacing: FloodlitSpacing.xxSmall
            ) {
                if let ran = step.actualPaceText ?? step.actualText {
                    UnitText(ran)
                        .font(StrideFont.display(NumeralScale.row, weight: .semiBold))
                }
                Text(step.statusText)
                    .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                    .foregroundStyle(step.status.tone.textColor.color)
            }
        }
        .padding(FloodlitSpacing.medium)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(FloodlitColors.surfaceRaised.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.large))
        .accessibilityElement(children: .combine)
    }
}

/// The planned session this run was: opens its page, where the match can be changed.
struct RunSessionLink: View {
    let session: PlannedSessionLink

    var body: some View {
        RowGroup {
            NavigationLink(value: Self.route(session)) {
                LinkRowLabel(
                    session.title,
                    subtitle: [RunsText.plannedSession, PlanDates.day(session.date), session.statusText]
                        .joined(separator: " · "),
                    icon: .brand(.calendar))
            }
            .buttonStyle(.floodlitPress)
            .accessibilityIdentifier(RunDetailID.session)
        }
    }

    /// The session's place on its day is at the end of its key, `<date>.<index>`.
    nonisolated static func route(_ session: PlannedSessionLink) -> Route {
        let index = session.key.split(separator: ".").last.flatMap { Int($0) } ?? 0
        return .session(date: session.date, index: index)
    }
}

/// "Did you hold up?" (Android `FadeCard`): early against late in a long run, and that it is only a hint.
struct RunFadeCard: View {
    let fade: RunDetail.Fade

    private var tone: StrideTone {
        switch fade.word {
        case .held: .positive
        case .someFade, .faded: .caution
        case nil: .neutral
        }
    }

    var body: some View {
        FloodlitCard(title: RunsText.fade) {
            if fade.comparable {
                Text(fade.title)
                    .font(StrideFont.body(TypeScale.xLarge, weight: .semiBold))
                    .foregroundStyle(tone.textColor.color)
            }
            UnitText(fade.text)
                .font(StrideFont.body(TypeScale.small))
            if let caveat = fade.caveat {
                UnitText(caveat)
                    .font(StrideFont.body(TypeScale.xSmall))
                    .foregroundStyle(FloodlitColors.textMuted.color)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RunDetailID.fade)
    }
}

/// Time in each heart-rate zone. At the accessibility text sizes the numbers stand over their bar.
struct RunZonesCard: View {
    let zones: [RunZoneBar]
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize
    @ScaledMetric(relativeTo: .caption) private var barHeight: CGFloat = 12

    var body: some View {
        FloodlitCard(title: RunsText.zones) {
            ChartEntry { progress in
                Group {
                    if dynamicTypeSize.isAccessibilitySize {
                        VStack(alignment: .leading, spacing: FloodlitSpacing.medium) {
                            ForEach(zones, id: \.number) { zone in
                                VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
                                    name(zone)
                                    value(zone)
                                    bar(zone, progress)
                                }
                            }
                        }
                    } else {
                        Grid(horizontalSpacing: FloodlitSpacing.small, verticalSpacing: FloodlitSpacing.small) {
                            ForEach(zones, id: \.number) { zone in
                                GridRow {
                                    name(zone)
                                    bar(zone, progress)
                                    value(zone).gridColumnAlignment(.trailing)
                                }
                            }
                        }
                    }
                }
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(RunsText.zonesSummary(zones))
            .accessibilityAddTraits(.isImage)
        }
    }

    private func name(_ zone: RunZoneBar) -> some View {
        Text(RunsText.zone(zone.number))
            .font(StrideFont.body(TypeScale.small, weight: .semiBold))
    }

    private func value(_ zone: RunZoneBar) -> some View {
        Text("\(zone.shareText) · \(zone.timeText)")
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(FloodlitColors.textMuted.color)
            .ownHeight()
    }

    private func bar(_ zone: RunZoneBar, _ progress: CGFloat) -> some View {
        let index = zone.number - 1
        let color = ChartColors.zones.indices.contains(index) ? ChartColors.zones[index] : ChartColors.axis
        return FractionBar(fraction: zone.fraction * progress)
            .fill(color.color)
            .flipsForRightToLeftLayoutDirection(true)
            .background(FloodlitColors.track.color, in: Capsule(style: .circular))
            .frame(maxWidth: .infinity, minHeight: barHeight, maxHeight: barHeight)
    }
}

private struct FractionBar: Shape {
    var fraction: CGFloat

    var animatableData: CGFloat {
        get { fraction }
        set { fraction = newValue }
    }

    func path(in rect: CGRect) -> Path {
        let bar = CGRect(x: rect.minX, y: rect.minY, width: rect.width * fraction, height: rect.height)
        return Path(roundedRect: bar, cornerRadius: min(bar.width, bar.height) / 2)
    }
}

/// How the run's load was worked out, and the efficiency numbers, for whoever wants them.
struct RunLoadCard: View {
    let load: RunLoadDetails

    var body: some View {
        FloodlitCard(title: RunsText.loadDetails, subtitle: RunsText.method(load.method)) {
            ForEach(load.figures, id: \.kind) { figure in
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    EndsOrStacked(spacing: FloodlitSpacing.medium, lineSpacing: FloodlitSpacing.xxSmall) {
                        Text(figure.kind == .load ? RunsText.trainingLoad : RunsText.label(figure.kind))
                            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                        Text([figure.value, figure.unit].compactMap { $0 }.joined(separator: "\u{00A0}"))
                            .font(StrideFont.display(NumeralScale.row, weight: .semiBold))
                    }
                    if let meaning = RunsText.meaning(figure.kind, method: load.method) {
                        UnitText(meaning)
                            .font(StrideFont.body(TypeScale.small))
                            .foregroundStyle(FloodlitColors.textMuted.color)
                    }
                }
                .accessibilityElement(children: .combine)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RunDetailID.load)
    }
}
