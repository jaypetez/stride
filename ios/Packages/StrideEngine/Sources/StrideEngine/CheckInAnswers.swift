import Foundation
internal import StrideEngineKt

// Pain and illness as they are kept (IOS-114): core:shared's `CheckInAnswers`, whose rules Android's store uses too. The
// app keeps the four texts of ``KeptCheckIns`` on the phone and never reads, logs or sends them (ADR 0011): the engine
// writes them, says what they mean on a day, and draws the saved plan as they leave it.

/// Everything kept of the check-ins, as engine texts; nil: nothing kept of it. A text that does not read stops training
/// until the runner answers again.
public struct KeptCheckIns: Codable, Sendable, Equatable {
    /// The illness answer: the `checkIn` text of ``StrideEngine/checkInState(_:today:)``.
    public var checkIn: String?
    /// The days of the illness answers before it.
    public var sickDays: String?
    public var pain: String?
    /// The days that hurt before the last "no pain".
    public var painDays: String?

    public init(checkIn: String? = nil, sickDays: String? = nil, pain: String? = nil, painDays: String? = nil) {
        self.checkIn = checkIn
        self.sickDays = sickDays
        self.pain = pain
        self.painDays = painDays
    }
}

/// What the runner says about pain.
public struct PainReport: Codable, Sendable, Equatable {
    public enum Area: String, CaseIterable, Codable, Sendable {
        case foot, ankle, shin, calf, knee, thigh, hip, back, other
    }

    public enum Severity: String, CaseIterable, Codable, Sendable {
        case none, mild, moderate, severe
    }

    public var area: Area
    public var severity: Severity
    /// It changes how they run: handled as severe.
    public var changesStride: Bool
    /// YYYY-MM-DD: the first day of this pain.
    public var since: String?
    /// The runner's own words: screened for a warning sign, and never kept.
    public var note: String?

    public init(area: Area, severity: Severity, changesStride: Bool, since: String? = nil, note: String? = nil) {
        self.area = area
        self.severity = severity
        self.changesStride = changesStride
        self.since = since
        self.note = note
    }
}

/// One day a change to the plan touches, in plain words.
public struct PlanPreviewDay: Codable, Sendable, Equatable {
    public let date: String
    public let dateText: String
    public let before: String
    public let after: String
    public let reason: String
}

/// One week whose distance a change to the plan touches.
public struct PlanPreviewWeek: Codable, Sendable, Equatable {
    public let weekNumber: Int
    public let title: String
    public let beforeText: String?
    public let afterText: String?
}

/// What follows from a pain answer. It names no injury and only ever takes running away.
public struct PainAdvice: Codable, Sendable, Equatable {
    public enum Level: String, Codable, Sendable {
        case clear, ease
        /// Rest first.
        case `defer`
        case stop
        /// A warning sign.
        case halt
    }

    public enum Referral: String, Codable, Sendable {
        case none
        case ifItLasts = "if_it_lasts"
        case now
    }

    public let level: Level
    /// False: rest today, whatever the plan says.
    public let runToday: Bool
    /// When to see a doctor or physiotherapist.
    public let referral: Referral
    /// What to do, most important first.
    public let messages: [String]
    /// The day to ask again, and in words.
    public let recheckOn: String?
    public let recheckText: String?
    public let changes: [PlanPreviewDay]
    public let weeks: [PlanPreviewWeek]
    /// Confirming changes the plan.
    public let canApply: Bool
}

/// The kept pain answer, for its own card.
public struct KeptPain: Codable, Sendable, Equatable {
    public let phase: CheckInPhase
    public let answeredOn: String
    /// The last day without running; nil when it has none, or no date ends it.
    public let restUntil: String?
    /// The last day of the way back; nil when only a new answer ends it.
    public let until: String?
    public let recheckOn: String?
    /// The day to ask again has come. Nothing is lifted by it.
    public let recheckDue: Bool
    /// The saved plan has these days eased already.
    public let inPlan: Bool
    /// The eased plan can be saved.
    public let canApply: Bool
    /// The answer asks for a doctor or physiotherapist now.
    public let seeSomeone: Bool
}

