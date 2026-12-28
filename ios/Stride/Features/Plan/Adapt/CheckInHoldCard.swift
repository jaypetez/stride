import StrideEngine
import SwiftUI

/// What the runner can do about a hold.
struct CheckInHoldActions {
    var onCheckIn: () -> Void = {}
    /// The runner confirmed that a clinician has cleared them.
    var onCleared: () -> Void = {}
    var onTakeBack: () -> Void = {}
    var onDelete: () -> Void = {}
}

/// What the kept check-in pauses, why, since when and how it ends (#1134, #1135; Android `CheckInHoldCard`), on Today,
/// the plan and the check-in sheet. After an answer that cannot be read it asks again. Words carry every fact.
struct CheckInHoldCard: View {
    let state: CheckInState
    let actions: CheckInHoldActions
    /// False beside a hero that says when to call for help already.
    var showsEmergency = true
    @State private var asking = false

    var body: some View {
        StrideCard(title: PlanAdaptText.holdTitle(state)) {
            VStack(alignment: .leading, spacing: Spacing.step3) {
                if state.unreadable {
                    // The answer that is lost may have been a warning sign.
                    PlanBodyText(PlanAdaptText.unreadableEmergency, weight: .bold)
                    PlanBodyText(PlanAdaptText.holdUnreadable)
                    Button(PlanAdaptText.checkInSubmit, action: actions.onCheckIn)
                        .buttonStyle(.stridePrimary)
                        .accessibilityIdentifier(PlanID.checkInAgain)
                } else {
                    hold
                }
            }
        }
        // Its title says that training is paused, so it is never cut.
        .ownHeight()
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(PlanID.checkInHold)
        .confirmationDialog(
            state.needsClearance ? PlanAdaptText.clearedTitle : PlanAdaptText.deleteTitle, isPresented: $asking,
            titleVisibility: .visible
        ) {
            Button(
                state.needsClearance ? PlanAdaptText.clearedConfirm : PlanAdaptText.deleteConfirm,
                role: state.needsClearance ? nil : .destructive,
                action: state.needsClearance ? actions.onCleared : actions.onDelete
            )
            .accessibilityIdentifier(PlanID.checkInConfirm)
            Button(PlanText.cancel, role: .cancel) {}
        } message: {
            Text(state.needsClearance ? PlanAdaptText.clearedMessage : PlanAdaptText.deleteMessage)
        }
    }

    @ViewBuilder private var hold: some View {
        if state.stopped, showsEmergency {
            PlanBodyText(PlanAdaptText.emergency, weight: .bold)
        }
        // Read as one: what, why, since when, until when.
        VStack(alignment: .leading, spacing: Spacing.step2) {
            PlanBodyText(PlanAdaptText.holdWhat(state))
            if let why = PlanAdaptText.holdWhy(state) {
                PlanBodyText(why)
            }
            PlanBodyText(PlanAdaptText.holdEnds(state))
        }
        .accessibilityElement(children: .combine)
        CheckInAnswerButtons(state: state, asking: $asking, onTakeBack: actions.onTakeBack)
        PlanBodyText(state.needsClearance ? PlanAdaptText.checkInSavedStopped : PlanAdaptText.checkInSaved, muted: true)
    }
}

/// "A clinician has cleared me" or "Delete my answer", both confirmed first, and "I tapped this by mistake".
private struct CheckInAnswerButtons: View {
    let state: CheckInState
    @Binding var asking: Bool
    let onTakeBack: () -> Void

    var body: some View {
        if state.needsClearance {
            Button(PlanAdaptText.cleared) { asking = true }
                .buttonStyle(.stridePrimary)
                .accessibilityIdentifier(PlanID.checkInCleared)
        }
        if state.canTakeBack {
            Button(PlanAdaptText.takeBack, action: onTakeBack)
                .buttonStyle(.strideText)
                .accessibilityIdentifier(PlanID.checkInTakeBack)
        }
        if state.canDelete {
            Button(PlanAdaptText.deleteAnswer) { asking = true }
                .buttonStyle(.strideText)
                .accessibilityIdentifier(PlanID.checkInDelete)
        }
    }
}

extension View {
    /// The check-in over this screen, for `model`. A full-screen cover, not a sheet: an iPad form sheet is shorter than
    /// the check-in's result, so it cut Close off at its bottom edge and left the screen's text half covered around it,
    /// out of VoiceOver's reach.
    func checkInSheet(_ model: PlanModel) -> some View {
        fullScreenCover(
            isPresented: Binding(
                get: { model.checkIn.open }, set: { open in if !open { model.setCheckInOpen(false) } })
        ) {
            PlanCheckInSheet(
                state: model.checkIn,
                onCheckIn: { symptom in Task { await model.runCheckIn(symptom) } },
                onClose: { model.setCheckInOpen(false) }, holdActions: model.holdActions)
        }
    }
}
