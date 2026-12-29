import Foundation
import GRDB

/// A row type of the on-device database (IOS-024). Swift properties are
/// camelCase and the columns snake_case, as Room's are on Android.
///
/// Records only carry stored values: metrics and loads are written by the
/// shared engine and read back unchanged, never derived here (ADR 0012).
protocol StoreRecord: Codable, Equatable, Sendable, FetchableRecord, PersistableRecord {}

extension StoreRecord {
    static var databaseColumnDecodingStrategy: DatabaseColumnDecodingStrategy { .convertFromSnakeCase }
    static var databaseColumnEncodingStrategy: DatabaseColumnEncodingStrategy { .convertToSnakeCase }
}

/// A synced run or other activity (`activity`; Android `ActivityEntity`).
struct ActivityRecord: StoreRecord {
    static let databaseTableName = "activity"

    var id: Int64
    var name: String
    var sport: String
    var startEpochSec: Int64
    var localDate: String
    var timeZone: String?
    var durationSec: Double
    var movingTimeSec: Double?
    var distanceM: Double
    var elevationGainM: Double?
    var avgHr: Double?
    var maxHr: Double?
    var avgSpeedMps: Double?
    var maxSpeedMps: Double?
    var avgCadenceSpm: Double?
    var calories: Double?
    var source: String
    var hasStreams: Bool
    var isRaceFlagged: Bool
}

/// One lap of an activity (`lap`; Android `LapEntity`).
struct LapRecord: StoreRecord {
    static let databaseTableName = "lap"

    var activityId: Int64
    var lapIndex: Int
    var startOffsetSec: Double
    var durationSec: Double
    var distanceM: Double
    var avgHr: Double?
    var maxHr: Double?
    var avgSpeedMps: Double?
    var elevationGainM: Double?
    var avgCadenceSpm: Double?
}

/// An activity's sample streams (`stream`; Android `StreamEntity`). Each
/// channel is packed exactly as Android packs it (little-endian float32 per
/// sample, NaN for a gap) and is stored and loaded as opaque bytes.
struct StreamRecord: StoreRecord {
    static let databaseTableName = "stream"

    var activityId: Int64
    var sampleCount: Int
    var timeSec: Data
    var heartRate: Data?
    var speedMps: Data?
    var distanceM: Data?
    var altitudeM: Data?
    var cadenceSpm: Data?
}

/// An activity's simplified GPS route (`activity_route`; Android `RouteEntity`,
/// MAP-010). One row per activity with GPS; a run without GPS has none. The
/// polyline is the engine's encoding and the two channels are packed as the
/// stream channels are (``StreamCodec``), so a row means the same on both apps.
struct RouteRecord: StoreRecord {
    static let databaseTableName = "activity_route"

    var activityId: Int64
    var polyline: String
    var pointCount: Int
    var timeSec: Data?
    var distanceM: Data?
}

/// One day's wellness readings (`daily_wellness`; Android `DailyWellnessEntity`).
struct DailyWellnessRecord: StoreRecord {
    static let databaseTableName = "daily_wellness"

    var date: String
    var restingHr: Int?
    var hrvLastNightMs: Double?
    var hrvWeeklyAvgMs: Double?
    var hrvStatus: String?
    var sleepSec: Int?
    var sleepScore: Int?
    var stressAvg: Int?
    var bodyBatteryHigh: Int?
    var bodyBatteryLow: Int?
    var steps: Int?
    var weightKg: Double?
    var source: String
    /// Android's note of which readings came from Health Connect: always nil on iOS.
    var healthConnectFields: String?
}

/// The engine's per-activity metrics (`activity_metrics`; Android `ActivityMetricsEntity`).
struct ActivityMetricsRecord: StoreRecord {
    static let databaseTableName = "activity_metrics"

