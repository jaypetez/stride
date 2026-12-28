import Foundation
internal import StrideEngineKt

// Today put together (IOS-116): core:shared's `DayReader`, the rules Android's screens draw today with. The app hands over
// the stored rows, the saved plan and what is kept of the check-ins, and gets one answer for every surface. Nothing here
// throws: what cannot be worked out is a day without training, and no text says why a check-in holds a day, except in
// ``EngineDay/report``, which is for the app's own screens (ADR 0011).

/// One day's rows and clock.
public struct DayRequest: Codable, Sendable, Equatable {
    /// The state stored with the plan revision; nil without one.
    public var stateJson: String?
    /// `recovery` and `loads` must be set: readiness is scored from them. Without them the day is a stop.
    public var rows: PlanAdaptRows
    /// YYYY-MM-DD in the phone's zone.
    public var today: String
    /// The current instant (ISO-8601) in the phone's zone: the engine reads its first ten characters as the day.
    /// Another day than `today` is a stop.
    public var now: String
    /// The phone's zone (IANA or offset); an unknown one is a stop.
    public var zone: String
    /// What the runner entered about the plan's race: the gentle days after it, and so today's suggestion, depend on it.
    /// Nil when nothing is stored.
    public var racePlan: RacePlanInputs?
    /// The run the runner said did not replace today's session.
    public var stillToDoFor: Int64?

    public init(
        stateJson: String?, rows: PlanAdaptRows, today: String, now: String, zone: String,
        racePlan: RacePlanInputs? = nil, stillToDoFor: Int64? = nil
    ) {
        self.stateJson = stateJson
        self.rows = rows
        self.today = today
        self.now = now
        self.zone = zone
        self.racePlan = racePlan
        self.stillToDoFor = stillToDoFor
    }
}

// MARK: - Today's answer

/// What today is. Exactly one holds.
public enum TodayAnswerKind: String, Codable, Sendable {
    /// No training: only the messages.
    case halted = "HALTED"
    /// Today's session is not worked out yet.
    case waiting = "WAITING"
    case done = "DONE"
    case skipped = "SKIPPED"
    case race = "RACE"
    case session = "SESSION"
    case recovery = "RECOVERY"
    case rest = "REST"
    /// No plan covers today: the engine's own suggestion.
    case suggested = "SUGGESTED"
    /// Nothing to go on yet.
    case none = "NONE"
}

/// One bar of a session's shape.
public struct TodayStep: Codable, Sendable, Equatable {
    /// The pace band's letter ("E" to "R"); nil for a jog, walk or stand.
    public let zone: String?
    public let weight: Double
    public let intensity: Double
    public let isWork: Bool
}

/// One session of today, as text.
public struct TodaySessionView: Codable, Sendable, Equatable {
    /// Its position in the day.
    public let index: Int
    public let title: String
    /// "11.2" and "km", or "45" and "min"; nil without either.
    public let number: String?
    public let unit: String?
    public let durationText: String?
    public let paceText: String?
    /// How much of the session `paceText` is for; nil when it is all of it.
    public let workText: String?
    public let description: String
    public let steps: [TodayStep]
    public let isHard: Bool
    public let done: Bool
    /// A race of which only a part was run.
    public let raceAhead: Bool
    public let skipped: Bool
    /// The run it was done as.
    public let runId: Int64?
}

/// What a rule made of today's session.
public struct SessionChange: Codable, Sendable, Equatable {
    public enum Kind: String, Codable, Sendable {
        case none, kept, eased, moved, rest, stopped
    }

    public let kind: Kind
    public let word: String
    public let sentence: String
    public let planned: String?
    public let today: String?
    /// The day it moved to (YYYY-MM-DD).
    public let movedTo: String?
    public let byReadiness: Bool
}

/// Today's single answer.
public struct TodayAnswer: Codable, Sendable, Equatable {
    public let kind: TodayAnswerKind
    public let date: String
    public let session: TodaySessionView?
    public let others: [TodaySessionView]
    /// Set only when a rule changed today.
    public let change: SessionChange?
    /// Why training is stopped; empty otherwise.
    public let messages: [String]
    public let why: String?
}

/// One day of the week beside the answer.
public struct TodayWeekDay: Codable, Sendable, Equatable {
    public enum Mark: String, Codable, Sendable {
        case done = "DONE"
        case partial = "PARTIAL"
        case missed = "MISSED"
        case skipped = "SKIPPED"
        case planned = "PLANNED"
        case rest = "REST"
    }

