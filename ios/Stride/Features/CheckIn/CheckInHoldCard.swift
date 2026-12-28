import StrideEngine
import SwiftUI

/// What the runner can do about a kept answer.
struct CheckInHoldActions {
    /// Opens the check-in at a topic.
    var onCheckIn: (CheckInTopic) -> Void = { _ in }
    /// The runner confirmed that a clinician has cleared them.
    var onCleared: () -> Void = {}
    var onTakeBack: () -> Void = {}
    /// Deletes the illness answer.
    var onDelete: () -> Void = {}
    var onDeletePain: () -> Void = {}
    /// Deletes every answer that can be deleted.
    var onDeleteAll: () -> Void = {}
    /// Saves the eased plan of the kept pain answer.
    var onApplyPain: () -> Void = {}
    /// The answers that are not saved yet, and "Try again".
    var unsaved = UnsavedAnswers()
    var onSave: () -> Void = {}
}

/// An answer, or the stop for a note, that the phone could not save (#1322; Android `NotSavedYet`): it is lost when the
/// app closes, unless `onSave` works.
struct NotSavedYet: View {
    var isSaving = false
    let onSave: () -> Void

    var body: some View {
        CheckInProblem(CheckInText.unsaved)
            .accessibilityIdentifier(CheckInID.unsaved)
        StrideButton(CheckInText.saveAgain, isLoading: isSaving, action: onSave)
            .accessibilityIdentifier(CheckInID.save)
    }
}

/// A line of a check-in card.
struct CheckInLine: View {
    let text: String
    var weight: BodyWeight = .regular
    var isQuiet = false

    init(_ text: String, weight: BodyWeight = .regular, isQuiet: Bool = false) {
        self.text = text
        self.weight = weight
        self.isQuiet = isQuiet
    }

    var body: some View {
        Text(UnitText.unbroken(text))
            .font(StrideFont.body(isQuiet ? TypeScale.small : TypeScale.medium, weight: weight))
            .foregroundStyle((isQuiet ? FloodlitColors.textMuted : FloodlitColors.text).color)
            .frame(maxWidth: .infinity, alignment: .leading)
            .ownHeight()
            .accessibilityLabel(text)
    }
}

/// Every card of the kept answers, in one order for Today and the plan (Android `holdItem`): the one that holds more
/// first, the illness when both hold the same. Deleting what is kept beside a stop follows the illness. Nothing on a
/// cardiac stop opens the check-in.
struct CheckInCards: View {
    let checkIn: CheckInSummary
    var canTakeBack = false
    let actions: CheckInHoldActions
    /// True under a hero that says the stop, when to call for help, and asks for an answer that cannot be read.
    var underStop = false

    var body: some View {
        if checkIn.painHoldsMore {
            pain
            illness
        } else {
            illness
            pain
        }
    }

    @ViewBuilder private var illness: some View {
        if checkIn.unreadable, !underStop {
            CheckInAgainCard(message: PlanAdaptText.holdUnreadable, onAgain: { actions.onCheckIn(.illness) })
        }
        if checkIn.holdsIllness {
            CheckInHoldCard(
                checkIn: checkIn, canTakeBack: canTakeBack, actions: actions, showsEmergency: !underStop)
            if checkIn.stopped, let deleting = checkIn.deleting {
                DeleteAnswersButton(
                    deleting: deleting, planUnreadable: checkIn.planUnreadable, onDelete: actions.onDeleteAll)
            }
        }
    }

    @ViewBuilder private var pain: some View {
        if !checkIn.needsClearance {
            if let pain = checkIn.pain {
                PainHoldCard(pain: pain, actions: actions)
            } else if checkIn.painUnreadable, !underStop {
                CheckInAgainCard(message: CheckInText.painUnreadable, onAgain: { actions.onCheckIn(.pain) })
            }
        }
    }
}

extension CheckInSummary {
    /// Pain leaves less of the day than the illness does.
    var painHoldsMore: Bool {
        switch (painPhase, phase) {
        case (.stopped, .rest), (.stopped, .easy), (.rest, .easy): true
        default: false
        }
    }

    /// An illness that was reported still holds. A stop because something could not be read is not one.
    var holdsIllness: Bool { phase != nil && symptom != nil && symptom != Symptom.none && !unreadable }
}

/// An answer was kept and cannot be read: training waits for a new one.
struct CheckInAgainCard: View {
    let message: String
    let onAgain: () -> Void

    var body: some View {
        FloodlitCard(title: PlanAdaptText.checkInAgainTitle) {
            // The answer that is lost may have been a warning sign.
            CheckInLine(PlanAdaptText.unreadableEmergency, weight: .bold)
            CheckInLine(message)
            StrideButton(PlanAdaptText.checkInSubmit, kind: .tonal, action: onAgain)
                .accessibilityIdentifier(CheckInID.again)
        }
        // Its title says that training is paused, so it is never cut.
        .ownHeight()
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(CheckInID.hold)
    }
}

/// What the illness check-in pauses, why, since when and how it ends (#1134, #1135; Android `CheckInHoldCard`), on
/// Today, the plan and the check-in sheet. Words carry every fact.
struct CheckInHoldCard: View {
    let checkIn: CheckInSummary
    var canTakeBack = false
    let actions: CheckInHoldActions
    /// False beside a hero that says when to call for help already.
    var showsEmergency = true
    @State private var asking = false

