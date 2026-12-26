import StrideEngine
import SwiftUI

/// The illness check-in's state (Android `CheckInState`, PLAN-064).
struct PlanCheckInState: Equatable, Sendable {
    var open = false
    var running = false
    /// The answer the shown result is for.
    var selected: CheckInSymptom?
    /// Today's plan after the check-in; nil before one ran.
    var result: CheckInResult?
    /// The check-in could not be worked out.
    var failed = false
    /// What the kept answer means today.
    var hold: CheckInState?
    /// The answer could not be saved or changed, in words.
    var message: String?
}

/// The illness check-in (Android `CheckInContent`): the neck-check questions as one group of choices, then what the
/// check-in changed and why, and the hold the answer puts on the plan. While a cardiac answer stops training only the
/// safety message, the hold and Close are left.
struct PlanCheckInSheet: View {
    let state: PlanCheckInState
    let onCheckIn: (CheckInSymptom) -> Void
    let onClose: () -> Void
    var holdActions = CheckInHoldActions()
    @State private var choice: CheckInSymptom?

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.step4) {
                Text(PlanAdaptText.checkInTitle)
                    .font(StrideFont.display(TypeScale.xLarge))
                    .foregroundStyle(BrandColors.text.color)
                    .accessibilityAddTraits(.isHeader)
                if let message = state.message {
                    PlanBodyText(message, weight: .semiBold)
                }
                if stopped {
                    if let result = state.result, result.halted {
                        PlanCheckInStop(result: result)
                    }
                    holdCard
                } else {
                    questions
                }
                Button(PlanAdaptText.checkInClose, action: onClose)
                    .buttonStyle(.strideText)
                    .frame(maxWidth: .infinity, alignment: .trailing)
                    .accessibilityIdentifier(PlanID.checkInClose)
            }
            .padding(Spacing.step5)
            .frame(maxWidth: 700, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .background(BrandColors.background.color.ignoresSafeArea())
        .onAppear { choice = state.selected }
    }

    /// A milder answer changes nothing now; an answer that cannot be read is asked for again.
    private var stopped: Bool {
        guard let hold = state.hold else { return state.result?.halted == true }
        return hold.stopped && !hold.unreadable
    }

    @ViewBuilder private var holdCard: some View {
        if let hold = state.hold, hold.phase != nil {
            CheckInHoldCard(state: hold, actions: holdActions)
        }
    }

    @ViewBuilder private var questions: some View {
        if state.hold?.unreadable == true {
            PlanBodyText(PlanAdaptText.unreadableEmergency, weight: .bold)
            PlanBodyText(PlanAdaptText.holdUnreadable)
        }
        PlanBodyText(PlanAdaptText.checkInIntro)
        VStack(alignment: .leading, spacing: Spacing.step2) {
            ForEach(CheckInSymptom.allCases, id: \.self) { symptom in
                PlanCheckInChoice(symptom: symptom, selected: choice == symptom) { choice = symptom }
            }
        }
        Button {
            if let choice { onCheckIn(choice) }
        } label: {
            HStack(spacing: Spacing.step3) {
                if state.running {
                    ProgressView()
                }
                Text(PlanAdaptText.checkInSubmit)
            }
            .frame(maxWidth: .infinity)
        }
        .buttonStyle(.stridePrimary)
        .disabled(choice == nil || state.running)
        .accessibilityIdentifier(PlanID.checkInSubmit)
        if state.failed {
            Text(PlanAdaptText.checkInFailed)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(BrandColors.warnText.color)
        } else if let result = state.result {
            PlanCheckInOutcome(result: result)
        }
        if state.hold?.phase != nil, state.hold?.unreadable != true {
            holdCard
        } else {
            PlanBodyText(PlanAdaptText.checkInSaved, muted: true)
            if state.hold?.canDelete == true {
                // Its hold is over, but the answer is still kept.
                Button(PlanAdaptText.deleteAnswer, action: holdActions.onDelete)
                    .buttonStyle(.strideText)
                    .accessibilityIdentifier(PlanID.checkInDelete)
            }
        }
    }
}

/// One neck-check answer: a full-width row that VoiceOver reads as a selectable button.
struct PlanCheckInChoice: View {
    let symptom: CheckInSymptom
    let selected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(alignment: .center, spacing: Spacing.step3) {
                Image(systemName: selected ? "largecircle.fill.circle" : "circle")
                    .foregroundStyle(BrandColors.accentText.color)
                    .accessibilityHidden(true)
                Text(PlanAdaptText.symptom(symptom))
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(BrandColors.text.color)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
            .padding(.vertical, Spacing.step2)
            .frame(minHeight: Spacing.step10)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
        .accessibilityIdentifier(PlanID.symptom(symptom))
    }
}

/// What the check-in changed and why: today's sessions, the reasons, then each changed day (words, never colour).
struct PlanCheckInOutcome: View {
    let result: CheckInResult

    private var today: String {
        result.today.isEmpty ? PlanAdaptText.checkInTodayRest : result.today.joined(separator: ", ")
    }

    var body: some View {
        StrideCard(title: PlanAdaptText.checkInResultTitle) {
            VStack(alignment: .leading, spacing: Spacing.step3) {
                PlanBodyText(PlanAdaptText.checkInToday(today), weight: .semiBold)
                if result.changes.isEmpty {
                    PlanBodyText(PlanAdaptText.checkInNoChange)
                }
                ForEach(Array(result.reasons.enumerated()), id: \.offset) { _, reason in
                    PlanBodyText(PlanAdaptText.reason(reason))
                }
                ForEach(Array(result.changes.enumerated()), id: \.offset) { _, change in
                    PlanDayChangeRow(change: change, showsReason: true)
                }
            }
        }
    }
}

/// The STOP message and the clinician referral, alone (a cardiac red flag).
struct PlanCheckInStop: View {
    let result: CheckInResult

    var body: some View {
        StrideCard(title: PlanAdaptText.checkInStopTitle) {
            VStack(alignment: .leading, spacing: Spacing.step3) {
                ForEach(Array(result.reasons.enumerated()), id: \.offset) { _, reason in
                    PlanBodyText(reason)
                }
            }
        }
        .accessibilityElement(children: .combine)
    }
}