    var activityId: Int64
    var load: Double
    var loadMethod: String
    var ngpMps: Double?
    var intensityFactor: Double?
    var trimp: Double?
    var hrZoneSeconds: String?
    var efficiencyFactor: Double?
    var decouplingPct: Double?
    var vdot: Double?
    var engineVersion: Int
    var anchorsHash: String
    /// Easy / moderate / hard seconds (NAV-005): the Progress hub's intensity split reads these, not streams.
    var easySec: Double?
    var moderateSec: Double?
    var hardSec: Double?
}

/// The engine's daily load row (`daily_load`; Android `DailyLoadEntity`).
struct DailyLoadRecord: StoreRecord {
    static let databaseTableName = "daily_load"

    var date: String
    var load: Double
    var ctl: Double
    var atl: Double
    var tsb: Double
    var acuteLoad: Double?
    var chronicLoad: Double?
    var acwr: Double?
}

/// The Garmin backfill cursor (`sync_state`; Android `SyncStateEntity`).
struct SyncStateRecord: StoreRecord {
    static let databaseTableName = "sync_state"

    var id: Int64
    var backfillTargetDate: String?
    var backfillCursorDate: String?
    var backfillComplete: Bool
    /// When a sync last fetched every day up to its today: saved after the incremental step and again at the end,
    /// so the next sync reaches back to it even when this one failed later (#930).
    var lastSuccessEpochSec: Int64?
}

/// The engine's race verdict for an activity (`race_result`; Android `RaceResultEntity`).
struct RaceResultRecord: StoreRecord {
    static let databaseTableName = "race_result"

    var activityId: Int64
    var date: String
    var startDate: String
    var startEpochSec: Int64
    var name: String
    var sport: String
    var distanceM: Double
    var movingTimeSec: Double
    var elapsedTimeSec: Double
    var vdot: Double
    var score: Double
    var isRace: Bool
    var reasons: String
    var detectedAt: String
}

/// The user's race confirm or reject (`race_override`; Android `RaceOverrideEntity`).
struct RaceOverrideRecord: StoreRecord {
    static let databaseTableName = "race_override"

    var activityId: Int64
    var verdict: String
    var setAt: String
}

/// A best effort at a standard distance (`best_effort`; Android `BestEffortEntity`).
struct BestEffortRecord: StoreRecord {
    static let databaseTableName = "best_effort"

    var activityId: Int64
    var distance: String
    var meters: Double
    var timeSec: Double
    var activityName: String
    var date: String
    var startDate: String
    var startOffsetSec: Double?
}

/// A plan session matched to a run (`plan_progress`; Android `PlanProgressEntity`).
struct PlanProgressRecord: StoreRecord {
    static let databaseTableName = "plan_progress"

    var planId: String
    var sessionKey: String
    var date: String
    var sessionIndex: Int
    var status: String
    var activityId: String?
    var actualDistanceM: Double?
    var actualDurationSec: Double?
    var actualPaceSecPerKm: Double?
    var matchedAt: String?
    var overridden: Bool
}

/// The user's override of a session's progress (`plan_progress_override`;
/// Android `PlanProgressOverrideEntity`).
struct PlanProgressOverrideRecord: StoreRecord {
    static let databaseTableName = "plan_progress_override"

    var planId: String
    var sessionKey: String
    var action: String
    var setAt: String
}

/// The saved plan (`saved_plan`, iOS only; Android keeps it in `PlanRepository`'s
/// DataStore). `planJson` is the engine's JSON, stored and loaded unchanged.
struct SavedPlanRecord: StoreRecord {
    static let databaseTableName = "saved_plan"

    var slot: Slot
    var planId: String
    var planJson: String
    /// The adaptation state stored with this revision (IOS-047), the engine's JSON; nil for a plan saved before it.
    var stateJson: String?

    /// The current revision, the one kept for a single undo, and a deleted plan's copies (`DeletedPlanStore`).
    enum Slot: String, Codable, Sendable, DatabaseValueConvertible {
        case current
        case previous
        case deleted
        case deletedPrevious = "deleted_previous"
        case deletedProgress = "deleted_progress"
    }
}