/// What deleting the saved answers does, said before the runner confirms it.
public struct DeletedCheckIns: Codable, Sendable, Equatable {
    public enum Today: String, Codable, Sendable {
        case sameRuns = "same_runs"
        /// The easier days after a race are counted again without the answers.
        case recoveryChanges = "recovery_changes"
        /// The saved plan comes back, without the rest or easier days.
        case savedPlan = "saved_plan"
        /// Only a clinician's clearance ends it.
        case stillStopped = "still_stopped"
        /// An answer that cannot be read stays and asks for a new one.
        case stillUnreadable = "still_unreadable"
    }

    public let today: Today
    /// The pain answer still keeps strength sessions away.
    public let strengthReturns: Bool
}

/// What the kept check-ins mean on a day. For the app's own screens only: it says what was answered.
public struct CheckInSummary: Codable, Sendable, Equatable {
    /// The illness reported, in the engine's words.
    public enum Symptom: String, Codable, Sendable {
        case none
        case aboveNeck = "above_neck"
        case systemic, cardiac
    }

    /// No training at all: show no workout, no target and no training advice.
    public let stopped: Bool
    public let symptom: Symptom?
    /// What the illness answer leaves of the day; nil when it holds nothing.
    public let phase: CheckInPhase?
    public let since: String?
    /// The last day without running.
    public let restUntil: String?
    /// The last day of the hold; nil when only clearance ends it.
    public let until: String?
    /// The longest easy run the illness allows, in minutes.
    public let easyMaxMin: Int?
    public let unreadable: Bool
    /// Only the runner's word that a clinician has cleared them ends the illness answer.
    public let needsClearance: Bool
    /// What pain leaves of the day, by the kept answer or the saved plan.
    public let painPhase: CheckInPhase?
    public let painUnreadable: Bool
    /// The kept pain answer; nil without one in force, and while an illness answer stops training.
    public let pain: KeptPain?
    /// What the pain answer follows; nil as ``pain``, when it has nothing to change, and on a day an illness holds more.
    public let advice: PainAdvice?
    /// What deleting the answers would do; nil with nothing to delete.
    public let deleting: DeletedCheckIns?
}

/// A pain check-in worked out against the saved plan; nothing is saved by it.
public struct PainPlan: Sendable {
    public let advice: PainAdvice
    /// The eased plan to save once the runner confirms, with the state to store next to it; nil: nothing to save.
    public let plan: TrainingPlan?
    public let stateJson: String?
}

extension StrideEngine {
    static var checkInAnswers: CheckInAnswersBridge { CheckInAnswersBridge.shared }

    /// What is kept once the runner reports an illness, or none, on `today`. A milder answer never shortens a cardiac or
    /// a fever hold. Keep the texts from before for ``canTakeBackCheckIn(answered:now:)``.
    public func illnessAnswered(_ kept: KeptCheckIns, symptom: CheckInSymptom, today: String) throws -> KeptCheckIns {
        try changed(kept) {
            try Self.checkInAnswers.illnessAnswered(keptJson: $0, symptom: symptom.rawValue, today: today)
        }
    }

    /// What is kept once the runner reports pain, or none, on `today`. A sign of the heart, breathing or fainting in the
    /// note is a cardiac illness answer too.
    public func painAnswered(_ kept: KeptCheckIns, report: PainReport, today: String) throws -> KeptCheckIns {
        let report = try Bridge.json(report)
        return try changed(kept) {
            try Self.checkInAnswers.painAnswered(keptJson: $0, reportJson: report, today: today)
        }
    }

    /// What is kept once the runner says that a clinician has cleared them: the only end of a cardiac stop.
    public func clearedByClinician(_ kept: KeptCheckIns, today: String) throws -> KeptCheckIns {
        try changed(kept) { try Self.checkInAnswers.cleared(keptJson: $0, today: today) }
    }

