import StrideEngine
import SwiftUI
import UIKit

extension View {
    /// The check-in sheet of `model`, for Today and the plan.
    func checkInSheet(_ model: PlanModel) -> some View {
        sheet(
            isPresented: Binding(
                get: { model.checkIn.open }, set: { if !$0, model.checkIn.open { model.setCheckInOpen(false) } })
        ) {
            CheckInSheet(state: model.checkIn, actions: CheckInSheetActions(model))
        }
    }
}

/// What the check-in sheet can do.
struct CheckInSheetActions {
    var onTopic: (CheckInTopic) -> Void = { _ in }
    var onIllness: (CheckInSymptom) -> Void = { _ in }
    var onForm: (PainForm) -> Void = { _ in }
    var onPain: () -> Void = {}
    /// The answer to the question about a warning sign: whether the runner has or had it.
    var onSign: (Bool) -> Void = { _ in }
    var onApplyPain: () -> Void = {}
    var onPainAgain: () -> Void = {}
    var onFeel: (_ energy: Int, _ soreness: Int, _ stress: Int) -> Void = { _, _, _ in }
    var hold = CheckInHoldActions()
    var onClose: () -> Void = {}
}

extension CheckInSheetActions {
    @MainActor
    init(_ model: PlanModel) {
        onTopic = { model.checkIn.topic = $0 }
        onIllness = { symptom in Task { await model.runCheckIn(symptom) } }
        onForm = { model.checkIn.form = $0 }
        onPain = { Task { await model.runPain() } }
        onSign = { had in Task { await model.answerSign(had: had) } }
        onApplyPain = { Task { await model.applyPain() } }
        onPainAgain = { model.answerPainAgain() }
        onFeel = { energy, soreness, stress in
            Task { await model.saveFeel(energy: energy, soreness: soreness, stress: stress) }
        }
        hold = model.holdActions
        onClose = { model.setCheckInOpen(false) }
    }
}

/// "How do you feel today?" (IOS-121; Android `CheckInContent`): illness, pain and energy. A question about a warning
/// sign stands alone until it is answered, and while training is stopped for good only the reason, the hold and Close
/// are left.
struct CheckInSheet: View {
    let state: PlanCheckInState
    let actions: CheckInSheetActions
    @AccessibilityFocusState private var focus: CheckInCard?

    /// The iPad has the room for the whole form at once; at half height most of it had to be scrolled to.
    private static var detents: Set<PresentationDetent> {
        UIDevice.current.userInterfaceIdiom == .pad ? [.large] : [.medium, .large]
    }

    init(state: PlanCheckInState, actions: CheckInSheetActions = CheckInSheetActions()) {
        self.state = state
        self.actions = actions
    }

