import Foundation
internal import StrideEngineKt

// Pain and illness as they are kept (IOS-114): core:shared's `CheckInAnswers`, whose rules Android's store uses too.
// The app keeps one text (``KeptCheckIns/stored``) on the phone and never reads, logs or sends it (ADR 0011): the
// engine writes it, says what it means on a day, and draws the saved plan as it leaves it. No error here says what was
// in it.

/// Everything kept of the check-ins. Only the engine changes it, so a take-back or a clearance cannot be done by hand.
/// Always replace the value you hold with the one a call returns: `==` compares only ``stored``, and an equal value can
/// differ in whether the last answer can still be taken back or asked about.
public struct KeptCheckIns: Sendable, Equatable {
    /// The one text to store; nil: nothing to keep. A text that is not one of the engine's, lacks a field or is of
    /// another version stops training until the runner answers again, so hand over whatever the store holds.
    public let stored: String?
    /// The illness answer that can still be taken back. Never stored: closing the app ends it.
    private let given: KotlinRef<GivenAnswer>?
    /// The stop for a warning sign in a note while its question is open (``StrideEngine/signQuestion(_:note:)``). Never
    /// stored either: closing the app leaves the stop.
    private let asked: KotlinRef<AskedSign>?

    public init(stored: String?) {
        self.stored = stored
        given = nil
        asked = nil
    }

    /// What an app that kept only the `checkIn` text of ``StrideEngine/checkInState(_:today:)`` starts with.
    public init(checkIn: String?) {
        self.init(stored: StrideEngine.checkInAnswers.fromCheckIn(checkIn: checkIn))
    }

    init(_ k: EngineKeptCheckIns) {
        stored = k.stored
        given = k.given.map { KotlinRef($0) }
        asked = k.asked.map { KotlinRef($0) }
    }

    /// No answer is kept.
    public static let nothing = KeptCheckIns(stored: nil)
    /// Something was kept and the store could not read it: training is stopped until the runner answers again.
    public static let unreadable = KeptCheckIns(stored: "unreadable")

    /// The illness answer alone, for the calls that take a `checkIn`. It says nothing of pain.
    public var checkIn: String? { StrideEngine.checkInAnswers.checkIn(kept: kotlin) }

    var kotlin: EngineKeptCheckIns { EngineKeptCheckIns(stored: stored, given: given?.value, asked: asked?.value) }

    public static func == (a: KeptCheckIns, b: KeptCheckIns) -> Bool { a.stored == b.stored }
}

/// A copy of a plan the phone keeps, with the state stored next to it.
public struct KeptPlan: Sendable {
    public let plan: TrainingPlan
    public let stateJson: String?

    public init(plan: TrainingPlan, stateJson: String?) {
        self.plan = plan
        self.stateJson = stateJson
    }

    init(_ k: PlanCopy) {
        self.init(plan: TrainingPlan(k.plan), stateJson: k.stateJson)
    }

    var kotlin: PlanCopy { PlanCopy(plan: plan.ref.value, stateJson: stateJson) }
}

/// What to store after a change: first the plans, then what is kept, so an app closed in between still has an answer.
public struct CheckInChange: Sendable {
    /// Every plan that was handed over, in the same order; one that named an ended answer does not any more.
    public let plans: [KeptPlan]
    public let kept: KeptCheckIns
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
    /// The reason is news of its own, so it is shown also when nothing was eased to fit. Nil is the same as false.
    public let saysWhy: Bool?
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
    /// What the pain answer follows; nil as ``pain``, when it has nothing to change, and on a day an illness holds
    /// more.
    public let advice: PainAdvice?
    /// What deleting the answers would do; nil with nothing to delete.
    public let deleting: DeletedCheckIns?
    /// The saved plan or its rows could not be read, so training is stopped whatever was answered. Another check-in
    /// does not end this: ask for one only when ``unreadable`` or ``painUnreadable`` is set.
    public let planUnreadable: Bool
}

/// A day under the check-ins.
public struct CheckInDay: Sendable {
    public let summary: CheckInSummary
    /// The saved plan as the check-ins leave it, to draw and never to save; nil when it could not be worked out, and
    /// then nothing of the plan may be shown.
    public let plan: TrainingPlan?
}

