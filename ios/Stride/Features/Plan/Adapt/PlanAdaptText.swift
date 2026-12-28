import Foundation
import StrideEngine

/// The adaptive plan's words (IOS-047), from the `Plan` String Catalog: the copy of Android's PLAN-064 strings
/// (`feature/plan` and the check-in sheet in `core/ui`), in plain words and sentence case. Reasons and changes are
/// engine sentences, shown as they come.
enum PlanAdaptText {
    fileprivate static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "Plan")
    }

    // MARK: Session status and marks

    /// A session's status in words: the glyph never carries it alone.
    static func status(_ status: PlanSessionStatus) -> String {
        switch status {
        case .completed: text("Done")
        case .partial: text("Partly done")
        case .missed: text("Missed")
        case .skipped: text("Skipped")
        case .pending: text("Pending")
        }
    }

    static func sessionActions(_ title: String, day: String) -> String { text("Actions for \(title) on \(day)") }
    static var markDone: String { text("Mark done") }
    static var markSkipped: String { text("Mark skipped") }
    static var markUnlink: String { text("Unlink the run") }
    static var markFailed: String { text("The session could not be updated.") }

    // MARK: Plan changes banner

    static var bannerTitle: String { text("Plan changes") }
    static var bannerNone: String {
        text("No changes. Re-plan after a break or an illness, or check in when you feel unwell.")
    }

    /// The headline of the change behind the current revision.
    static func headline(_ kind: PlanChange.Kind, revision: Int, day: String) -> String {
        switch kind {
        case .checkpointRaise: text("VDOT raised · revision \(revision), \(day)")
        case .gap: text("Adapted after a break · revision \(revision), \(day)")
        case .eased: text("Made easier for now · revision \(revision), \(day)")
        case .manual: text("You re-planned · revision \(revision), \(day)")
        }
    }

    static func reason(_ reason: String) -> String { text("• \(reason)") }
    static func change(before: String, after: String) -> String { text("Was \(before), now \(after)") }
    static var pending: String { text("Waiting") }
    static var replanNow: String { text("Re-plan now") }
    static var undo: String { text("Undo") }
    static var checkInOpen: String { text("How do you feel?") }

    // MARK: Re-plan and undo outcomes

    static var replanned: String { text("Plan re-planned") }
    static func replannedFrom(_ day: String) -> String { text("Plan re-planned from \(day)") }
    static var undone: String { text("Previous plan restored") }
    static var replanLegacy: String {
        text("This plan was made before Daniels plans; create a new plan to re-plan.")
    }
    static var replanFinished: String { text("The plan is over: there are no weeks left to re-plan.") }
    static var replanGuardrails: String {
        text("The re-planned weeks broke the safety guardrails, so nothing changed.")
    }
    static var replanPaused: String { text("Training is paused, so your plan was not re-planned.") }
    static var replanFailed: String { text("The plan could not be re-planned. Nothing changed.") }

    /// Why a re-plan was refused, in words (Android `ReplanErrorCode.messageRes`).
    static func replanRefused(_ code: ReplanError.Code?) -> String {
        switch code {
        case .planFinished: replanFinished
        case .misaligned, .buildFailed, .unknown: replanFailed
        case .guardrailFailed, nil: replanGuardrails
        }
    }

    // MARK: Check-in

    static var checkInTitle: String { text("How do you feel today?") }
    static var checkInIntro: String {
        text("The neck check: a head cold allows easy running; a fever or anything below the neck means rest.")
    }

    /// A neck-check answer, as the sheet lists it.
    static func symptom(_ symptom: CheckInSymptom) -> String {
        switch symptom {
        case .none: text("I feel fine")
        case .aboveNeck: text("Head cold: runny or stuffy nose, sneezing or a sore throat, no fever")
        case .systemic: text("Fever, chest cold, body aches, or vomiting or diarrhoea")
        case .cardiac: text("Chest pain, dizziness, fainting or a racing heart")
        }
    }

    static var checkInSubmit: String { text("Check in") }
    static var checkInClose: String { text("Close") }
    static var checkInFailed: String { text("The check-in could not be worked out. Try again.") }
    static var checkInSaved: String {
        text(
            """
            Your answer is saved on this phone only. It is never shown in a notification or a widget, and you can \
            delete it. Check in again when your symptoms change.
            """)
    }
    static var checkInSavedStopped: String {
        text(
            """
            Your answer is saved on this phone only. It is never shown in a notification or a widget. It is deleted \
            when you confirm that a clinician has cleared you, or when you delete all data in the app.
            """)
    }
    static var checkInSaveFailed: String {
        text("Your answer could not be saved. It counts until you close Stride. Please check in again.")
    }
    static var checkInChangeFailed: String { text("Your answer could not be changed. Try again.") }
    static var checkInStopTitle: String { text("Stop and see a clinician") }
    static var checkInResultTitle: String { text("What changed and why") }
    static func checkInToday(_ sessions: String) -> String { text("Today: \(sessions)") }
    static var checkInTodayRest: String { text("rest") }
    static var checkInNoChange: String { text("No change: the plan stands.") }
}