    var body: some View {
        NavigationStack {
            FloodlitPage {
                if let message = state.message {
                    CheckInLine(message, weight: .semiBold)
                }
                if let asking = state.pain.asking {
                    SignQuestionCard(
                        asking: asking, isSaving: state.pain.running, failed: state.pain.signFailed,
                        stopUnsaved: actions.hold.unsaved.any, focus: $focus, onSave: actions.hold.onSave,
                        onAnswer: actions.onSign)
                } else if state.isStopped {
                    stop
                } else {
                    topics
                }
            }
            .accessibilityIdentifier(CheckInID.sheet)
            .navigationTitle(PlanAdaptText.checkInTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(PlanAdaptText.checkInClose, action: actions.onClose)
                        .accessibilityIdentifier(CheckInID.close)
                }
            }
        }
        .presentationDetents(Self.detents)
        .presentationSizing(.page)
        .presentationDragIndicator(.visible)
        .onChange(of: state) { old, new in follow(old, new) }
    }

    /// VoiceOver goes to the card that takes the form's place, and says what failed.
    private func follow(_ old: PlanCheckInState, _ new: PlanCheckInState) {
        let card = new.focus(after: old)
        let news = new.news(after: old)
        guard card != nil || news != nil else { return }
        Task {
            // The card has to be there first.
            try? await Task.sleep(for: .milliseconds(300))
            if let card { focus = card }
            guard let news else { return }
            var words = AttributedString(news)
            // After the card is read, never over it.
            words.accessibilitySpeechAnnouncementPriority = card == nil ? .high : .low
            AccessibilityNotification.Announcement(words).post()
        }
    }

    @ViewBuilder private var stop: some View {
        CheckInStopCard(messages: stopMessages)
            .accessibilityFocused($focus, equals: .stop)
        if let kept = state.kept, kept.holdsIllness {
            CheckInCards(
                checkIn: kept, canTakeBack: state.canTakeBack, actions: actions.hold, underStop: true)
        }
        // The advice of an answer just given has no card of its own to say it.
        if state.pain.advice != nil, state.kept?.holdsIllness != true, actions.hold.unsaved.any {
            NotSavedYet(onSave: actions.hold.onSave)
        }
        // The way to the form that ends it. The advice of an answer just given stands alone.
        if state.stoppedForPain, state.kept?.needsClearance != true, state.pain.advice == nil {
            if let pain = state.kept?.pain {
                PainHoldCard(pain: pain, actions: actions.hold)
            } else {
                CheckInAgainCard(message: CheckInText.painUnreadable, onAgain: { actions.hold.onCheckIn(.pain) })
            }
        }
    }

    /// The reasons of the answer just given; the hold below has them for an older one.
    private var stopMessages: [String] {
        if let advice = state.pain.advice, advice.level == .halt { return advice.messages }
        if let result = state.result, result.halted { return result.reasons }
        if let advice = state.kept?.advice, advice.level == .halt { return advice.messages }
        return []
    }

    @ViewBuilder private var topics: some View {
        FloodlitSwitch(
            segments: CheckInTopic.allCases.map {
                SwitchSegment(value: $0, label: CheckInText.topic($0), id: CheckInID.tab($0))
            },
            selected: state.topic, groupLabel: CheckInText.topics, onSelect: actions.onTopic)
        switch state.topic {
        case .illness:
            IllnessForm(state: state, focus: $focus, onSubmit: actions.onIllness)
            if let kept = state.kept {
                if kept.holdsIllness {
                    CheckInHoldCard(checkIn: kept, canTakeBack: state.canTakeBack, actions: actions.hold)
                }
                DeleteAnswers(checkIn: kept, onDelete: actions.hold.onDeleteAll)
            }
        case .pain:
            PainTopic(state: state, actions: actions, focus: $focus)
            if let kept = state.kept {
                if let pain = kept.pain, state.pain.advice == nil {
                    PainHoldCard(pain: pain, actions: actions.hold, canAnswerAgain: false)
                }
                DeleteAnswers(checkIn: kept, onDelete: actions.hold.onDeleteAll)
            }
        case .energy:
            FloodlitCard {
                CheckInLine(CheckInText.feelIntro)
                FeelForm(
                    feel: state.feel, keepsSheet: state.hasUnsent() || state.feelFailed, onSave: actions.onFeel)
                if state.feelFailed {
                    CheckInProblem(CheckInText.feelFailed)
                } else if state.feel != nil {
                    CheckInLine(CheckInText.feelSaved, weight: .semiBold)
                }
            }
        }
    }
}

/// "Delete my saved answers" for as long as anything is kept.
private struct DeleteAnswers: View {
    let checkIn: CheckInSummary
    let onDelete: () -> Void

    var body: some View {
        if let deleting = checkIn.deleting {
            DeleteAnswersButton(deleting: deleting, planUnreadable: checkIn.planUnreadable, onDelete: onDelete)
        }
    }
}

/// Something did not work, in words and in the colour for it.
struct CheckInProblem: View {
    let text: String

    init(_ text: String) {
        self.text = text
    }

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle(StrideTone.critical.textColor.color)
            .frame(maxWidth: .infinity, alignment: .leading)
            .ownHeight()
    }
}

/// The stop and the referral to a clinician, alone. When to call for help comes first.
private struct CheckInStopCard: View {
    let messages: [String]

    var body: some View {
        FloodlitCard(title: PlanAdaptText.checkInStopTitle) {
            CheckInLine(PlanAdaptText.emergency, weight: .bold)
            ForEach(messages, id: \.self) { CheckInLine($0) }
        }
        .accessibilityElement(children: .combine)
        .accessibilityIdentifier(CheckInID.stop)
    }
}

/// The question about a warning sign in the note (core:shared's `WarningSigns`). Training is stopped already: "yes",
/// closing the sheet and closing the app leave it so.
struct SignQuestionCard: View {
    let asking: SignQuestion
    var isSaving = false
    var failed = false
    /// The stop could not be saved, so it holds only until the app closes.
    var stopUnsaved = false
    var isSavingStop = false
    let focus: AccessibilityFocusState<CheckInCard?>.Binding
    var onSave: () -> Void = {}
    let onAnswer: (Bool) -> Void
    /// A second tap on the button that opened this must not land on the "no".
    @State private var isReady = false

