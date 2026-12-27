import Foundation
internal import StrideEngineKt

// The kept illness check-in (#1134, #1135): core:shared's `KeptCheckIn`, whose rules Android's store uses too. The app
// keeps one text (`checkIn` below) and never reads it: the engine writes it, says what it means on a day, and applies
// it to the plan. Nil is no answer; a text that does not read counts as a stop until the runner answers again.

/// What a hold leaves of a day.
public enum CheckInPhase: String, Codable, Sendable, Equatable {
    /// No training at all.
    case stopped
    /// No running.
    case rest
    /// Easy running only.
    case easy
}

/// What the kept check-in means today.
public struct CheckInState: Sendable, Equatable {
    /// What was reported, while it holds; nil without a hold and for an answer that cannot be read.
    public let symptom: CheckInSymptom?
    /// What is left of today; nil without a hold.
    public let phase: CheckInPhase?
    /// YYYY-MM-DD: the first day of the illness.
    public let since: String?
    /// The last day without running.
    public let restUntil: String?
    /// The last day of the hold; nil when only clearance ends it.
    public let until: String?
    /// The longest easy run the hold allows, in minutes.
    public let easyMaxMin: Int
    /// An answer was saved and cannot be read: training is paused until the runner answers again.
    public let unreadable: Bool
    /// Only the runner's word that a clinician has cleared them ends this answer.
    public let needsClearance: Bool
    /// The runner may delete the answer.
    public let canDelete: Bool
    /// The last answer was given a moment ago, so "I tapped this by mistake" is possible. The app sets it.
    public var canTakeBack = false

    public var stopped: Bool { phase == .stopped }

    public init(
        symptom: CheckInSymptom?, phase: CheckInPhase?, since: String?, restUntil: String?, until: String?,
        easyMaxMin: Int, unreadable: Bool, needsClearance: Bool, canDelete: Bool
    ) {
        self.symptom = symptom
        self.phase = phase
        self.since = since
        self.restUntil = restUntil
        self.until = until
        self.easyMaxMin = easyMaxMin
        self.unreadable = unreadable
        self.needsClearance = needsClearance
        self.canDelete = canDelete
    }
}

extension StrideEngine {
    static var checkIns: CheckInBridge { CheckInBridge.shared }

    /// What `checkIn` means on `today` (YYYY-MM-DD).
    public func checkInState(_ checkIn: String?, today: String) -> CheckInState {
        let k = Self.checkIns.state(checkIn: checkIn, today: today)
        return CheckInState(
            symptom: k.symptom.flatMap(CheckInSymptom.init(rawValue:)),
            phase: k.phase.flatMap(CheckInPhase.init(rawValue:)), since: k.since, restUntil: k.restUntil,
            until: k.until, easyMaxMin: Int(k.easyMaxMin), unreadable: k.unreadable,
            needsClearance: k.needsClearance, canDelete: k.canDelete)
    }

    /// The hold the answer in `answerJSON` puts on `today`, as engine JSON; nil without one, and for a cardiac one once a
    /// clinician has `cleared` the runner.
    public func checkInHold(answerJSON: String, today: String, cleared: Bool) throws -> String? {
        try Bridge.call { try Self.checkIns.holdJson(answerJson: answerJSON, today: today, cleared: cleared) }
    }

    /// The workout in `nextJSON` as the hold in `holdJSON` ("null": none) leaves it, as engine JSON; nil: nothing to
    /// suggest.
    public func suggestionInHold(nextJSON: String, holdJSON: String) throws -> String? {
        try Bridge.call { try Self.checkIns.suggestionJson(nextJson: nextJSON, holdJson: holdJSON) }
    }

    /// `plan` as the hold in `holdJSON` ("null": none) leaves it on `today`. The sessions in `ran` (session keys) stay.
    public func planInHold(_ plan: TrainingPlan, holdJSON: String, today: String, ran: [String]) throws -> TrainingPlan
    {
        TrainingPlan(
            try Bridge.call {
                try Self.checkIns.heldPlan(plan: plan.ref.value, holdJson: holdJSON, today: today, ran: ran)
            })
    }

    /// The text to keep once the runner answers `symptom` on `today`; nil: nothing to keep. A milder answer never
    /// shortens a cardiac or a fever hold.
    public func checkInAnswered(_ checkIn: String?, symptom: CheckInSymptom, today: String) throws -> String? {
        try Bridge.call { try Self.checkIns.answered(checkIn: checkIn, symptom: symptom.rawValue, today: today) }
    }

    /// True while an answer given at `answered` can be taken back at `now` (Unix seconds).
    public func canTakeBackCheckIn(answered: Int64, now: Int64) -> Bool {
        Self.checkIns.canTakeBack(answeredEpochSec: answered, nowEpochSec: now)
    }

    /// What the check-in leads to without a plan to change.
    public func checkInWithoutPlan(_ checkIn: String?, today: String) -> CheckInResult {
        let k = Self.checkIns.withoutPlan(checkIn: checkIn, today: today)
        return CheckInResult(halted: k.halted, reasons: k.reasons, changes: [], today: k.today)
    }

    /// The saved `plan` as the check-in leaves it, to draw: the held days rested or eased. The saved plan never
    /// changes.
    public func shownPlan(_ plan: TrainingPlan, progress: PlanProgress?, checkIn: String?, today: String) throws
        -> TrainingPlan
    {
        TrainingPlan(
            try Bridge.call {
                try Self.checkIns.shownPlan(
                    plan: plan.ref.value, progress: progress?.ref.value, checkIn: checkIn, today: today)
            })
    }

    /// The plan whose sessions go into a calendar; nil while training is stopped, when nothing leaves the app.
    public func exportedPlan(_ plan: TrainingPlan, progress: PlanProgress?, checkIn: String?, today: String) throws
        -> TrainingPlan?
    {
        try Bridge.call {
            try Self.checkIns.exportedPlan(
                plan: plan.ref.value, progress: progress?.ref.value, checkIn: checkIn, today: today)
        }.map { TrainingPlan($0) }
    }

    /// ``planCalendarIcs(_:timeZone:epochSec:units:)`` with the held days as shown; nil while training is stopped.
    public func heldPlanIcs(
        _ plan: TrainingPlan, progress: PlanProgress?, checkIn: String?, today: String, timeZone: String?,
        epochSec: Int64, units: Units
    ) throws -> String? {
        try Bridge.call {
            try Self.checkIns.heldIcs(
                plan: plan.ref.value, progress: progress?.ref.value, checkIn: checkIn, today: today,
                timeZone: timeZone, epochSec: epochSec, imperial: units == .imperial)
        }
    }

    /// ``watchWeek(_:today:)`` with the held days as shown; empty while training is stopped.
    public func heldWatchWeek(_ plan: TrainingPlan, progress: PlanProgress?, checkIn: String?, today: String) throws
        -> [WatchSession]
    {
        let json = try Bridge.call {
            try Self.checkIns.watchWeekJson(
                plan: plan.ref.value, progress: progress?.ref.value, checkIn: checkIn, today: today)
        }
        return try Self.decodeWatch([WatchSession].self, json)
    }

    /// The coach's plan FACTS JSON with the held days as shown, never why they are; nil while training is stopped.
    public func heldCoachPlanFacts(
        _ plan: TrainingPlan, progress: PlanProgress?, checkIn: String?, today: String, units: Units
    ) throws -> String? {
        try Bridge.call {
            try Self.checkIns.coachPlanFacts(
                plan: plan.ref.value, progress: progress?.ref.value, checkIn: checkIn, today: today,
                imperial: units == .imperial)
        }
    }
}