    public let date: String
    public let mark: Mark
    public let isToday: Bool
    public let isHard: Bool
}

/// The week so far against its plan.
public struct TodayWeekProgress: Codable, Sendable, Equatable {
    public let weekNumber: Int?
    public let weekCount: Int?
    public let doneText: String
    public let plannedText: String?
    /// 0 to 1.
    public let fraction: Double?
    /// Monday first; empty without a plan week.
    public let days: [TodayWeekDay]
    public let lastWeekText: String
}

// MARK: - Readiness

/// One signal readiness is judged by.
public struct ReadinessSignalModel: Codable, Sendable, Equatable {
    public enum Signal: String, Codable, Sendable {
        case restingHr = "resting_hr"
        case hrv, sleep, load
        case selfReport = "self_report"
    }

    public enum Status: String, Codable, Sendable {
        case normal, strained
        case noData = "no_data"
    }

    public let id: Signal
    public let label: String
    public let status: Status
    public let statusWord: String
    public let value: String?
    public let normal: String?
    public let position: Double?
    public let trackPosition: Double?
    public let enoughData: Bool
    /// Readings so far of those needed, while the normal range is being learned.
    public let progress: String?
    public let sentence: String
}

/// Today's readiness and what it did to the session.
public struct ReadinessScreenModel: Codable, Sendable, Equatable {
    public enum Verdict: String, Codable, Sendable {
        case ready, watch, ease, unknown
    }

    public let date: String
    public let verdict: Verdict
    public let word: String
    public let headline: String
    public let reasons: [String]
    public let signals: [ReadinessSignalModel]
    public let change: SessionChange
    /// Today's own answers; nil when not answered.
    public let selfReport: SelfReport?
    /// Nothing was measured today yet.
    public let waitingForToday: Bool
}

extension ReadinessScreenModel {
    /// Where the normal part of a signal's lane starts and ends, 0 to 1, for ``ReadinessSignalModel/trackPosition``.
    public static let normalBand: ClosedRange<Double> = {
        let band = DayBridge.shared.readinessBand().map(\.doubleValue)
        guard let low = band.first, let high = band.last, low <= high else { return 0...1 }
        return low...high
    }()
}

// MARK: - Beside the answer

/// The last run, as text. The app formats `startEpochSec` in `timeZone` as a day and time.
public struct TodayRun: Codable, Sendable, Equatable {
    public let activityId: Int64
    public let name: String
    public let startEpochSec: Int64
    public let timeZone: String?
    public let distance: String
    public let time: String
    public let pace: String
    public let runLoad: String?
}

/// The newest day with readings.
public struct TodayBody: Codable, Sendable, Equatable {
    /// One reading; there is none for what was not measured. `caption` is the HRV status, the sleep score or Body
    /// Battery's low.
    public struct Tile: Codable, Sendable, Equatable {
        /// "restingHr", "hrv", "sleep", "bodyBattery" or "stress".
        public let kind: String
        public let value: String
        public let caption: String?
    }

    public let date: String
    public let tiles: [Tile]
}

/// The race Today counts down to.
public struct TodayRace: Codable, Sendable, Equatable {
    public let date: String
    /// Whole days left; 0 on race day.
    public let daysToGo: Int
}

/// What Today shows around the answer; all empty while training is stopped.
public struct TodayBeside: Codable, Sendable, Equatable {
    /// Nothing is stored yet, no run and no plan: the first start.
    public let isEmpty: Bool
    public let hasPlan: Bool
    /// There is a run today already: a suggestion is for the next one.
    public let ranToday: Bool
    public let lastRun: TodayRun?
    public let body: TodayBody?
    /// `body` is today's: last night is in.
    public let bodyIsToday: Bool
    /// Nil without a race ahead, and when a check-in holds it.
    public let race: TodayRace?
    /// The race, of the plan or the profile, is today and a check-in holds it: say so in place of a countdown.
    public let raceHeldToday: Bool

    fileprivate static let nothing = TodayBeside(
        isEmpty: false, hasPlan: false, ranToday: false, lastRun: nil, body: nil, bodyIsToday: false, race: nil,
        raceHeldToday: false)
}

