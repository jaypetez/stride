internal import StrideEngineKt

// Garmin Personal API bodies to the shared core:model types (IOS-030). The app's Garmin client fetches the bodies
// (platform I/O); the engine decodes them with the same serializers and mappers Android's core:garmin uses, so sync
// and the engine see the same activities and wellness days on both apps.

/// One page of Garmin's activity search, decoded by the engine.
public struct GarminActivityPage: Sendable, Equatable {
    /// The activities that decoded, in page order.
    public let activities: [RecordedActivity]
    /// Items on the page, decoded or not: a page shorter than the page size is the last one.
    public let itemCount: Int
    /// Items skipped as malformed or without a usable start time.
    public let skipped: Int
}

/// The wellness endpoints' bodies merged into one day per date.
public struct GarminWellness: Sendable, Equatable {
    /// One day per calendar date, oldest first.
    public let days: [DailyWellness]
    /// The endpoints ("sleep", "hrv", ...) whose bodies did not decode and were skipped.
    public let skipped: [String]
}

/// The response bodies of Garmin's wellness endpoints, one per date window and endpoint, as fetched. An endpoint that
/// failed is simply absent: wellness is optional enrichment.
public struct GarminWellnessBodies: Sendable, Equatable {
    public var dailies: [String] = []
    public var sleeps: [String] = []
    public var hrv: [String] = []
    public var stress: [String] = []
    public var weights: [String] = []

    public init(
        dailies: [String] = [], sleeps: [String] = [], hrv: [String] = [], stress: [String] = [],
        weights: [String] = []
    ) {
        self.dailies = dailies
        self.sleeps = sleeps
        self.hrv = hrv
        self.stress = stress
        self.weights = weights
    }
}

extension StrideEngine {
    /// One activity search page (a JSON array, `GarminDecoder.activityPage`): malformed items are skipped and
    /// counted, a blank body is an empty page. Throws an ``EngineError`` when the body is not an array.
    public func garminActivityPage(_ body: String) throws -> GarminActivityPage {
        let page = try Bridge.call { try Bridge.kotlin.garminActivityPage(body: body) }
        // The Kotlin types are inferred, never named: app code and this facade stay free of Kotlin type names.
        let activities = page.activities.map { a in
            RecordedActivity(
                id: a.id, name: a.name, sport: a.sport.name, startEpochSec: a.startEpochSec, timeZone: a.timeZone,
                durationSec: a.durationSec, movingTimeSec: a.movingTimeSec.double, distanceM: a.distanceM,
                elevationGainM: a.elevationGainM.double, avgHr: a.avgHr.double, maxHr: a.maxHr.double,
                avgSpeedMps: a.avgSpeedMps.double, maxSpeedMps: a.maxSpeedMps.double,
                avgCadenceSpm: a.avgCadenceSpm.double, calories: a.calories.double, source: a.source.name,
                hasStreams: a.hasStreams, isRaceFlagged: a.isRaceFlagged)
        }
        return GarminActivityPage(activities: activities, itemCount: Int(page.itemCount), skipped: Int(page.skipped))
    }

    /// The activity detail body (`GarminDecoder.activityDetail`) with its IANA zone; nil without a usable start
    /// time. Throws an ``EngineError`` when the body is malformed.
    public func garminActivityDetail(_ body: String) throws -> RecordedActivity? {
        let detail = try Bridge.call { try Bridge.kotlin.garminActivityDetail(body: body) }
        return detail.map { a in
            RecordedActivity(
                id: a.id, name: a.name, sport: a.sport.name, startEpochSec: a.startEpochSec, timeZone: a.timeZone,
                durationSec: a.durationSec, movingTimeSec: a.movingTimeSec.double, distanceM: a.distanceM,
                elevationGainM: a.elevationGainM.double, avgHr: a.avgHr.double, maxHr: a.maxHr.double,
                avgSpeedMps: a.avgSpeedMps.double, maxSpeedMps: a.maxSpeedMps.double,
                avgCadenceSpm: a.avgCadenceSpm.double, calories: a.calories.double, source: a.source.name,
                hasStreams: a.hasStreams, isRaceFlagged: a.isRaceFlagged)
        }
    }

    /// Merges the wellness bodies (`GarminDecoder.wellness`); bodies that do not decode are skipped and named.
    public func garminWellness(_ bodies: GarminWellnessBodies) throws -> GarminWellness {
        let merged = try Bridge.call {
            try Bridge.kotlin.garminWellness(
                dailies: bodies.dailies, sleeps: bodies.sleeps, hrv: bodies.hrv, stress: bodies.stress,
                weights: bodies.weights)
        }
        let days = merged.days.map { w in
            DailyWellness(
                date: w.date, restingHr: w.restingHr.int, hrvLastNightMs: w.hrvLastNightMs.double,
                hrvWeeklyAvgMs: w.hrvWeeklyAvgMs.double, hrvStatus: w.hrvStatus, sleepSec: w.sleepSec.int,
                sleepScore: w.sleepScore.int, stressAvg: w.stressAvg.int, bodyBatteryHigh: w.bodyBatteryHigh.int,
                bodyBatteryLow: w.bodyBatteryLow.int, steps: w.steps.int, weightKg: w.weightKg.double,
                source: w.source.name)
        }
        return GarminWellness(days: days, skipped: merged.skipped)
    }
}
