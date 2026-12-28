import Foundation
internal import StrideEngineKt

// The Today screen (IOS-041): core:shared's `TodaySession`, the same code that pins Android's Today to
// contracts/science-golden/today-screen.json. The app loads rows from its database (platform I/O) and lays out the
// text that comes back; every number, the form band, readiness, the next workout and today's planned session after
// the adaptation rules are the engine's.

/// One stored activity's load (`activity_metrics.load`).
public struct TodayActivityLoad: Codable, Sendable, Equatable {
    public let activityId: Int64
    public let load: Double

    public init(activityId: Int64, load: Double) {
        self.activityId = activityId
        self.load = load
    }
}

/// One stored `daily_load` row's PMC values.
public struct TodayDailyLoad: Codable, Sendable, Equatable {
    public let date: String
    public let load: Double
    public let ctl: Double
    public let atl: Double
    public let tsb: Double
    public let acwr: Double?

    public init(date: String, load: Double, ctl: Double, atl: Double, tsb: Double, acwr: Double?) {
        self.date = date
        self.load = load
        self.ctl = ctl
        self.atl = atl
        self.tsb = tsb
        self.acwr = acwr
    }
}

/// One stored `daily_wellness` row.
public struct TodayWellnessRow: Codable, Sendable, Equatable {
    public let date: String
    public let restingHr: Int?
    public let hrvLastNightMs: Double?
    public let hrvWeeklyAvgMs: Double?
    public let hrvStatus: String?
    public let sleepSec: Int?
    public let sleepScore: Int?
    public let stressAvg: Int?
    public let bodyBatteryHigh: Int?
    public let bodyBatteryLow: Int?
    public let steps: Int?
    public let weightKg: Double?
    /// "GARMIN" or "DEMO".
    public let source: String

    public init(
        date: String, restingHr: Int?, hrvLastNightMs: Double?, hrvWeeklyAvgMs: Double?, hrvStatus: String?,
        sleepSec: Int?, sleepScore: Int?, stressAvg: Int?, bodyBatteryHigh: Int?, bodyBatteryLow: Int?, steps: Int?,
        weightKg: Double?, source: String
    ) {
        self.date = date
        self.restingHr = restingHr
        self.hrvLastNightMs = hrvLastNightMs
        self.hrvWeeklyAvgMs = hrvWeeklyAvgMs
        self.hrvStatus = hrvStatus
        self.sleepSec = sleepSec
        self.sleepScore = sleepScore
        self.stressAvg = stressAvg
        self.bodyBatteryHigh = bodyBatteryHigh
        self.bodyBatteryLow = bodyBatteryLow
        self.steps = steps
        self.weightKg = weightKg
        self.source = source
    }
}

/// One stored `race_result` row (`reasons` joined with a newline, as stored).
public struct TodayRaceRow: Codable, Sendable, Equatable {
    public let activityId: Int64
    public let date: String
    public let startDate: String
    public let name: String
    public let sport: String
    public let distanceM: Double
    public let movingTimeSec: Double
    public let elapsedTimeSec: Double
    public let vdot: Double
    public let score: Double
    public let isRace: Bool
    public let reasons: String
    public let detectedAt: String

    public init(
        activityId: Int64, date: String, startDate: String, name: String, sport: String, distanceM: Double,
        movingTimeSec: Double, elapsedTimeSec: Double, vdot: Double, score: Double, isRace: Bool, reasons: String,
        detectedAt: String
    ) {
        self.activityId = activityId
        self.date = date
        self.startDate = startDate
        self.name = name
        self.sport = sport
        self.distanceM = distanceM
        self.movingTimeSec = movingTimeSec
        self.elapsedTimeSec = elapsedTimeSec
        self.vdot = vdot
        self.score = score
        self.isRace = isRace
        self.reasons = reasons
        self.detectedAt = detectedAt
    }
}

