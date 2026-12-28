import Foundation
internal import StrideEngineKt

// The Fitness screen (IOS-044): core:shared `FitnessSession`, the same functions Android's InsightsRepository uses
// for the PMC, ACWR, resting-HR, intensity, VDOT (IOS-045, FitnessVdot.swift), calendar and zones cards. The app
// loads rows from its database and the engine returns every chart value, axis tick and formatted number; SwiftUI
// only lays them out.
// contracts/science-golden's fitness-screen.json pins the screen for the demo season.

/// One stored `daily_load` row, as the Fitness screen reads it.
public struct StoredDailyLoad: Codable, Sendable, Equatable {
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

/// One stored day's resting HR (`daily_wellness.resting_hr`); nil when Garmin had none.
public struct RestingHrReading: Codable, Sendable, Equatable {
    public let date: String
    public let restingHr: Int?

    public init(date: String, restingHr: Int?) {
        self.date = date
        self.restingHr = restingHr
    }
}

/// What the Fitness screen reads from the database.
public struct FitnessRequest: Encodable, Sendable {
    /// Every stored activity.
    public var activities: [RecordedActivity]
    public var profile: RunnerProfile
    /// The stored daily series, oldest first.
    public var dailyLoads: [StoredDailyLoad]
    public var wellness: [RestingHrReading]
    /// YYYY-MM-DD in the phone's zone.
    public var today: String
    /// The phone's zone (IANA or offset).
    public var zone: String
    /// The stored `race_result` rows (the VDOT card, IOS-045).
    public var raceResults: [StoredRaceResult]
    /// The user's race verdicts.
    public var raceOverrides: [RaceVerdict]
    /// The time trials and race conditions the runner typed in.
    public var vdotInputs: VdotUserInputs

    public init(
        activities: [RecordedActivity], profile: RunnerProfile, dailyLoads: [StoredDailyLoad],
        wellness: [RestingHrReading], today: String, zone: String, raceResults: [StoredRaceResult] = [],
        raceOverrides: [RaceVerdict] = [], vdotInputs: VdotUserInputs = VdotUserInputs()
    ) {
        self.activities = activities
        self.profile = profile
        self.dailyLoads = dailyLoads
        self.wellness = wellness
        self.today = today
        self.zone = zone
        self.raceResults = raceResults
        self.raceOverrides = raceOverrides
        self.vdotInputs = vdotInputs
    }
}

/// One axis value and its label, as the engine formats it.
public struct ChartTick: Codable, Sendable, Equatable, Hashable {
    public let value: Double
    public let label: String
}

/// A PMC / ACWR time window: `key` is the engine's name (`SIX_WEEKS`, `THREE_MONTHS`, `SIX_MONTHS`, `ONE_YEAR`).
public struct FitnessRangeOption: Codable, Sendable, Equatable, Hashable {
    public let key: String
    public let days: Int
}

public struct PmcChartPoint: Codable, Sendable, Equatable {
    public let date: String
    public let ctl: Double
    public let atl: Double
    public let tsb: Double
    public let ctlText: String
    public let atlText: String
    public let tsbText: String
}

/// Fitness, fatigue and form over the range.
public struct PmcCardModel: Codable, Sendable, Equatable {
    public let days: Int
    public let points: [PmcChartPoint]
    public let latestCtl: String?
    public let latestAtl: String?
    public let latestTsb: String?
    /// CTL per week ("+1.2"); nil until the series is a week long.
    public let ramp: String?
    /// Four evenly spaced dates for the x axis.
    public let xLabels: [String]
    public let yTicks: [ChartTick]
}

public struct AcwrChartPoint: Codable, Sendable, Equatable {
    public let date: String
    public let acwr: Double?
    public let acwrText: String?
    public let spike: Bool
}

/// The acute:chronic workload ratio over the range.
public struct AcwrCardModel: Codable, Sendable, Equatable {
    public let days: Int
    public let points: [AcwrChartPoint]
    public let latest: String?
    public let spikeDays: Int
    public let sweetSpotMin: Double
    public let sweetSpotMax: Double
    public let spike: Double
    public let sweetSpotMinText: String
    public let sweetSpotMaxText: String
    public let spikeText: String
    public let xLabels: [String]
    public let yTicks: [ChartTick]
}

public struct RestingHrChartPoint: Codable, Sendable, Equatable {
    public let date: String
    public let bpm: Double?
    public let bpmText: String?
}

/// Garmin resting HR over the readiness window.
public struct RestingHrCardModel: Codable, Sendable, Equatable {
    /// "normal", "elevated" or "insufficient_data".
    public let flag: String
    /// Calendar days on the chart.
    public let days: Int
    /// Days with a reading.
    public let readings: Int
    public let baseline: Double?
    public let baselineText: String?
    public let bandLow: Double?
    public let bandHigh: Double?
    public let latestText: String?
    /// The engine's one-sentence explanation of the flag.
    public let reason: String
    public let points: [RestingHrChartPoint]
    public let xLabels: [String]
    public let yTicks: [ChartTick]
}

public struct IntensityWeek: Codable, Sendable, Equatable {
    public let weekStart: String
    public let easyPct: Double
    public let moderatePct: Double
    public let hardPct: Double
    public let easyText: String
    public let moderateText: String
    public let hardText: String
}

/// Weekly easy / moderate / hard running time.
public struct IntensityCardModel: Codable, Sendable, Equatable {
    public let weeks: [IntensityWeek]
    public let latestEasy: String
    public let latestModerate: String
    public let latestHard: String
    public let targetPct: Double
    public let targetText: String
    public let labelEvery: Int
    public let yTicks: [ChartTick]
}

public struct CalendarCell: Codable, Sendable, Equatable {
    public let date: String
    /// 0 (rest) to 4.
    public let level: Int
    public let future: Bool
}

public struct CalendarColumn: Codable, Sendable, Equatable {
    public let weekStart: String
    public let days: [CalendarCell]
}

/// A month label above column `weekIndex`; `month` is `YYYY-MM`.
public struct CalendarMonth: Codable, Sendable, Equatable {
    public let weekIndex: Int
    public let month: String
}

/// The training calendar heatmap and streaks.
public struct CalendarCardModel: Codable, Sendable, Equatable {
    public let start: String?
    public let end: String?
    public let weeks: [CalendarColumn]
    public let months: [CalendarMonth]
    public let activeDays: Int
    public let currentDays: Int
    public let longestDays: Int
    public let currentWeeks: Int
    public let longestWeeks: Int
}

/// One zone: `tag` ("Z1", "E"), its name and its range as text; `openEnded` reads "slower than `range`".
public struct ZoneRowModel: Codable, Sendable, Equatable {
    public let zone: Int
    public let tag: String
    public let name: String
    public let range: String
    public let openEnded: Bool
}

public struct ZonesCardModel: Codable, Sendable, Equatable {
    public let hr: [ZoneRowModel]
    public let paceUnit: String
    public let pace: [ZoneRowModel]
}

/// The Fitness screen for one range; a nil card is not shown.
public struct FitnessScreenModel: Codable, Sendable, Equatable {
    public let range: String
    public let ranges: [FitnessRangeOption]
    /// No daily series is stored yet.
    public let noPmc: Bool
    public let pmc: PmcCardModel?
    public let acwr: AcwrCardModel?
    public let restingHr: RestingHrCardModel?
    public let intensity: IntensityCardModel?
    public let calendar: CalendarCardModel?
    public let zones: ZonesCardModel?
    /// VDOT progression and race estimates (IOS-045); nil with no history step and no estimate.
    public let vdot: VdotCardModel?
}

/// The Fitness numbers for one set of stored rows: add the streams of ``zoneRunIds``, then ask for any range.
public struct FitnessSession: Sendable {
    let ref: KotlinRef<StrideEngineKt.FitnessSession>
    /// Runs whose streams the weekly intensity split reads.
    public let zoneRunIds: [Int64]
    /// Whether any activity is stored (an empty PMC then means "still calculating").
    public let hasActivities: Bool

