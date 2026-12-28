import StrideEngine
import SwiftUI

/// Race day (Android `LiveRaceDay`): the plan on a clock, black with very large numbers in both themes, to read at arm's
/// length. It knows the phone's clock and nothing else, so its words say "plan", never "you are".
struct RaceDayView: View {
    let ahead: RaceWeekPage.Ahead
    let clock: RaceClock?
    var saveFailed = false
    @Binding var keepsScreenOn: Bool
    var actions = RaceWeekActions()

    var body: some View {
        ScrollView {
            RaceDayContent(
                ahead: ahead, clock: clock, saveFailed: saveFailed, keepsScreenOn: $keepsScreenOn, actions: actions
            )
            .frame(maxWidth: 720, alignment: .leading)
            .padding(.horizontal, FloodlitSpacing.screen)
            .padding(.vertical, FloodlitSpacing.large)
            .frame(maxWidth: .infinity)
        }
        .background(Color.black.ignoresSafeArea())
        .environment(\.colorScheme, .dark)
    }
}

/// What race day shows, without the scroll view.
struct RaceDayContent: View {
    let ahead: RaceWeekPage.Ahead
    let clock: RaceClock?
    var saveFailed = false
    @Binding var keepsScreenOn: Bool
    var actions = RaceWeekActions()

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xLarge) {
            if saveFailed { RaceNotSaved() }
            switch clock?.phase ?? .unset {
            case .running: running
            case .over: over
            case .unset, .before: beforeStart
            }
            RowGroup {
                SwitchRow(RaceWeekText.screenOn, isOn: $keepsScreenOn)
                    .accessibilityIdentifier(RaceWeekID.screenOn)
            }
            CheckInLine(RaceWeekText.notLive, isQuiet: true)
            // While the clock runs nothing is left to tick off.
            if clock?.phase != .running, let day = ahead.week.week.days.last {
                RaceDayCard(ahead: ahead, day: day, onSave: actions.onSave)
            }
        }
        .foregroundStyle(FloodlitColors.text.color)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RaceWeekID.live)
    }

    // MARK: Before the start

    @ViewBuilder private var beforeStart: some View {
        let start = RaceTimes.text(ahead.startTime)
        if let start {
            RaceBigNumber(
                label: clock?.toStartText.map(RaceWeekText.startsIn) ?? RaceWeekText.startTime, value: start)
        } else {
            RaceBigNumber(label: RaceWeekText.startTime, value: RaceWeekText.notSet)
            StrideButton(RaceWeekText.setTime, action: actions.onPickTime)
                .accessibilityIdentifier(RaceWeekID.startTime)
        }
        if let pacing = ahead.pacing {
            target(pacing)
        }
        if let intake = ahead.week.fuel?.intakes.first {
            RaceNumber(
                label: RaceWeekText.firstFuel, value: RaceWeekText.minute(intake.atMin),
                detail: RaceWeekText.servings(intake))
        }
        StrideButton(RaceWeekText.start, kind: start == nil ? .tonal : .primary) { actions.onSave(.start) }
            .accessibilityIdentifier(RaceWeekID.start)
        if start != nil {
            StrideButton(RaceWeekText.changeTime, kind: .text, action: actions.onPickTime)
                .accessibilityIdentifier(RaceWeekID.startTime)
        }
    }

    @ViewBuilder private func target(_ pacing: RaceDayModel) -> some View {
        if pacing.byEffort {
            RaceNumber(label: RaceWeekText.target, value: RaceWeekText.byFeel, detail: RaceWeekText.tooHot)
        } else {
            RaceNumber(
                label: RaceWeekText.target, value: pacing.targetText,
                detail: "\(RaceWeekText.source(ahead.target, pacing: pacing)) · \(pacing.averagePaceText)")
            if let mark = ahead.firstMark {
                RaceNumber(
                    label: RaceWeekText.passAt(mark), value: mark.cumulativeText, detail: RaceWeekText.startCalm)
            }
        }
    }

    // MARK: On the course

    @ViewBuilder private var running: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            RaceBigNumber(label: RaceWeekText.elapsed, value: clock?.elapsedText ?? "", isClock: true)
                .accessibilityIdentifier(RaceWeekID.clock)
            if let pacing = ahead.pacing, !pacing.byEffort {
                CheckInLine(
                    RaceWeekText.pacingFor(pacing.targetText, RaceWeekText.source(ahead.target, pacing: pacing)))
            }
        }
        if let fuel = clock?.nextFuel {
            RaceNumber(
                label: RaceWeekText.nextFuel, value: clock?.nextFuelInText ?? "",
                detail: RaceWeekText.fuelAt(RaceWeekText.servings(fuel), clock?.nextFuelAtText ?? ""))
        }
        if let split = clock?.nextSplit {
            RaceNumber(label: RaceWeekText.nextSplit(split), value: split.cumulativeText, detail: split.paceText)
        }
        // Quiet, so that nothing competes with the numbers; a wrong tap can be put right on the race page.
        StrideButton(RaceWeekText.finish, kind: .tonal, action: actions.onFinish)
            .accessibilityIdentifier(RaceWeekID.finish)
        correct
    }

    /// Long past the target: the clock has stopped, and what is left is to say that it is done.
    @ViewBuilder private var over: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            Text(RaceWeekText.askTitle)
                .font(StrideFont.display(TypeScale.display))
                .accessibilityAddTraits(.isHeader)
            CheckInLine(RaceWeekText.clockStopped)
        }
        StrideButton(RaceWeekText.finish, action: actions.onFinish)
            .accessibilityIdentifier(RaceWeekID.finish)
        correct
    }

    private var correct: some View {
        StrideButton(RaceWeekText.correct, kind: .text, action: actions.onCorrect)
            .accessibilityIdentifier(RaceWeekID.correct)
    }
}

/// The one number of race day, as wide as the screen. It does not grow with the text size: it fills the line already.
struct RaceBigNumber: View {
    let label: String
    let value: String
    /// It counts, so VoiceOver reads it when asked and not each second.
    var isClock = false

    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            Text(label)
                .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                .ownHeight()
            RaceDigits(value: value, size: horizontalSizeClass == .regular ? 220 : 136)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label)
        .accessibilityValue(value)
        .accessibilityAddTraits(isClock ? .updatesFrequently : .isStaticText)
    }
}

/// A number of the plan, with what it is above it and a line below.
struct RaceNumber: View {
    let label: String
    let value: String
    let detail: String

    @Environment(\.horizontalSizeClass) private var horizontalSizeClass

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            Text(label)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle(FloodlitColors.textMuted.color)
                .ownHeight()
            RaceDigits(value: value, size: horizontalSizeClass == .regular ? 112 : 72)
            UnitText(detail)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .ownHeight()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(label)
        .accessibilityValue("\(value), \(detail)")
    }
}

/// Digits of a fixed size that shrink to the line instead of being cut.
private struct RaceDigits: View {
    let value: String
    let size: CGFloat

    var body: some View {
        DigitHeightLayout {
            Text(value)
                .font(Font.custom(DisplayWeight.bold.fontName, fixedSize: size).monospacedDigit())
                .lineLimit(1)
                .minimumScaleFactor(0.2)
        }
        .foregroundStyle(FloodlitColors.text.color)
    }
}