/// What Today reads from the database: Android's `InsightsRepository.today` and `PlanAdaptation.todayView` inputs.
public struct TodayInputs: Encodable, Sendable {
    /// Every stored activity.
    public var activities: [RecordedActivity] = []
    public var loads: [TodayActivityLoad] = []
    public var profile = RunnerProfile()
    /// The stored daily series, oldest first.
    public var dailyLoads: [TodayDailyLoad] = []
    /// The stored wellness days: the newest fills the tiles, the last 90 days' resting HR feeds readiness and the plan.
    public var wellness: [TodayWellnessRow] = []
    public var races: [TodayRaceRow] = []
    public var raceOverrides: [StoredRaceVerdict] = []
    /// The saved plan's stored progress.
    public var progress: [ProgressRow] = []
    public var progressOverrides: [ProgressOverrideRow] = []
    /// The state stored with the saved plan: it tells the engine which breaks the plan is eased for already.
    public var planState: String?
    /// YYYY-MM-DD in the phone's zone.
    public var today: String
    /// The current instant (ISO-8601) in the phone's zone: the engine reads its first ten characters as the day.
    public var now: String
    /// The phone's zone (IANA or offset).
    public var zone: String
    /// The kept answer to "How do you feel?" as it is stored (``StrideEngine/checkInAnswered(_:symptom:today:)``); nil
    /// without one. The engine applies its hold to the plan, the suggested workout, the widget, the Siri answer and the
    /// morning report.
    public var checkIn: String?

    public init(today: String, now: String, zone: String) {
        self.today = today
        self.now = now
        self.zone = zone
    }
}

/// Form (TSB) and its band; `tsb` nil: not enough history yet.
public struct TodayFormSummary: Sendable, Equatable {
    public let date: String?
    /// "+3", "−12" or "0".
    public let tsb: String?
    /// "FRESH", "NEUTRAL", "PRODUCTIVE" or "OVERREACHING".
    public let band: String?
    public let ctl: String?
    public let atl: String?

    public init(
        date: String?, tsb: String?, band: String?, ctl: String?, atl: String?
    ) {
        self.date = date
        self.tsb = tsb
        self.band = band
        self.ctl = ctl
        self.atl = atl
    }
}

/// Readiness: the 0...100 score, its level ("HIGH", "MODERATE", "LOW" or "UNKNOWN") and why, resting HR first.
public struct TodayReadinessSummary: Sendable, Equatable {
    public let score: Int
    public let level: String
    public let reasons: [String]

    public init(
        score: Int, level: String, reasons: [String]
    ) {
        self.score = score
        self.level = level
        self.reasons = reasons
    }
}

/// A target of the next workout: `kind` is "time", "distance", "pace" or "hr" (`value` is the zone number for hr).
public struct TodayWorkoutTarget: Sendable, Equatable, Hashable {
    public let kind: String
    public let value: String

    public init(
        kind: String, value: String
    ) {
        self.kind = kind
        self.value = value
    }
}

/// The next workout.
public struct TodayWorkoutSummary: Sendable, Equatable {
    /// "Easy", "Long", "Interval"...
    public let typeName: String
    public let title: String
    public let details: String
    public let targets: [TodayWorkoutTarget]
    public let rationale: String

    public init(
        typeName: String, title: String, details: String, targets: [TodayWorkoutTarget], rationale: String
    ) {
        self.typeName = typeName
        self.title = title
        self.details = details
        self.targets = targets
        self.rationale = rationale
    }
}

/// Today's planned session after the adaptation rules: what to run, what was planned when that differs, a readiness
/// deferral and why. `halted`: the safety layer stopped coaching, show only `reasons`.
public struct TodayPlanSummary: Sendable, Equatable {
    public let sessions: [String]
    public let planned: [String]
    public let deferredTitle: String?
    /// YYYY-MM-DD; nil: eased today, not moved.
    public let deferredTo: String?
    /// Readiness's first reason; nil: say "readiness is low".
    public let deferredWhy: String?
    public let reasons: [String]
    public let halted: Bool
    /// Every session in `sessions` was run before a check-in held the day: say so, do not offer it.
    public let alreadyRun: Bool
    /// What to say in place of today's race while a check-in holds it; nil when there is no race to hold.
    public let noRace: String?