/// Today, for the app's own screens only: it says what was answered.
public struct DayReport: Codable, Sendable, Equatable {
    public let answer: TodayAnswer
    public let week: TodayWeekProgress
    /// Nil when today could not be worked out.
    public let readiness: ReadinessScreenModel?
    public let checkIn: CheckInSummary
    /// A run today is not matched to the plan: ask whether it replaced the session before offering that.
    public let askIfDone: Bool
    /// The race is today and a check-in holds it: nothing may offer it.
    public let noRacing: Bool
    /// A check-in holds the plan's race, still to be run, or training is stopped: show no countdown, target or splits for it.
    public let raceHeld: Bool
    /// The plan's race was run.
    public let raceRun: Bool
    /// The last run, the newest readings, the race ahead, and what is stored at all.
    public let beside: TodayBeside
}

// MARK: - The plan's week and a session

public enum SessionState: String, Codable, Sendable {
    case done
    case partlyDone = "partly_done"
    case missed, skipped, today, planned, rest
}

/// What the runner can do with a session. Offer only these.
public enum SessionAction: String, Codable, Sendable {
    case openRun = "open_run"
    case markDone = "mark_done"
    case unlinkRun = "unlink_run"
    case shorten, move, swap, skip
    case removeRace = "remove_race"
    case sendToWatch = "send_to_watch"
}

/// One bar of a session's shape: where it starts and how wide and high it is, all 0 to 1.
public struct StepBar: Codable, Sendable, Equatable {
    public let zone: String
    public let zoneIndex: Int?
    public let start: Double
    public let width: Double
    public let height: Double
}

/// One session in a day of the week.
public struct PlanWeekSession: Codable, Sendable, Equatable {
    /// `<date>.<index>`: what to mark it with, and to open it with (``EngineDay/planSession(_:)``).
    public let key: String
    public let type: String
    public let title: String
    public let totalsText: String?
    public let state: SessionState
    public let bars: [StepBar]
    public let lengthFraction: Double
    public let isHard: Bool
    public let matchedRunId: String?
    /// When to stop a longer long run (#1219) that is still to come; nil for every other session.
    public let stopText: String?
}

public struct PlanWeekDay: Codable, Sendable, Equatable {
    public let date: String
    public let dateText: String
    public let isToday: Bool
    public let isPast: Bool
    /// The day may be moved, swapped, shortened or skipped.
    public let canEdit: Bool
    /// Why the day is lighter than usual.
    public let note: String?
    public let sessions: [PlanWeekSession]
}

public struct PlanWeekTotals: Codable, Sendable, Equatable {
    public let plannedText: String
    public let doneText: String
    public let doneFraction: Double
    public let plannedTimeText: String
    public let plannedRuns: Int
    public let doneRuns: Int
    public let hardRuns: Int
}

/// One week of the plan, as the Plan tab draws it.
public struct PlanWeekModel: Codable, Sendable, Equatable {
    public let weekNumber: Int
    public let weekCount: Int
    public let title: String
    public let phase: String
    public let phaseName: String
    public let datesText: String
    public let startDate: String
    public let endDate: String
    public let isCurrent: Bool
    public let isRaceWeek: Bool
    public let totals: PlanWeekTotals
    public let days: [PlanWeekDay]
}

public struct SessionStepPart: Codable, Sendable, Equatable {
    public let name: String
    public let amountText: String
    public let effort: String
    public let zone: String
    public let zoneIndex: Int?
    public let paceText: String?
}

/// One step of a session: its parts, run `repeat` times.
public struct SessionStepModel: Codable, Sendable, Equatable {
    public let `repeat`: Int
    public let parts: [SessionStepPart]
}

/// One session of the plan in full.
public struct SessionModel: Codable, Sendable, Equatable {
    public let key: String
    public let date: String
    public let dateText: String
    public let weekNumber: Int
    public let type: String
    public let title: String
    /// What it is for, in one plain sentence.
    public let purpose: String
    public let totalsText: String?
    public let state: SessionState
    public let bars: [StepBar]
    public let steps: [SessionStepModel]
    public let paceText: String?
    public let why: String
    /// The workout notation.
    public let notation: String
    public let fuelHint: String?
    public let matchedRunId: String?
    /// What was run; nil until done.
    public let doneText: String?
    public let actions: [SessionAction]
}

/// The page of one session.
public struct SessionPage: Codable, Sendable, Equatable {
    public enum Kind: String, Codable, Sendable {
        case session
        /// Training is stopped, whatever day was asked for: only the messages.
        case halted
        /// A rest day, or no such session.
        case none
        case waiting
    }