    var body: some View {
        FloodlitCard(title: CheckInText.signTitle) {
            CheckInLine(PlanAdaptText.emergency, weight: .bold)
                .accessibilityFocused(focus, equals: .sign)
            CheckInLine(asking.question)
            CheckInLine(asking.unanswered, isQuiet: true)
            if failed {
                CheckInProblem(CheckInText.signFailed)
            }
            if stopUnsaved {
                NotSavedYet(isSaving: isSavingStop, onSave: onSave)
            }
            StrideButton(asking.yes) { onAnswer(true) }
                .disabled(isSaving)
                .accessibilityIdentifier(CheckInID.signYes)
            StrideButton(asking.no, kind: .text, isLoading: isSaving) {
                if isReady { onAnswer(false) }
            }
            .accessibilityIdentifier(CheckInID.signNo)
        }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(CheckInID.sign)
        .task {
            try? await Task.sleep(for: .milliseconds(500))
            isReady = true
        }
    }
}

/// The neck-check questions as one group of choices, then what the answer changed and why.
private struct IllnessForm: View {
    let state: PlanCheckInState
    let focus: AccessibilityFocusState<CheckInCard?>.Binding
    let onSubmit: (CheckInSymptom) -> Void
    @State private var choice: CheckInSymptom?

    var body: some View {
        if state.kept?.unreadable == true {
            CheckInLine(PlanAdaptText.unreadableEmergency, weight: .bold)
            CheckInLine(PlanAdaptText.holdUnreadable)
        }
        FloodlitCard {
            CheckInLine(PlanAdaptText.checkInIntro)
            ChoiceChips(
                CheckInSymptom.allCases.map {
                    SwitchSegment(value: $0, label: PlanAdaptText.symptom($0), id: CheckInID.option($0))
                },
                selected: choice ?? state.selected, groupLabel: PlanAdaptText.checkInTitle
            ) { choice = $0 }
            StrideButton(PlanAdaptText.checkInSubmit, isLoading: state.running) {
                if let picked = choice ?? state.selected { onSubmit(picked) }
            }
            .disabled((choice ?? state.selected) == nil)
            .accessibilityIdentifier(CheckInID.submit)
            if state.failed {
                CheckInProblem(PlanAdaptText.checkInFailed)
            }
            CheckInLine(PlanAdaptText.checkInSaved, isQuiet: true)
        }
        // A swipe or a tap beside the sheet must not throw away an answer that was not sent; Close still does.
        .interactiveDismissDisabled(state.hasUnsent(illness: choice))
        if let result = state.result, !state.failed {
            IllnessOutcome(result: result, focus: focus)
        }
    }
}

/// Today's sessions after the answer, the reasons, then each changed day (words, never colour).
private struct IllnessOutcome: View {
    let result: CheckInResult
    let focus: AccessibilityFocusState<CheckInCard?>.Binding

    private var today: String {
        result.today.isEmpty ? PlanAdaptText.checkInTodayRest : result.today.joined(separator: ", ")
    }

    var body: some View {
        FloodlitCard(title: PlanAdaptText.checkInResultTitle) {
            CheckInLine(PlanAdaptText.checkInToday(today), weight: .semiBold)
                .accessibilityFocused(focus, equals: .outcome)
            if result.changes.isEmpty {
                CheckInLine(PlanAdaptText.checkInNoChange)
            }
            ForEach(Array(result.reasons.enumerated()), id: \.offset) { _, reason in
                CheckInLine(PlanPageText.reason(reason))
            }
            ForEach(Array(result.changes.enumerated()), id: \.offset) { _, change in
                CheckInDayChange(date: change.date, before: change.before, after: change.after, reason: change.reason)
            }
        }
    }
}

/// One changed day: the day, then "Was …, now …", read as one.
struct CheckInDayChange: View {
    let date: String
    let before: String
    let after: String
    var reason: String?

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
            CheckInLine(PlanDates.day(date), weight: .bold)
            CheckInLine(PlanAdaptText.change(before: before, after: after))
            if let reason {
                CheckInLine(reason, isQuiet: true)
            }
        }
        .accessibilityElement(children: .combine)
    }
}