    public init(
        sessions: [String], planned: [String], deferredTitle: String?, deferredTo: String?, deferredWhy: String?,
        reasons: [String], halted: Bool, alreadyRun: Bool = false, noRace: String? = nil
    ) {
        self.sessions = sessions
        self.planned = planned
        self.deferredTitle = deferredTitle
        self.deferredTo = deferredTo
        self.deferredWhy = deferredWhy
        self.reasons = reasons
        self.halted = halted
        self.alreadyRun = alreadyRun
        self.noRace = noRace
    }
}

/// The last run; the app shows `startEpochSec` in `timeZone` as a day and time.
public struct TodayLastRunSummary: Sendable, Equatable {
    public let activityId: Int64
    public let name: String
    public let startEpochSec: Int64
    public let timeZone: String?
    public let distance: String
    public let time: String
    public let pace: String
    /// Nil before the recompute has run.
    public let load: String?

    public init(
        activityId: Int64, name: String, startEpochSec: Int64, timeZone: String?, distance: String, time: String,
        pace: String, load: String?
    ) {
        self.activityId = activityId
        self.name = name
        self.startEpochSec = startEpochSec
        self.timeZone = timeZone
        self.distance = distance
        self.time = time
        self.pace = pace
        self.load = load
    }
}

/// One row of the week table.
public struct TodayWeekLine: Sendable, Equatable {
    public let current: String
    public let previous: String
    public let change: String

    public init(
        current: String, previous: String, change: String
    ) {
        self.current = current
        self.previous = previous
        self.change = change
    }
}

/// This week against last week.
public struct TodayWeekSummary: Sendable, Equatable {
    /// "km" or "mi".
    public let distanceUnit: String
    public let distance: TodayWeekLine
    public let time: TodayWeekLine
    public let load: TodayWeekLine
    public let runs: TodayWeekLine

    public init(
        distanceUnit: String, distance: TodayWeekLine, time: TodayWeekLine, load: TodayWeekLine, runs: TodayWeekLine
    ) {
        self.distanceUnit = distanceUnit
        self.distance = distance
        self.time = time
        self.load = load
        self.runs = runs
    }
}

/// A wellness tile: `kind` is "restingHr", "hrv", "sleep", "bodyBattery" or "stress"; `caption` is the HRV status, the
/// sleep score or Body Battery's low.
public struct TodayWellnessItem: Sendable, Equatable, Hashable {
    public let kind: String
    public let value: String
    public let caption: String?

    public init(
        kind: String, value: String, caption: String?
    ) {
        self.kind = kind
        self.value = value
        self.caption = caption
    }
}

/// The newest wellness day.
public struct TodayWellnessSummary: Sendable, Equatable {
    public let date: String
    public let items: [TodayWellnessItem]

    public init(
        date: String, items: [TodayWellnessItem]
    ) {
        self.date = date
        self.items = items
    }
}

/// Everything Today shows, as text.
public struct TodayReport: Sendable, Equatable {
    public let today: String
    /// No runs and no form yet: show the empty state.
    public let isEmpty: Bool
    public let form: TodayFormSummary
    public let readiness: TodayReadinessSummary?
    public let nextWorkout: TodayWorkoutSummary?
    /// A plan is saved: show the plan card and the check-in entry.
    public let hasPlan: Bool
    public let plan: TodayPlanSummary?
    public let lastRun: TodayLastRunSummary?
    public let week: TodayWeekSummary
    public let wellness: TodayWellnessSummary?
    /// What the kept check-in means today; the app sets it when something holds.
    public var checkIn: CheckInState?

    public init(
        today: String, isEmpty: Bool, form: TodayFormSummary, readiness: TodayReadinessSummary?,
        nextWorkout: TodayWorkoutSummary?, hasPlan: Bool, plan: TodayPlanSummary?, lastRun: TodayLastRunSummary?,
        week: TodayWeekSummary, wellness: TodayWellnessSummary?
    ) {
        self.today = today
        self.isEmpty = isEmpty
        self.form = form
        self.readiness = readiness
        self.nextWorkout = nextWorkout
        self.hasPlan = hasPlan
        self.plan = plan
        self.lastRun = lastRun
        self.week = week
        self.wellness = wellness
    }
}