/// A pain check-in worked out against the saved plan; nothing is saved by it.
public struct PainPlan: Sendable {
    /// Its list of changes says what the screens show now and once `plan` is saved; empty while training is stopped.
    public let advice: PainAdvice
    /// The eased plan to save once the runner confirms, with the state to store next to it; nil: nothing to save.
    public let plan: TrainingPlan?
    public let stateJson: String?

    fileprivate init(_ k: EnginePainPlan) throws {
        advice = try decodeCheckIn(PainAdvice.self, k.checkInJson)
        plan = k.plan.map { TrainingPlan($0) }
        stateJson = k.stateJson
    }
}

extension CheckInSummary {
    /// What to show when nothing could be worked out: a stop, as for an answer that cannot be read.
    static let stoppedForNow = CheckInSummary(
        stopped: true, symptom: nil, phase: .stopped, since: nil, restUntil: nil, until: nil, easyMaxMin: nil,
        unreadable: true, needsClearance: false, painPhase: nil, painUnreadable: false, pain: nil, advice: nil,
        deleting: nil, planUnreadable: false)

    fileprivate init(engine json: String) {
        self = (try? decodeCheckIn(CheckInSummary.self, json)) ?? .stoppedForNow
    }
}

extension StrideEngine {
    static var checkInAnswers: CheckInAnswersBridge { CheckInAnswersBridge.shared }

    /// What is kept once the runner reports an illness, or none, on `today`, at `at` (Unix seconds). A milder answer
    /// never shortens a cardiac or a fever hold.
    public func illnessAnswered(_ kept: KeptCheckIns, symptom: CheckInSymptom, today: String, at: Int64) throws
        -> KeptCheckIns
    {
        KeptCheckIns(
            try Bridge.call {
                try Self.checkInAnswers.illnessAnswered(
                    kept: kept.kotlin, symptom: symptom.rawValue, today: today, at: at)
            })
    }

    /// For how many more seconds "I tapped this by mistake" is possible at `now` (Unix seconds); nil when it is not.
    public func takeBackLeft(_ kept: KeptCheckIns, now: Int64) -> Int64? {
        let left = Self.checkInAnswers.takeBackLeft(kept: kept.kotlin, now: now)
        return left > 0 ? left : nil
    }

    /// What is kept once the last illness answer is taken back at `now`. The same when it cannot be: too late, answered
    /// again since, or a pain note named a sign of the heart, breathing or fainting.
    public func takenBack(_ kept: KeptCheckIns, now: Int64) -> KeptCheckIns {
        KeptCheckIns(Self.checkInAnswers.takenBack(kept: kept.kotlin, now: now))
    }

    /// What to store once the runner reports pain, or none, on `today`. `plans` is every copy of a plan the phone keeps
    /// (the saved one, the one an undo brings back, a deleted one): "no pain" ends the last answer, and then none may
    /// name it. A sign of the heart, breathing or fainting in the note is a cardiac illness answer too.
    public func painAnswered(_ kept: KeptCheckIns, report: PainReport, today: String, plans: [KeptPlan]) throws
        -> CheckInChange
    {
        let report = try Bridge.json(report)
        return try changed(plans) {
            try Self.checkInAnswers.painAnswered(kept: kept.kotlin, reportJson: report, today: today, plans: $0)
        }
    }

    /// What is kept once the runner says that a clinician has cleared them: the only end of a cardiac stop.
    public func clearedByClinician(_ kept: KeptCheckIns, today: String) throws -> KeptCheckIns {
        KeptCheckIns(try Bridge.call { try Self.checkInAnswers.cleared(kept: kept.kotlin, today: today) })
    }

    /// What to store once the illness answer is deleted, with `plans` as for a pain answer. A cardiac one and one that
    /// cannot be read stay.
    public func illnessDeleted(_ kept: KeptCheckIns, today: String, plans: [KeptPlan]) throws -> CheckInChange {
        try changed(plans) { try Self.checkInAnswers.illnessDeleted(kept: kept.kotlin, today: today, plans: $0) }
    }

    /// What to store once the pain answer is deleted, with `plans` as for a pain answer; one that cannot be read stays.
    public func painDeleted(_ kept: KeptCheckIns, plans: [KeptPlan]) throws -> CheckInChange {
        try changed(plans) { try Self.checkInAnswers.painDeleted(kept: kept.kotlin, plans: $0) }
    }

