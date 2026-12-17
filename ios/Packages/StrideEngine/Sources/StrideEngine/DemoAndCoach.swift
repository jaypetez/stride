internal import StrideEngineKt

/// A recorded activity summary, as the app stores it (Android's `core:model` `Activity`): SI units, UTC start.
public struct RecordedActivity: Codable, Sendable, Equatable {
    public let id: Int64
    public let name: String
    /// "RUN", "TRAIL_RUN", "TREADMILL_RUN", "WALK", "HIKE", "CYCLE", "SWIM", "STRENGTH" or "OTHER".
    public let sport: String
    public let startEpochSec: Int64
    /// An IANA zone or a fixed offset; nil: the phone's zone.
    public let timeZone: String?
    public let durationSec: Double
    public let movingTimeSec: Double?
    public let distanceM: Double
    public let elevationGainM: Double?
    public let avgHr: Double?
    public let maxHr: Double?
    public let avgSpeedMps: Double?
    public let maxSpeedMps: Double?
    public let avgCadenceSpm: Double?
    public let calories: Double?
    /// "GARMIN", "DEMO" or "FIT_IMPORT" (a FIT file imported by hand, IOS-034).
    public let source: String
    public let hasStreams: Bool
    public let isRaceFlagged: Bool

    /// An activity summary as stored (the database row's columns).
    public init(
        id: Int64, name: String, sport: String, startEpochSec: Int64, timeZone: String?, durationSec: Double,
        movingTimeSec: Double?, distanceM: Double, elevationGainM: Double?, avgHr: Double?, maxHr: Double?,
        avgSpeedMps: Double?, maxSpeedMps: Double?, avgCadenceSpm: Double?, calories: Double?, source: String,
        hasStreams: Bool, isRaceFlagged: Bool
    ) {
        self.id = id
        self.name = name
        self.sport = sport
        self.startEpochSec = startEpochSec
        self.timeZone = timeZone
        self.durationSec = durationSec
        self.movingTimeSec = movingTimeSec
        self.distanceM = distanceM
        self.elevationGainM = elevationGainM
        self.avgHr = avgHr
        self.maxHr = maxHr
        self.avgSpeedMps = avgSpeedMps
        self.maxSpeedMps = maxSpeedMps
        self.avgCadenceSpm = avgCadenceSpm
        self.calories = calories
        self.source = source
        self.hasStreams = hasStreams
        self.isRaceFlagged = isRaceFlagged
    }
}

/// One lap of an activity.
public struct Lap: Codable, Sendable, Equatable {
    public let activityId: Int64
    public let index: Int
    public let startOffsetSec: Double
    public let durationSec: Double
    public let distanceM: Double
    public let avgHr: Double?
    public let maxHr: Double?
    public let avgSpeedMps: Double?
    public let elevationGainM: Double?
    public let avgCadenceSpm: Double?

    /// A lap as stored (the database row's columns).
    public init(
        activityId: Int64, index: Int, startOffsetSec: Double, durationSec: Double, distanceM: Double, avgHr: Double?,
        maxHr: Double?, avgSpeedMps: Double?, elevationGainM: Double?, avgCadenceSpm: Double?
    ) {
        self.activityId = activityId
        self.index = index
        self.startOffsetSec = startOffsetSec
        self.durationSec = durationSec
        self.distanceM = distanceM
        self.avgHr = avgHr
        self.maxHr = maxHr
        self.avgSpeedMps = avgSpeedMps
        self.elevationGainM = elevationGainM
        self.avgCadenceSpm = avgCadenceSpm
    }
}

/// Per-sample streams aligned with `timeSec`; a missing channel is nil, a missing sample NaN.
public struct ActivityStreams: Codable, Sendable, Equatable {
    public let activityId: Int64
    public let timeSec: [Double]
    public let heartRate: [Double]?
    public let speedMps: [Double]?
    public let distanceM: [Double]?
    public let altitudeM: [Double]?
    public let cadenceSpm: [Double]?

    /// Streams as stored: each channel aligned with `timeSec`, NaN for a missing sample.
    public init(
        activityId: Int64, timeSec: [Double], heartRate: [Double]?, speedMps: [Double]?, distanceM: [Double]?,
        altitudeM: [Double]?, cadenceSpm: [Double]?
    ) {
        self.activityId = activityId
        self.timeSec = timeSec
        self.heartRate = heartRate
        self.speedMps = speedMps
        self.distanceM = distanceM
        self.altitudeM = altitudeM
        self.cadenceSpm = cadenceSpm
    }
}

/// One day of health data.
public struct DailyWellness: Codable, Sendable, Equatable {
    /// YYYY-MM-DD.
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

