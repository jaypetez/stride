import Foundation
import StrideEngine

/// The adaptive plan's words (IOS-047), from the `Plan` String Catalog: the copy of Android's PLAN-064 strings
/// (`feature/plan` and the check-in sheet in `core/ui`), in plain words and sentence case. Reasons and changes are
/// engine sentences, shown as they come.
enum PlanAdaptText {
    private static func text(_ value: String.LocalizationValue) -> String {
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
    static var checkInNotSaved: String {
        text("Your answer is not saved. Check in again when your symptoms change.")
    }
    static var checkInStopTitle: String { text("Stop and see a clinician") }
    static var checkInResultTitle: String { text("What changed and why") }
    static func checkInToday(_ sessions: String) -> String { text("Today: \(sessions)") }
    static var checkInTodayRest: String { text("rest") }
    static var checkInNoChange: String { text("No change: the plan stands.") }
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