/// Today over one set of stored rows: add the streams of ``streamIds``, then read the ``report(imperial:)``.
public struct TodayEngineSession: Sendable {
    let ref: KotlinRef<StrideEngineKt.TodaySession>
    /// Activities whose streams the week's intensity split reads.
    public let streamIds: [Int64]

    /// One activity's streams.
    public func addStreams(_ streams: ActivityStreams) {
        TodayBridge.shared.addStreams(session: ref.value, streams: streams.kotlin)
    }

    /// The screen's text, in miles when `imperial`.
    public func report(imperial: Bool) throws -> TodayReport {
        let k = try Bridge.call { try TodayBridge.shared.screen(session: ref.value, imperial: imperial) }
        return TodayReport(k)
    }
}

extension StrideEngine {
    /// Starts Today over `inputs` and the saved `plan`, if any.
    public func todaySession(_ inputs: TodayInputs, plan: TrainingPlan?) throws -> TodayEngineSession {
        let json = try Bridge.json(inputs)
        let k = try Bridge.call { try TodayBridge.shared.todaySession(requestJson: json, plan: plan?.ref.value) }
        return TodayEngineSession(ref: KotlinRef(k), streamIds: k.streamIds.map(\.int64Value))
    }
}

// MARK: - Mapping

extension ActivityStreams {
    var kotlin: StrideEngineKt.ModelActivityStreams {
        let of = KotlinDoubleArray.of
        return Bridge.kotlin.activityStreams(
            activityId: activityId, timeSec: of(timeSec), heartRate: heartRate.map(of), speedMps: speedMps.map(of),
            distanceM: distanceM.map(of), altitudeM: altitudeM.map(of), cadenceSpm: cadenceSpm.map(of))
    }
}

extension TodayReport {
    init(_ k: StrideEngineKt.TodayScreenModel) {
        let f = k.form
        let week = k.week
        self.init(
            today: k.today,
            isEmpty: k.isEmpty,
            form: TodayFormSummary(date: f.date, tsb: f.tsb, band: f.band, ctl: f.ctl, atl: f.atl),
            readiness: k.readiness.map { r in
                TodayReadinessSummary(score: Int(r.score), level: r.level, reasons: r.reasons)
            },
            nextWorkout: k.nextWorkout.map { w in
                TodayWorkoutSummary(
                    typeName: w.typeName, title: w.title, details: w.sessionDescription,
                    targets: w.targets.map { TodayWorkoutTarget(kind: $0.kind, value: $0.value) },
                    rationale: w.rationale)
            },
            hasPlan: k.hasPlan,
            plan: k.plan.map { p in
                TodayPlanSummary(
                    sessions: p.sessions, planned: p.planned, deferredTitle: p.deferredTitle, deferredTo: p.deferredTo,
                    deferredWhy: p.deferredWhy, reasons: p.reasons, halted: p.halted, alreadyRun: p.alreadyRun,
                    noRace: p.noRace)
            },
            lastRun: k.lastRun.map { r in
                TodayLastRunSummary(
                    activityId: r.activityId, name: r.name, startEpochSec: r.startEpochSec, timeZone: r.timeZone,
                    distance: r.distance, time: r.time, pace: r.pace, load: r.runLoad)
            },
            week: TodayWeekSummary(
                distanceUnit: week.distanceUnit, distance: TodayWeekLine(week.distance), time: TodayWeekLine(week.time),
                load: TodayWeekLine(week.weekLoad), runs: TodayWeekLine(week.runs)),
            wellness: k.wellness.map { w in
                TodayWellnessSummary(
                    date: w.date,
                    items: w.tiles.map { TodayWellnessItem(kind: $0.kind, value: $0.value, caption: $0.caption) })
            })
    }
}

extension TodayWeekLine {
    init(_ k: StrideEngineKt.TodayWeekRow) {
        self.init(current: k.current, previous: k.previous, change: k.change)
    }
}