/// A kept check-in's words (#1134, #1135), from the same catalog: Android's `CheckInHoldCard` copy.
extension PlanAdaptText {
    static var emergency: String {
        text("If you have these symptoms now, call your local emergency number.")
    }
    static var unreadableEmergency: String {
        text(
            "If you have chest pain, dizziness, fainting or a racing heart now, call your local emergency number."
        )
    }
    static var holdUnreadable: String {
        text(
            """
            Stride could not read your last health check-in, so training is paused until you answer again. If you \
            reported chest pain, dizziness, fainting or a racing heart and no clinician has cleared you, choose that \
            answer again.
            """)
    }

    static var checkInAgainTitle: String { text("Please check in again") }
    static func holdTitle(_ phase: CheckInPhase?) -> String {
        switch phase {
        case .stopped, nil: return text("Training is paused")
        case .rest: return text("No running for now")
        case .easy: return text("Easy running only")
        }
    }

    static var holdWhatStopped: String { text("Stride suggests no training, and your plan waits.") }

    /// What the illness leaves of running, what was reported and since when, and how it ends.
    static func holdLines(_ checkIn: CheckInSummary) -> [String] {
        [holdWhat(checkIn), holdWhy(checkIn), holdEnds(checkIn)].compactMap { $0 }
    }

    /// What the hold leaves of running. A pain answer shortens the run further, so no minutes are named beside one.
    private static func holdWhat(_ checkIn: CheckInSummary) -> String {
        let until = checkIn.restUntil.map { PlanDates.day($0) } ?? ""
        let minutes = checkIn.painPhase == nil ? checkIn.easyMaxMin : nil
        switch (checkIn.phase, minutes) {
        case (.stopped, _), (nil, _):
            return holdWhatStopped
        case (.rest, let minutes?):
            return text(
                "Rest until the end of \(until). Then only easy running, up to \(minutes) minutes, for a while.")
        case (.rest, nil):
            return CheckInText.painRest(until: until)
        case (.easy, let minutes?):
            return text("Easy runs only, up to \(minutes) minutes. Hard sessions wait until this ends.")
        case (.easy, nil):
            return CheckInText.painEasy
        }
    }

    /// What was reported and since when; nil when that is not known.
    private static func holdWhy(_ checkIn: CheckInSummary) -> String? {
        guard let symptom = checkIn.symptom, let since = checkIn.since else { return nil }
        let reported =
            switch symptom {
            case .cardiac: text("chest pain, dizziness, fainting or a racing heart")
            case .systemic: text("a fever, chest cold, body aches or stomach trouble")
            case .aboveNeck, .none: text("a head cold")
            }
        return text("You reported \(reported). This counts from \(PlanDates.day(since)).")
    }

    /// Nil for one that ends by a date nobody can name while the plan cannot be read.
    private static func holdEnds(_ checkIn: CheckInSummary) -> String? {
        if checkIn.needsClearance {
            return text(
                "This does not end by itself. It ends when you confirm that a clinician has cleared you to train.")
        }
        return checkIn.until.map {
            text("This ends after \(PlanDates.day($0)). If you are still ill, check in again.")
        }
    }

    static var cleared: String { text("A clinician has cleared me") }
    static var clearedTitle: String { text("Has a clinician cleared you?") }
    static var clearedMessage: String {
        text(
            """
            Confirm only if a doctor or another clinician knows about these symptoms and told you that you can train \
            again. Stride will then go back to your plan.
            """)
    }
    static var clearedConfirm: String { text("Yes, I am cleared to train") }
    static var takeBack: String { text("I tapped this by mistake") }
    static var deleteAnswer: String { text("Delete my answer") }
    static var deleteTitle: String { text("Delete your answer?") }
    static var deleteMessage: String {
        text("Stride forgets that you were ill and goes back to your plan today, without the recovery days.")
    }
    static var deleteConfirm: String { text("Delete") }
}

/// A session's status as the plan view gives it ("completed", "partial", "missed", "skipped" or "pending").
enum PlanSessionStatus: String, CaseIterable, Sendable {
    case completed
    case partial
    case missed
    case skipped
    case pending

    init(wire: String) {
        self = PlanSessionStatus(rawValue: wire) ?? .pending
    }
}
