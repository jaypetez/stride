import Foundation
import StrideEngine

/// The words of the pain check-in and the self-report (IOS-121), from the `CheckIn` String Catalog: the copy of
/// Android's strings in `core/ui`. The illness check-in's older words are in ``PlanAdaptText``. What to do is the
/// engine's text.
enum CheckInText {
    private static func text(_ value: String.LocalizationValue) -> String {
        String(localized: value, table: "CheckIn")
    }

    static func topic(_ topic: CheckInTopic) -> String {
        switch topic {
        case .illness: text("Illness")
        case .pain: text("Pain")
        case .energy: text("Energy")
        }
    }
    static var topics: String { text("What to check in about") }

    // MARK: Pain

    static var severityQuestion: String { text("Does anything hurt?") }
    static func severity(_ severity: PainReport.Severity) -> String {
        switch severity {
        case .none: text("Nothing hurts")
        case .mild: text("A little")
        case .moderate: text("Quite a bit")
        case .severe: text("A lot")
        }
    }

    static var areaQuestion: String { text("Where?") }
    static func area(_ area: PainReport.Area) -> String {
        switch area {
        case .foot: text("Foot")
        case .ankle: text("Ankle")
        case .shin: text("Shin")
        case .calf: text("Calf")
        case .knee: text("Knee")
        case .thigh: text("Thigh")
        case .hip: text("Hip")
        case .back: text("Back")
        case .other: text("Somewhere else")
        }
    }

    static var durationQuestion: String { text("For how long?") }
    static func duration(_ duration: PainDuration) -> String {
        switch duration {
        case .today: text("Since today")
        case .days: text("A few days")
        case .week: text("A week or more")
        case .longer: text("Two weeks or more")
        }
    }

    static var changesStride: String { text("It changes how I run") }
    static var note: String { text("Anything else? (optional)") }
    static var noteHint: String { text("Read on this device. The words are not saved.") }
    static var submit: String { text("What should I do?") }

    static func advice(_ level: PainAdvice.Level) -> String {
        switch level {
        case .clear: text("You can run")
        case .ease: text("Run easy")
        case .defer: text("Rest first")
        case .stop, .halt: text("Stop running for now")
        }
    }
    static func recheck(_ day: String) -> String { text("Check in again on \(day)") }
    static func more(_ days: Int) -> String { text("And \(days) more days") }
    static var planChanged: String {
        text(
            """
            Your plan changed in the meantime, so nothing was saved. This is the advice for the plan as it is now.
            """)
    }
    static var again: String { text("Answer again") }
    static var apply: String { text("Change my plan") }
    static var applied: String { text("Your plan is changed.") }

    /// Under a form: the rule for every answer, whether the last one is saved or not.
    static var keptHere: String {
        text(
            """
            Your answers are kept on this device only. They are never shown in a notification or a widget, and you can \
            delete them. Check in again when your symptoms change.
            """)
    }
    static var notSaved: String { text("Your answer could not be saved.") }
    /// On the card of an answer, and of the stop for a note, that counts and is not saved.
    static var unsaved: String { text("This is not saved yet. If you close Stride now, it is lost.") }
    static var saveAgain: String { text("Try again") }
    static var savedNow: String { text("It is saved now.") }
    static var notCounted: String {
        text("Your answer could not be saved, so nothing changed. Please check in again.")
    }
    /// The same while a stop holds, from this answer or an earlier one.
    static var stoppedNotSaved: String { text("Training is stopped. Your last answer could not be saved.") }
    static var notChanged: String { text("That did not work, so nothing changed. Please try again.") }

    // MARK: The question about a warning sign

    static var signTitle: String { text("A question about what you wrote") }
    static var signFailed: String { text("Your answers could not be saved. Try again.") }

    // MARK: The kept pain answer

    static func painRest(until day: String) -> String {
        text("Rest until the end of \(day). Then only easy running for a while.")
    }
    static var painEasy: String { text("Hard sessions wait until this ends.") }
    static func painWhy(_ day: String) -> String { text("You said something hurts. This counts from \(day).") }
    static func painEnds(_ day: String) -> String {
        text("Running comes back in steps until \(day). Stop if it gets worse.")
    }
    static var painEndsWithAnswer: String { text("This does not end by itself. It ends when you answer again.") }
    static var recheckNow: String { text("It is time to check in again: does it still hurt?") }
    static var painUnreadable: String {
        text("Stride could not read your last answer about pain, so training is paused until you answer again.")
    }
    static var painStopped: String {
        text("Training is paused because of what you said about pain. Answer again on Today when that changes.")
    }
    static var seeSomeone: String { text("See a doctor or physiotherapist about this now.") }

    // MARK: Deleting

    static var deletePainMessage: String {
        text(
            """
            Stride forgets this answer and goes back to your saved plan today, without the easier days. Days that are \
            already changed in your saved plan stay as they are.
            """)
    }
    static var deleteAll: String { text("Delete my saved answers") }
    static var deleteAllTitle: String { text("Delete your saved answers?") }