    /// Adds one run's streams.
    public func addStreams(_ streams: ActivityStreams) {
        let of = KotlinDoubleArray.of
        let s = streams
        let k = Bridge.kotlin.activityStreams(
            activityId: s.activityId, timeSec: of(s.timeSec), heartRate: s.heartRate.map(of),
            speedMps: s.speedMps.map(of), distanceM: s.distanceM.map(of), altitudeM: s.altitudeM.map(of),
            cadenceSpm: s.cadenceSpm.map(of))
        Bridge.kotlin.addFitnessStreams(session: ref.value, streams: k)
    }

    /// The screen for `range` (a ``FitnessRangeOption/key``; nil or unknown: three months), paces in miles when
    /// `imperial`.
    public func screen(range: String?, imperial: Bool) throws -> FitnessScreenModel {
        let json = try Bridge.call {
            try Bridge.kotlin.fitnessScreen(session: ref.value, range: range, imperial: imperial)
        }
        do {
            return try JSONDecoder().decode(FitnessScreenModel.self, from: Data(json.utf8))
        } catch {
            throw EngineError(message: "could not read the engine's fitness screen: \(error)")
        }
    }
}

extension StrideEngine {
    /// A Fitness session over the stored rows (core:shared `FitnessSession`); `plan` is the saved plan, whose goal and
    /// checkpoints feed the VDOT card.
    public func fitnessSession(_ request: FitnessRequest, plan: TrainingPlan? = nil) throws -> FitnessSession {
        let json = try Bridge.json(request)
        let k = try Bridge.call { try Bridge.kotlin.fitnessSession(requestJson: json, plan: plan?.ref.value) }
        return FitnessSession(
            ref: KotlinRef(k), zoneRunIds: k.zoneRunIds.map(\.int64Value), hasActivities: k.hasActivities)
    }

    /// `value` with `decimals` decimals, as Android's `Format.number` prints it (chart value descriptions).
    public func formatNumber(_ value: Double, decimals: Int) throws -> String {
        try Bridge.call { try Bridge.kotlin.formatNumber(value: value, decimals: Int32(decimals)) }
    }
}