    public struct MoveDay: Codable, Sendable, Equatable {
        public let date: String
        /// It holds a run already: the two days would swap.
        public let taken: Bool
    }

    public struct Model: Codable, Sendable, Equatable {
        public enum Source: String, Codable, Sendable {
            case plan = "PLAN"
            case suggestion = "SUGGESTION"
        }

        public enum Status: String, Codable, Sendable {
            case completed, partial, missed, skipped
        }

        public let date: String
        public let source: Source
        public let session: TodaySessionView
        public let detail: SessionModel
        /// What to mark it with; nil for a suggestion.
        public let key: String?
        /// Nil while it is still to come.
        public let status: Status?
        public let isToday: Bool
        public let isPast: Bool
        public let change: SessionChange?
        /// The days it can move to, soonest first.
        public let moveDays: [MoveDay]
        /// The lengths it can be cut to, longest first.
        public let shorterMinutes: [Int]
        /// Long enough, or a race: worth planning what to eat and drink.
        public let needsFuel: Bool
        /// False for a race a check-in holds: it has no workout to send.
        public let canSend: Bool
        /// Why it is this session: for a suggestion or a changed day, and only when ``change`` has not said it.
        public let reason: String?
    }

    public let kind: Kind
    /// Only for ``Kind/session``.
    public let model: Model?
    public let messages: [String]
    /// Set when a check-in rules the session out.
    public let reason: String?
    /// ``EngineDay/watchWeek()`` has the workout of these very steps: only then may the page offer to send it.
    public let onWatch: Bool
}

// MARK: - The day

/// Today put together. ``report``, ``session(date:index:)``, ``plan``, ``planWeek(_:)`` and ``planSession(_:)`` are for the
/// app's own screens. The others may leave it: they say "rest" or "easy" and never why.
public struct EngineDay: Sendable {
    /// Also read by the calls in `PlanPaces.swift` and `RaceHub.swift`.
    let ref: KotlinRef<DayReader>
    private let today: String

    fileprivate init(_ day: DayReader, today: String) {
        ref = KotlinRef(day)
        self.today = today
    }

    private static var bridge: DayBridge { DayBridge.shared }

    /// The activities whose streams to add before the first read, as ``TodayEngineSession/streamIds``.
    public var streamIds: [Int64] { ref.value.streamIds.map(\.int64Value) }

    /// Adds one activity's streams.
    public func addStreams(_ streams: ActivityStreams) {
        Self.bridge.addStreams(day: ref.value, streams: streams.kotlin)
    }

    /// The `log` with this day noted, to store in its place: after the first read of the day. Unchanged without a plan, and
    /// when the day could not be worked out.
    public func noted(_ log: PlanDayLog) -> PlanDayLog {
        PlanDayLog(stored: Self.bridge.noted(day: ref.value, log: log.stored))
    }

    public var report: DayReport {
        (try? Self.decode(DayReport.self, Self.bridge.reportJson(day: ref.value))) ?? .stopped(today)
    }

    /// The page of session `index` on `date`.
    public func session(date: String, index: Int) -> SessionPage {
        (try? Self.decode(
            SessionPage.self, Self.bridge.sessionJson(day: ref.value, date: date, index: Int32(clamping: index))))
            ?? SessionPage(kind: .halted, model: nil, messages: [DayReport.unreadable], reason: nil, onWatch: false)
    }

    /// The saved plan as every screen draws it. Never save it: the days a check-in holds are eased in it.
    public var plan: TrainingPlan? { ref.value.plan.map { TrainingPlan($0) } }

    /// One week of ``plan`` with what was done, the week of today without a number; nil without such a week and while
    /// training is stopped.
    public func planWeek(_ number: Int? = nil) -> PlanWeekModel? {
        Self.bridge.planWeekJson(day: ref.value, number: Int32(clamping: number ?? 0))
            .flatMap { try? Self.decode(PlanWeekModel.self, $0) }
    }

    /// The Plan tab's This week view; nil without a plan and while training is stopped.
    public func planPage() -> PlanPage? {
        Self.bridge.planPageJson(day: ref.value).flatMap { try? Self.decode(PlanPage.self, $0) }
    }

    /// The Plan tab's Season view; nil without a plan and while training is stopped.
    public func planSeason() -> PlanSeason? {
        Self.bridge.planSeasonJson(day: ref.value).flatMap { try? Self.decode(PlanSeason.self, $0) }
    }

