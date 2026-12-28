import StrideEngine
import SwiftUI

/// The pain check-in: the form, or in its place the advice for the answer just given (Android `PainCheckInForm`).
struct PainTopic: View {
    let state: PlanCheckInState
    let actions: CheckInSheetActions
    let focus: AccessibilityFocusState<CheckInCard?>.Binding

    var body: some View {
        if let advice = state.pain.advice {
            PainAdviceCard(advice: advice, state: state.pain, focus: focus, onApply: actions.onApplyPain)
            if actions.hold.unsaved.pain {
                NotSavedYet(onSave: actions.hold.onSave)
            }
            StrideButton(CheckInText.again, kind: .text, action: actions.onPainAgain)
                .disabled(state.pain.applying)
                .accessibilityIdentifier(CheckInID.answerAgain)
        } else {
            if state.kept?.painUnreadable == true {
                // The answer that is lost may have been a warning sign.
                CheckInLine(PlanAdaptText.unreadableEmergency, weight: .bold)
                CheckInLine(CheckInText.painUnreadable)
            }
            PainFormCard(form: state.form, state: state.pain, onForm: actions.onForm, onSubmit: actions.onPain)
                // A swipe or a tap beside the sheet must not throw away what was typed; Close still does.
                .interactiveDismissDisabled(state.hasUnsent())
            if actions.hold.unsaved.pain {
                NotSavedYet(onSave: actions.hold.onSave)
            }
        }
    }
}

/// How bad, where, since when, does it change the stride, and an optional note that is read and never kept.
private struct PainFormCard: View {
    let form: PainForm
    let state: PainCheckInState
    let onForm: (PainForm) -> Void
    let onSubmit: () -> Void

    var body: some View {
        FloodlitCard {
            question(CheckInText.severityQuestion) {
                ChoiceChips(
                    PainReport.Severity.allCases.map {
                        SwitchSegment(value: $0, label: CheckInText.severity($0), id: CheckInID.severity($0))
                    },
                    selected: form.severity, groupLabel: CheckInText.severityQuestion
                ) { value in change { $0.severity = value } }
            }
            if form.hurts {
                details
            }
            StrideButton(CheckInText.submit, isLoading: state.running, action: onSubmit)
                .disabled(!form.isComplete)
                .accessibilityIdentifier(CheckInID.painSubmit)
            if state.failed {
                CheckInProblem(PlanAdaptText.checkInFailed)
            }
            CheckInLine(CheckInText.keptHere, isQuiet: true)
        }
    }

    @ViewBuilder private var details: some View {
        question(CheckInText.areaQuestion) {
            ChoiceChips(
                PainReport.Area.allCases.map {
                    SwitchSegment(value: $0, label: CheckInText.area($0), id: CheckInID.area($0))
                },
                selected: form.area, groupLabel: CheckInText.areaQuestion
            ) { value in change { $0.area = value } }
        }
        question(CheckInText.durationQuestion) {
            ChoiceChips(
                PainDuration.allCases.map {
                    SwitchSegment(value: $0, label: CheckInText.duration($0), id: CheckInID.since($0))
                },
                selected: form.duration, groupLabel: CheckInText.durationQuestion
            ) { value in change { $0.duration = value } }
        }
        let changesStride = Binding(get: { form.changesStride }, set: { value in change { $0.changesStride = value } })
        Toggle(isOn: changesStride) {
            CheckInLine(CheckInText.changesStride)
        }
        .tint(FloodlitColors.action.color)
        .frame(minHeight: Spacing.step10)
        .accessibilityIdentifier(CheckInID.stride)
        question(CheckInText.note) {
            TextField(
                CheckInText.note,
                text: Binding(
                    get: { form.note },
                    set: { value in change { $0.note = String(value.prefix(PainForm.noteLimit)) } }),
                axis: .vertical
            )
            .labelsHidden()
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle(FloodlitColors.text.color)
            .lineLimit(2...6)
            .padding(FloodlitSpacing.medium)
            .frame(minHeight: Spacing.step10)
            .background(FloodlitColors.control.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.medium))
            // What is typed here must not reach the keyboard's suggestions.
            .autocorrectionDisabled()
            .accessibilityHint(CheckInText.noteHint)
            .accessibilityIdentifier(CheckInID.note)
            CheckInLine(CheckInText.noteHint, isQuiet: true)
        }
    }

    private func question<Content: View>(_ title: String, @ViewBuilder content: () -> Content) -> some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
            CheckInLine(title, weight: .semiBold)
                .accessibilityAddTraits(.isHeader)
            content()
        }
    }

    private func change(_ edit: (inout PainForm) -> Void) {
        var next = form
        edit(&next)
        onForm(next)
    }
}

/// The advice, most important first, then what would change in the plan and the button that changes it. It names no
/// injury: every sentence is the engine's.
struct PainAdviceCard: View {
    private static let shownChanges = 4

    let advice: PainAdvice
    let state: PainCheckInState
    let focus: AccessibilityFocusState<CheckInCard?>.Binding
    let onApply: () -> Void

    var body: some View {
        FloodlitCard(title: CheckInText.advice(advice.level)) {
            ForEach(Array(advice.messages.enumerated()), id: \.offset) { index, message in
                if index == 0 {
                    CheckInLine(message).accessibilityFocused(focus, equals: .advice)
                } else {
                    CheckInLine(message)
                }
            }
            if let day = advice.recheckOn {
                CheckInLine(CheckInText.recheck(PlanDates.day(day)), weight: .semiBold)
            }
            ForEach(Array(advice.changes.prefix(Self.shownChanges).enumerated()), id: \.offset) { _, change in
                CheckInDayChange(date: change.date, before: change.before, after: change.after)
            }
            if advice.changes.count > Self.shownChanges {
                CheckInLine(CheckInText.more(advice.changes.count - Self.shownChanges), isQuiet: true)
            }
            if state.applied {
                CheckInLine(CheckInText.applied, weight: .semiBold)
            } else if advice.canApply {
                if state.planChanged {
                    Text(CheckInText.planChanged)
                        .font(StrideFont.body(TypeScale.medium))
                        .foregroundStyle(StrideTone.caution.textColor.color)
                        .ownHeight()
                        .accessibilityIdentifier(CheckInID.changed)
                }
                StrideButton(CheckInText.apply, isLoading: state.applying, action: onApply)
                    .accessibilityIdentifier(CheckInID.apply)
            }
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(CheckInID.advice)
    }
}