    /// What is left once the illness answer is deleted. A cardiac one and one that cannot be read stay.
    public func illnessDeleted(_ kept: KeptCheckIns, today: String) throws -> KeptCheckIns {
        try changed(kept) { try Self.checkInAnswers.illnessDeleted(keptJson: $0, today: today) }
    }

    /// What is left once the pain answer is deleted; one that cannot be read stays. Use ``painForgotten(_:)`` on the saved
    /// plan first.
    public func painDeleted(_ kept: KeptCheckIns) throws -> KeptCheckIns {
        try changed(kept) { try Self.checkInAnswers.painDeleted(keptJson: $0) }
    }

    /// What is kept without the days too old to count on `today`: to be used whenever the app opens.
    public func oldCheckInDaysForgotten(_ kept: KeptCheckIns, today: String) throws -> KeptCheckIns {
        try changed(kept) { try Self.checkInAnswers.oldDaysForgotten(keptJson: $0, today: today) }
    }

    /// What `kept` means on `today` without a plan.
    public func checkInSummary(_ kept: KeptCheckIns, today: String) throws -> CheckInSummary {
        let kept = try Bridge.json(kept)
        return try Self.decodeCheckIn(
            CheckInSummary.self, try Bridge.call { try Self.checkInAnswers.summaryJson(keptJson: kept, today: today) })
    }

    /// What `kept` means on the request's day with `plan` saved. The request's own `checkIn` is not read.
    public func checkInSummary(_ kept: KeptCheckIns, plan: TrainingPlan, request: PlanAdaptRequest) throws
        -> CheckInSummary
    {
        let kept = try Bridge.json(kept)
        let request = try Bridge.json(request)
        let json = try Bridge.call {
            try Self.checkInAnswers.planSummaryJson(keptJson: kept, plan: plan.ref.value, requestJson: request)
        }
        return try Self.decodeCheckIn(CheckInSummary.self, json)
    }

    /// The saved `plan` as `kept` leaves it on the request's day, to draw. The saved plan never changes.
    public func shownPlan(_ plan: TrainingPlan, kept: KeptCheckIns, request: PlanAdaptRequest) throws -> TrainingPlan {
        let kept = try Bridge.json(kept)
        let request = try Bridge.json(request)
        return TrainingPlan(
            try Bridge.call {
                try Self.checkInAnswers.shownPlan(keptJson: kept, plan: plan.ref.value, requestJson: request)
            })
    }

    /// What a pain check-in would do to the saved `plan` on the request's day.
    public func painPlan(_ plan: TrainingPlan, request: PlanAdaptRequest, report: PainReport, units: Units) throws
        -> PainPlan
    {
        let request = try Bridge.json(request)
        let report = try Bridge.json(report)
        let k = try Bridge.call {
            try Self.checkInAnswers.painPlan(
                plan: plan.ref.value, requestJson: request, reportJson: report, imperial: units == .imperial)
        }
        return PainPlan(
            advice: try Self.decodeCheckIn(PainAdvice.self, k.checkInJson), plan: k.plan.map { TrainingPlan($0) },
            stateJson: k.stateJson)
    }

    /// `plan` with the same days, saying what is left of one eased for pain and not why.
    public func painForgotten(_ plan: TrainingPlan) -> TrainingPlan {
        TrainingPlan(Self.checkInAnswers.painForgotten(plan: plan.ref.value))
    }

    /// The state stored with a plan, without what a pain check-in was about.
    public func painForgotten(stateJson: String) throws -> String {
        try Bridge.call { try Self.checkInAnswers.painForgottenState(stateJson: stateJson) }
    }

    private func changed(_ kept: KeptCheckIns, _ change: (String) throws -> String) throws -> KeptCheckIns {
        let json = try Bridge.json(kept)
        return try Self.decodeCheckIn(KeptCheckIns.self, try Bridge.call { try change(json) })
    }

    /// The error never carries the text: it may be the runner's answer.
    private static func decodeCheckIn<T: Decodable>(_ type: T.Type, _ json: String) throws -> T {
        do {
            return try JSONDecoder().decode(T.self, from: Data(json.utf8))
        } catch {
            throw EngineError(message: "could not read the engine's check-in")
        }
    }
}