    /// The session with `key` of ``plan``; nil when it has none and while training is stopped.
    public func planSession(_ key: String) -> SessionModel? {
        Self.bridge.planSessionJson(day: ref.value, key: key).flatMap { try? Self.decode(SessionModel.self, $0) }
    }

    /// The widget's snapshot and the Siri answer.
    public func widget() throws -> TodayWidget {
        try Self.decode(TodayWidget.self, Self.bridge.widgetJson(day: ref.value))
    }

    public func morningReport() throws -> MorningReport {
        try Self.decode(MorningReport.self, Self.bridge.morningReportJson(day: ref.value))
    }

    /// The plan as an `.ics` file stamped at `epochSec`; nil without a plan and while training is stopped.
    public func calendarFile(timeZone: String?, epochSec: Int64) -> String? {
        Self.bridge.ics(day: ref.value, timeZone: timeZone, epochSec: epochSec)
    }

    /// The plan whose sessions may become calendar events; nil without a plan and while training is stopped.
    public var exportedPlan: TrainingPlan? { ref.value.exportedPlan().map { TrainingPlan($0) } }

    /// The coming week for the watch; empty without a plan and while training is stopped.
    public func watchWeek() throws -> [WatchSession] {
        try Self.decode([WatchSession].self, Self.bridge.watchWeekJson(day: ref.value))
    }

    /// The coach's plan facts JSON; nil without a plan and while training is stopped: ask the coach nothing then.
    public var coachPlanFacts: String? { Self.bridge.coachPlanFacts(day: ref.value) }

    /// The coach's readiness facts JSON, without the runner's own answers; nil under any check-in. Send it only
    /// once the runner has accepted the coach's note about readiness, as Android asks (`coachNoteAccepted`).
    public var coachReadiness: String? { Self.bridge.coachReadiness(day: ref.value) }

    /// The error never carries the text: it may name the runner's answer.
    private static func decode<T: Decodable>(_ type: T.Type, _ json: String) throws -> T {
        do {
            return try JSONDecoder().decode(T.self, from: Data(json.utf8))
        } catch {
            throw EngineError(message: "could not read the engine's day")
        }
    }
}

extension DayReport {
    static let unreadable = "Stride could not work out your training for today, so it shows none."

    /// What to show when even the engine's answer cannot be read.
    fileprivate static func stopped(_ today: String) -> DayReport {
        DayReport(
            answer: TodayAnswer(
                kind: .halted, date: today, session: nil, others: [], change: nil, messages: [unreadable], why: nil),
            week: TodayWeekProgress(
                weekNumber: nil, weekCount: nil, doneText: "", plannedText: nil, fraction: nil, days: [],
                lastWeekText: ""),
            readiness: nil, checkIn: .stoppedForNow, askIfDone: false, noRacing: true, raceHeld: true, raceRun: false,
            beside: .nothing)
    }
}

extension StrideEngine {
    /// Today over `request`, the saved `plan` (nil: none) and what is `kept` of the check-ins. It never fails: what cannot
    /// be read is a stop. Read it again after every answer, sync, change of the plan, and at midnight. With the `log` of
    /// the plan's days, no page counts a day it names against the runner.
    public func day(
        _ request: DayRequest, plan: TrainingPlan?, kept: KeptCheckIns, log: PlanDayLog? = nil, units: Units
    ) -> EngineDay {
        // An empty request does not read, which is a stop too.
        let json = (try? Bridge.json(request)) ?? ""
        let day = DayBridge.shared.day(
            kept: kept.kotlin, log: log?.text, plan: plan?.ref.value, requestJson: json, today: request.today,
            imperial: units == .imperial)
        return EngineDay(day, today: request.today)
    }

    /// Readiness by itself, as engine JSON, from its input. The screens read it with the check-ins (``EngineDay/report``).
    public func readinessV2(inputJson: String) throws -> String {
        try Bridge.call { try ReadinessBridge.shared.readinessJson(inputJson: inputJson) }
    }

    /// A workout as readiness and an illness ("none", "above_neck", "systemic", "cardiac") leave it, all as engine JSON.
    public func easedWorkout(_ workoutJson: String, readinessJson: String, illness: String) throws -> String {
        try Bridge.call {
            try ReadinessBridge.shared.easedWorkoutJson(
                workoutJson: workoutJson, readinessJson: readinessJson, illness: illness)
        }
    }
}