    /// What deleting does, said before the runner confirms it. While the plan cannot be read nothing comes back, so
    /// nothing is promised.
    static func deleteAllMessage(_ deleting: DeletedCheckIns, planUnreadable: Bool) -> String {
        let today =
            switch deleting.today {
            case .stillStopped:
                text(
                    """
                    Stride forgets what you said about pain. Training stays paused until you confirm that a clinician \
                    has cleared you.
                    """)
            case .stillUnreadable:
                text("Stride forgets the answers it can read. Training stays paused until you check in again.")
            case _ where planUnreadable: withoutPlan
            case .sameRuns:
                text("Stride forgets what you said about illness and pain. Your runs today do not change.")
            case .recoveryChanges:
                text(
                    """
                    Stride forgets your saved answers. Easier days after a race are then counted again \
                    without them, so what Stride shows for today can change.
                    """)
            case .savedPlan:
                text(
                    """
                    Stride forgets what you said about illness and pain, and goes back to your saved plan today, without \
                    the rest or easier days. Days that are already changed in your saved plan stay as they are.
                    """)
            }
        let strength =
            deleting.strengthReturns
            ? text("Strength sessions that wait because of your answer about pain can come back.") : nil
        return [today, strength, datesThatStay].compactMap { $0 }.joined(separator: "\n\n")
    }

    /// What is not deleted yet (ADR 0011): the week is only judged once it is over and synced.
    static var datesThatStay: String {
        text(
            """
            The dates of this week's rest and easier days, and of weeks that wait for a sync, stay on this device for \
            up to eight weeks, without the reason, so that nothing counts as missed.
            """)
    }

    static var withoutPlan: String {
        text("Stride forgets your answers. No training is shown until your plan can be read again.")
    }

    // MARK: Energy

    static var feelTitle: String { text("How do you feel?") }
    static var feelIntro: String { text("Three taps. Your answers can make today easier, never harder.") }
    static var feelTap: String { text("Tap a bar") }
    static func feelAnswer(_ question: FeelQuestion, _ answer: Int) -> String {
        text("\(label(question)): \(answer) of 5, \(word(question, answer))")
    }
    static var feelSaved: String { text("Saved for today") }
    static var feelFailed: String { text("Your answers could not be saved. Try again.") }
    static var feelAnswered: String { text("How you feel today") }
    static func feelSummary(_ feel: SelfReport) -> String {
        text(
            """
            Energy: \(word(.energy, feel.energy)) · Soreness: \(word(.soreness, feel.soreness)) · Stress: \
            \(word(.stress, feel.stress))
            """)
    }
    static var feelChange: String { text("Change") }
    static var feelRemove: String { text("Remove my answers") }
    static var feelKeep: String { text("Keep my answers") }

    static func label(_ question: FeelQuestion) -> String {
        switch question {
        case .energy: text("Energy")
        case .soreness: text("Soreness")
        case .stress: text("Stress")
        }
    }

    /// The word for an answer of 1 to 5; empty for any other number.
    static func word(_ question: FeelQuestion, _ answer: Int) -> String {
        let words =
            switch question {
            case .energy: [text("None"), text("Low"), text("OK"), text("Good"), text("Full of it")]
            case .soreness:
                [text("None"), text("A little"), text("Some"), text("Sore"), text("Very sore")]
            case .stress:
                [text("Calm"), text("A little"), text("Some"), text("Stressed"), text("Very stressed")]
            }
        return words.indices.contains(answer - 1) ? words[answer - 1] : ""
    }
}

/// The accessibility identifiers of the check-in, shared with the UI tests: Android's tags
/// (docs/design/revamp/TESTTAGS.md).
enum CheckInID {
    static let sheet = "checkin.sheet"
    static let submit = "checkin.submit"
    static let close = "checkin.close"
    static let stop = "checkin.stop"
    static let hold = "checkin.hold"
    static let cleared = "checkin.hold.cleared"
    static let takeBack = "checkin.hold.takeback"
    static let delete = "checkin.hold.delete"
    static let confirm = "checkin.hold.confirm"
    static let again = "checkin.hold.again"
    static let deleteAll = "checkin.delete.all"
    static let unsaved = "checkin.unsaved"
    static let save = "checkin.unsaved.save"
    static let sign = "checkin.sign"
    static let signYes = "checkin.sign.yes"
    static let signNo = "checkin.sign.no"
    static let stride = "checkin.pain.stride"
    static let note = "checkin.pain.note"
    static let painSubmit = "checkin.pain.submit"
    static let advice = "checkin.pain.advice"
    static let apply = "checkin.pain.apply"
    static let answerAgain = "checkin.pain.again"
    static let changed = "checkin.pain.changed"
    static let painHold = "checkin.pain.hold"
    static let painHoldApply = "checkin.pain.hold.apply"
    static let painHoldAgain = "checkin.pain.hold.again"
    static let painHoldDelete = "checkin.pain.hold.delete"

    static func tab(_ topic: CheckInTopic) -> String { "checkin.tab.\(topic.rawValue)" }
    static func option(_ symptom: CheckInSymptom) -> String { "checkin.option.\(symptom.rawValue.lowercased())" }
    static func severity(_ severity: PainReport.Severity) -> String { "checkin.pain.severity.\(severity.rawValue)" }
    static func area(_ area: PainReport.Area) -> String { "checkin.pain.area.\(area.rawValue)" }
    static func since(_ duration: PainDuration) -> String { "checkin.pain.since.\(duration.rawValue)" }
    static func feel(_ question: FeelQuestion, _ answer: Int) -> String { "feel.\(question.rawValue).\(answer)" }
}
