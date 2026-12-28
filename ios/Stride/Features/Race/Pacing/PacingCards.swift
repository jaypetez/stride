import StrideEngine
import SwiftUI

/// The same effort all the way, or easier at the start.
struct PacingStrategyCard: View {
    let isNegative: Bool
    /// "First half 52:30, second half 52:30".
    let halves: String?
    let onSave: (PacingEdit) -> Void

    var body: some View {
        FloodlitCard(title: PacingText.strategy) {
            FloodlitSwitch(
                segments: [
                    SwitchSegment(value: false, label: PacingText.even, id: PacingID.even),
                    SwitchSegment(value: true, label: PacingText.negative, id: PacingID.negative),
                ], selected: isNegative, groupLabel: PacingText.strategy
            ) { onSave(.negativeSplit($0)) }
            CheckInLine(isNegative ? PacingText.negativeHelp : PacingText.evenHelp)
            if let halves { CheckInLine("\(halves).", isQuiet: true) }
        }
    }
}

/// The course file, which stays on the phone, and its hills with the planned pace over them.
struct PacingCourseCard: View {
    let ahead: PacingPage.Ahead
    /// "120 m up, 118 m down".
    let climb: String?
    let problem: String?
    let isReading: Bool
    let actions: PacingActions

    private var subtitle: String? {
        let words = ahead.hasCourse ? [ahead.courseName, climb].compactMap { $0 } : []
        return words.isEmpty ? nil : words.joined(separator: " · ")
    }

    var body: some View {
        FloodlitCard(title: PacingText.course, subtitle: subtitle) {
            if let picture = ahead.coursePicture {
                CourseChart(course: picture)
            } else if !ahead.hasCourse {
                CheckInLine(PacingText.courseHelp)
            }
            if let problem {
                VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                    StatusPill(text: PacingText.courseProblem, tone: .critical)
                    CheckInLine(problem)
                }
                .accessibilityElement(children: .combine)
                .accessibilityIdentifier(PacingID.courseProblem)
            }
            StrideButton(
                ahead.hasCourse ? PacingText.replaceCourse : PacingText.pickCourse, icon: .system("doc"),
                kind: .tonal, isLoading: isReading, action: actions.onPickCourse
            )
            .accessibilityIdentifier(PacingID.pickCourse)
            if ahead.hasCourse {
                StrideButton(PacingText.removeCourse, kind: .text, action: actions.onRemoveCourse)
                    .accessibilityIdentifier(PacingID.removeCourse)
            }
            CheckInLine(PacingText.coursePrivate, isQuiet: true)
        }
    }
}

/// The forecast, which only ever slows the splits.
struct PacingWeatherCard: View {
    let ahead: PacingPage.Ahead
    let heat: HeatView?
    let onSave: (PacingEdit) -> Void

    var body: some View {
        FloodlitCard(title: PacingText.weather) {
            if let weather = ahead.weather {
                DegreeStepper(
                    title: PacingText.temperature, value: weather.tempText, less: PacingText.cooler,
                    more: PacingText.warmer, onLess: step(weather.cooler), onMore: step(weather.warmer))
                DegreeStepper(
                    title: PacingText.dewPoint, value: weather.dewText, less: PacingText.drier,
                    more: PacingText.moreHumid, onLess: step(weather.drier), onMore: step(weather.moreHumid))
                if let heat {
                    VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                        StatusPill(text: heat.statusText, tone: heat.status.tone)
                        CheckInLine(heat.note)
                    }
                    .accessibilityElement(children: .combine)
                }
                CheckInLine(PacingText.dewPointHelp, isQuiet: true)
                StrideButton(PacingText.removeWeather, kind: .text) { onSave(.conditions(nil)) }
                    .accessibilityIdentifier(PacingID.removeWeather)
            } else {
                CheckInLine(PacingText.weatherHelp)
                StrideButton(PacingText.addWeather, icon: .system("thermometer.medium"), kind: .tonal) {
                    onSave(.conditions(ahead.firstConditions))
                }
                .accessibilityIdentifier(PacingID.addWeather)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PacingID.weather)
        .onChange(of: heat?.statusText) { _, status in
            if let status { AccessibilityNotification.Announcement(status).post() }
        }
    }

    /// Nil, so that the button is off, when the engine does not go further.
    private func step(_ next: ExpectedConditions?) -> (() -> Void)? {
        next.map { next in { onSave(.conditions(next)) } }
    }
}