    /// A day as stored (the database row's columns).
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

/// One demo activity with its laps and streams, and (MAP-004) its synthetic GPS route as an encoded polyline: set on
/// every outdoor run, nil on rides and indoor runs.
public struct DemoActivity: Codable, Sendable, Equatable {
    public let activity: RecordedActivity
    public let laps: [Lap]
    public let streams: ActivityStreams?
    public let route: String?
}

/// The synthetic demo season both apps load in demo mode (MVP-020), pinned by demo-season.json.
public struct DemoSeason: Codable, Sendable, Equatable {
    public let activities: [DemoActivity]
    public let wellness: [DailyWellness]
}

/// A coach reply after the number check: sentences with numbers not in the FACTS are removed.
public struct CheckedReply: Codable, Sendable, Equatable {
    public let text: String
    public let removed: [String]
    public let rejected: Bool
}

extension StrideEngine {
    /// The demo season ending on `today` (YYYY-MM-DD): same seed and day, byte-identical data on both apps.
    /// A nil `seed` is the engine's default seed (the one Android uses).
    public func demoSeason(today: String, seed: Int64? = nil) throws -> DemoSeason {
        let kotlinSeed = seed.map { KotlinLong(value: $0) }
        let k = try Bridge.call { try Bridge.kotlin.demoSeason(today: today, seed: kotlinSeed) }
        return DemoSeason(
            activities: k.activities.map { d in
                let a = d.activity
                return DemoActivity(
                    activity: RecordedActivity(
                        id: a.id, name: a.name, sport: a.sport.name, startEpochSec: a.startEpochSec,
                        timeZone: a.timeZone,
                        durationSec: a.durationSec, movingTimeSec: a.movingTimeSec.double, distanceM: a.distanceM,
                        elevationGainM: a.elevationGainM.double, avgHr: a.avgHr.double, maxHr: a.maxHr.double,
                        avgSpeedMps: a.avgSpeedMps.double, maxSpeedMps: a.maxSpeedMps.double,
                        avgCadenceSpm: a.avgCadenceSpm.double, calories: a.calories.double, source: a.source.name,
                        hasStreams: a.hasStreams, isRaceFlagged: a.isRaceFlagged),
                    laps: d.laps.map { l in
                        Lap(
                            activityId: l.activityId, index: Int(l.index), startOffsetSec: l.startOffsetSec,
                            durationSec: l.durationSec, distanceM: l.distanceM, avgHr: l.avgHr.double,
                            maxHr: l.maxHr.double, avgSpeedMps: l.avgSpeedMps.double,
                            elevationGainM: l.elevationGainM.double, avgCadenceSpm: l.avgCadenceSpm.double)
                    },
                    streams: d.streams.map { s in
                        ActivityStreams(
                            activityId: s.activityId, timeSec: s.timeSec.doubles, heartRate: s.heartRate?.doubles,
                            speedMps: s.speedMps?.doubles, distanceM: s.distanceM?.doubles,
                            altitudeM: s.altitudeM?.doubles, cadenceSpm: s.cadenceSpm?.doubles)
                    },
                    route: d.route)
            },
            wellness: k.wellness.map { w in
                DailyWellness(
                    date: w.date, restingHr: w.restingHr.int, hrvLastNightMs: w.hrvLastNightMs.double,
                    hrvWeeklyAvgMs: w.hrvWeeklyAvgMs.double, hrvStatus: w.hrvStatus, sleepSec: w.sleepSec.int,
                    sleepScore: w.sleepScore.int, stressAvg: w.stressAvg.int, bodyBatteryHigh: w.bodyBatteryHigh.int,
                    bodyBatteryLow: w.bodyBatteryLow.int, steps: w.steps.int, weightKg: w.weightKg.double,
                    source: w.source.name)
            })
    }

    /// The coach's plan FACTS JSON (the only plan data the coach sends): the week, phase, paces and today's sessions
    /// as of `today` (`buildPlanFacts`). `vdotJson` is the resolver's VdotResolution JSON, when known.
    public func coachPlanFacts(
        plan: TrainingPlan, today: String, units: Units, vdotJson: String? = nil, adaptations: [String] = []
    ) throws -> String {
        try Bridge.call {
            try Bridge.kotlin.coachPlanFacts(
                plan: plan.ref.value, today: today, imperial: units == .imperial, vdotJson: vdotJson,
                adaptations: adaptations)
        }
    }

    /// The coach's fitness-trend FACTS JSON (`buildTrendFacts`); `inputsJson` is the engine's TrendInputs JSON.
    public func coachTrendFacts(inputsJson: String, vdot: Double?, units: Units) throws -> String {
        try Bridge.call {
            try Bridge.kotlin.coachTrendFacts(
                inputsJson: inputsJson, vdot: vdot.map { KotlinDouble(value: $0) }, imperial: units == .imperial)
        }
    }

    /// Drops the reply's sentences whose numbers are not in the FACTS (`checkReplyNumbers`).
    public func checkReplyNumbers(_ reply: String, factsJson: String) throws -> CheckedReply {
        let k = try Bridge.call { try Bridge.kotlin.checkReplyNumbers(reply: reply, factsJson: factsJson) }
        return CheckedReply(text: k.text, removed: k.removed, rejected: k.rejected)
    }
}