    /// What counts from `today` on when `next` could not be saved in place of `kept`: the part of it that adds a hold,
    /// and what was kept for the part that would end or ease one.
    public func checkInsWithUnsaved(_ kept: KeptCheckIns, next: KeptCheckIns, today: String) throws -> KeptCheckIns {
        KeptCheckIns(
            try Bridge.call {
                try Self.checkInAnswers.withUnsaved(kept: kept.kotlin, next: next.kotlin, today: today)
            })
    }

    /// What is kept without the days too old to count on `today`: to be used whenever the app opens.
    public func oldCheckInDaysForgotten(_ kept: KeptCheckIns, today: String) throws -> KeptCheckIns {
        KeptCheckIns(try Bridge.call { try Self.checkInAnswers.oldDaysForgotten(kept: kept.kotlin, today: today) })
    }

    /// What `kept` leads to on `today` without a plan to change, the pain's stop and advice too.
    public func checkInWithoutPlan(_ kept: KeptCheckIns, today: String) throws -> CheckInResult {
        let k = try Bridge.call { try Self.checkInAnswers.withoutPlan(kept: kept.kotlin, today: today) }
        return CheckInResult(halted: k.halted, reasons: k.reasons, changes: [], today: k.today)
    }

    /// What `kept` means on `today` without a plan. It never fails: what cannot be worked out is a stop.
    public func checkInSummary(_ kept: KeptCheckIns, today: String) -> CheckInSummary {
        CheckInSummary(engine: Self.checkInAnswers.summaryJson(kept: kept.kotlin, today: today))
    }

    /// What `kept` means on the request's day with `plan` saved, and that plan as it is to be drawn. It never fails:
    /// a request that cannot be read is a stop (``CheckInSummary/planUnreadable``), with every day ahead at rest. The
    /// request's own `checkIn` is not read.
    public func checkInDay(_ kept: KeptCheckIns, plan: TrainingPlan, request: PlanAdaptRequest, units: Units)
        -> CheckInDay
    {
        // An empty request does not read, which is a stop too.
        let json = (try? Bridge.json(request)) ?? ""
        let k = Self.checkInAnswers.day(
            kept: kept.kotlin, plan: plan.ref.value, requestJson: json, today: request.today,
            imperial: units == .imperial)
        return CheckInDay(summary: CheckInSummary(engine: k.summaryJson), plan: k.plan.map { TrainingPlan($0) })
    }

    /// What a pain check-in on the request's day would do to the saved `plan`, beside what is `kept`. Keep the answer
    /// first (``painAnswered(_:report:today:plans:)``): a stop is then never lost with a plan that could not be made.
    public func painPlan(
        _ plan: TrainingPlan, kept: KeptCheckIns, request: PlanAdaptRequest, report: PainReport, units: Units
    ) throws -> PainPlan {
        let request = try Bridge.json(request)
        let report = try Bridge.json(report)
        return try PainPlan(
            try Bridge.call {
                try Self.checkInAnswers.painPlan(
                    kept: kept.kotlin, plan: plan.ref.value, requestJson: request, reportJson: report,
                    imperial: units == .imperial)
            })
    }

    /// The same for the kept pain answer, also days after it was given; nil when the plan needs no easing for it.
    public func keptPainPlan(_ plan: TrainingPlan, kept: KeptCheckIns, request: PlanAdaptRequest, units: Units) throws
        -> PainPlan?
    {
        let request = try Bridge.json(request)
        return try Bridge.call {
            try Self.checkInAnswers.keptPainPlan(
                kept: kept.kotlin, plan: plan.ref.value, requestJson: request, imperial: units == .imperial)
        }.map { try PainPlan($0) }
    }

    func changed(_ plans: [KeptPlan], _ change: ([PlanCopy]) throws -> EngineCheckInChange) throws
        -> CheckInChange
    {
        let k = try Bridge.call { try change(plans.map(\.kotlin)) }
        return CheckInChange(plans: k.plans.map { KeptPlan($0) }, kept: KeptCheckIns(k.kept))
    }
}

/// The error never carries the text: it may be the runner's answer.
func decodeCheckIn<T: Decodable>(_ type: T.Type, _ json: String) throws -> T {
    do {
        return try JSONDecoder().decode(T.self, from: Data(json.utf8))
    } catch {
        throw EngineError(message: "could not read the engine's check-in")
    }
}