    var body: some View {
        FloodlitCard(title: PlanAdaptText.holdTitle(checkIn.phase)) {
            if checkIn.stopped, showsEmergency {
                CheckInLine(PlanAdaptText.emergency, weight: .bold)
            }
            // Read as one: what, why, since when, until when.
            VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                ForEach(PlanAdaptText.holdLines(checkIn), id: \.self) { CheckInLine($0) }
            }
            .accessibilityElement(children: .combine)
            if actions.unsaved.illness {
                NotSavedYet(onSave: actions.onSave)
            }
            buttons
            if !actions.unsaved.illness {
                CheckInLine(
                    checkIn.needsClearance ? PlanAdaptText.checkInSavedStopped : PlanAdaptText.checkInSaved,
                    isQuiet: true)
            }
        }
        // Its title says that training is paused, so it is never cut.
        .ownHeight()
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(CheckInID.hold)
        .confirmationDialog(
            checkIn.needsClearance ? PlanAdaptText.clearedTitle : PlanAdaptText.deleteTitle, isPresented: $asking,
            titleVisibility: .visible
        ) {
            Button(
                checkIn.needsClearance ? PlanAdaptText.clearedConfirm : PlanAdaptText.deleteConfirm,
                role: checkIn.needsClearance ? nil : .destructive,
                action: checkIn.needsClearance ? actions.onCleared : actions.onDelete
            )
            .accessibilityIdentifier(CheckInID.confirm)
            Button(PlanText.cancel, role: .cancel) {}
        } message: {
            Text(question)
        }
    }

    private var question: String {
        if checkIn.needsClearance { return PlanAdaptText.clearedMessage }
        return checkIn.planUnreadable ? CheckInText.withoutPlan : PlanAdaptText.deleteMessage
    }

    @ViewBuilder private var buttons: some View {
        if checkIn.needsClearance {
            StrideButton(PlanAdaptText.cleared, kind: .tonal) { asking = true }
                .accessibilityIdentifier(CheckInID.cleared)
        }
        if canTakeBack {
            StrideButton(PlanAdaptText.takeBack, kind: .text, action: actions.onTakeBack)
                .accessibilityIdentifier(CheckInID.takeBack)
        }
        if !checkIn.needsClearance {
            StrideButton(PlanAdaptText.deleteAnswer, kind: .text) { asking = true }
                .accessibilityIdentifier(CheckInID.delete)
        }
    }
}

/// The kept pain answer: what it holds back, since when, when to answer again, and the ways to end it (Android
/// `PainHoldCard`). Shown until the engine's steps are over, also once the eased plan is saved.
struct PainHoldCard: View {
    let pain: KeptPain
    let actions: CheckInHoldActions
    /// False beside the form that answers again.
    var canAnswerAgain = true
    @State private var asking = false

    var body: some View {
        FloodlitCard(title: PlanAdaptText.holdTitle(pain.phase)) {
            VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                ForEach(lines, id: \.self) { CheckInLine($0) }
            }
            .accessibilityElement(children: .combine)
            if actions.unsaved.pain {
                NotSavedYet(onSave: actions.onSave)
            }
            if pain.canApply {
                StrideButton(CheckInText.apply, kind: .tonal, action: actions.onApplyPain)
                    .accessibilityIdentifier(CheckInID.painHoldApply)
            }
            if canAnswerAgain {
                StrideButton(CheckInText.again, kind: pain.canApply ? .text : .tonal) { actions.onCheckIn(.pain) }
                    .accessibilityIdentifier(CheckInID.painHoldAgain)
            }
            StrideButton(PlanAdaptText.deleteAnswer, kind: .text) { asking = true }
                .accessibilityIdentifier(CheckInID.painHoldDelete)
            if !actions.unsaved.pain {
                CheckInLine(PlanAdaptText.checkInSaved, isQuiet: true)
            }
        }
        // Its title says that training is paused, so it is never cut.
        .ownHeight()
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(CheckInID.painHold)
        .confirmationDialog(PlanAdaptText.deleteTitle, isPresented: $asking, titleVisibility: .visible) {
            Button(PlanAdaptText.deleteConfirm, role: .destructive, action: actions.onDeletePain)
                .accessibilityIdentifier(CheckInID.confirm)
            Button(PlanText.cancel, role: .cancel) {}
        } message: {
            Text(CheckInText.deletePainMessage)
        }
    }

    private var lines: [String] {
        let what =
            switch (pain.phase, pain.restUntil) {
            case (.stopped, _): PlanAdaptText.holdWhatStopped
            case (.rest, let until?): CheckInText.painRest(until: PlanDates.day(until))
            default: CheckInText.painEasy
            }
        let recheck = pain.recheckOn.map {
            pain.recheckDue ? CheckInText.recheckNow : CheckInText.recheck(PlanDates.day($0))
        }
        return [
            what, CheckInText.painWhy(PlanDates.day(pain.answeredOn)),
            pain.until.map { CheckInText.painEnds(PlanDates.day($0)) } ?? CheckInText.painEndsWithAnswer, recheck,
            pain.seeSomeone ? CheckInText.seeSomeone : nil, pain.inPlan ? CheckInText.applied : nil,
        ].compactMap { $0 }
    }
}

/// "Delete my saved answers", there for as long as any is kept, also when it no longer holds anything back. It says
/// first what comes back.
struct DeleteAnswersButton: View {
    let deleting: DeletedCheckIns
    var planUnreadable = false
    let onDelete: () -> Void
    @State private var asking = false

    var body: some View {
        StrideButton(CheckInText.deleteAll, kind: .text) { asking = true }
            .accessibilityIdentifier(CheckInID.deleteAll)
            .confirmationDialog(CheckInText.deleteAllTitle, isPresented: $asking, titleVisibility: .visible) {
                Button(PlanAdaptText.deleteConfirm, role: .destructive, action: onDelete)
                    .accessibilityIdentifier(CheckInID.confirm)
                Button(PlanText.cancel, role: .cancel) {}
            } message: {
                Text(CheckInText.deleteAllMessage(deleting, planUnreadable: planUnreadable))
            }
    }
}