extension HeatView.Status {
    var tone: StrideTone {
        switch self {
        case .ok: .positive
        case .slower: .caution
        case .tooHot: .critical
        }
    }
}

/// Each km or mile with its pace and the clock at its end; five at a time until all are asked for.
struct PacingSplitsCard: View {
    let ahead: PacingPage.Ahead
    let splits: [RaceDaySplit]
    let onSave: (PacingEdit) -> Void

    @State private var showsAll = false
    @State private var readied = 0
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private var shown: [RaceDaySplit] { showsAll ? splits : ahead.brief ?? splits }
    private var unit: String { ahead.perMile ? "mi" : "km" }

    var body: some View {
        FloodlitCard(title: PacingText.splits) {
            FloodlitSwitch(
                segments: [
                    SwitchSegment(value: false, label: PacingText.kilometres, id: PacingID.kilometres),
                    SwitchSegment(value: true, label: PacingText.miles, id: PacingID.miles),
                ], selected: ahead.perMile, groupLabel: PacingText.splits
            ) { onSave(.miles($0)) }
            table
            if ahead.brief != nil {
                StrideButton(
                    showsAll ? PacingText.showFewer : PacingText.showAll(splits.count), kind: .text
                ) { showsAll.toggle() }
                .accessibilityIdentifier(PacingID.allSplits)
            }
            StrideButton(
                ahead.ready ? PacingText.ready : PacingText.markReady, icon: ahead.ready ? .system("checkmark") : nil,
                kind: .tonal
            ) {
                if !ahead.ready { readied += 1 }
                onSave(.ready(!ahead.ready))
            }
            .accessibilityAddTraits(ahead.ready ? .isSelected : [])
            .accessibilityIdentifier(PacingID.ready)
            .strideHaptic(.confirm, trigger: readied)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PacingID.splits)
    }

    private var table: some View {
        VStack(alignment: .leading, spacing: 0) {
            // Each row says its own unit where the columns go under each other, and to VoiceOver.
            if !dynamicTypeSize.isAccessibilitySize {
                HStack(spacing: FloodlitSpacing.small) {
                    heading(unit, .leading)
                    heading(PacingText.pace, .trailing)
                    heading(PacingText.clock, .trailing)
                }
                .padding(.vertical, FloodlitSpacing.small)
                .accessibilityHidden(true)
            }
            ForEach(shown) { split in
                Divider()
                row(split)
            }
        }
    }

    private func heading(_ text: String, _ alignment: Alignment) -> some View {
        Text(text)
            .font(StrideFont.body(TypeScale.small, weight: .semiBold))
            .foregroundStyle(FloodlitColors.textMuted.color)
            .frame(maxWidth: .infinity, alignment: alignment)
    }

    private func row(_ split: RaceDaySplit) -> some View {
        let isLarge = dynamicTypeSize.isAccessibilitySize
        let grade = split.gradeText.map { " \($0)" } ?? ""
        return SideBySide(spacing: FloodlitSpacing.small) {
            cell(isLarge ? "\(split.label) \(unit)" : split.label, .leading)
            // The slope is left out at a large text size; the chart still shows it.
            cell(isLarge ? split.paceText : split.paceText + grade, isLarge ? .leading : .trailing)
            cell(split.cumulativeText, isLarge ? .leading : .trailing)
        }
        .padding(.vertical, FloodlitSpacing.small)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(Self.spoken(split, unit: unit))
    }

    /// "5 km, 4:59 /km, +1.2%, 24:53".
    static func spoken(_ split: RaceDaySplit, unit: String) -> String {
        ["\(split.label) \(unit)", split.paceText, split.gradeText, split.cumulativeText].compactMap { $0 }
            .joined(separator: ", ")
    }

    private func cell(_ text: String, _ alignment: Alignment) -> some View {
        Text(text)
            .font(StrideFont.display(NumeralScale.row))
            .lineLimit(1)
            .minimumScaleFactor(0.6)
            .frame(maxWidth: .infinity, alignment: alignment)
    }
}

/// How rested the plan leaves the runner on race morning.
struct PacingFormCard: View {
    let form: RaceDayModel.Form

    var body: some View {
        FloodlitCard(title: PacingText.form, subtitle: PacingText.formEstimate) {
            CheckInLine(PacingText.formValue(form.statusText, form.formText), weight: .semiBold)
            CheckInLine(form.note)
        }
    }
}
