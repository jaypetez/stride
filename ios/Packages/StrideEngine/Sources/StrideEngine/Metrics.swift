import Foundation
internal import StrideEngineKt

// The Progress hub (NAV-002): core:shared `MetricTilesSession`, the Kotlin port of packages/core's metric tiles
// (NAV-001). The app loads rows from its database and the engine returns every tile value, status, tone, change,
// sparkline and detail series, plus the status words, empty-state text and filled-in explanations; SwiftUI only lays
// them out. contracts/science-golden's metric-tiles.json pins the engine and metric-tiles-screen.json the hub for the
// demo season.

/// Every metric, in hub order.
public enum MetricId: String, Codable, Sendable, CaseIterable {
    case form, fitness, fatigue, loadRatio, restingHr, hrv, sleep, vdot, racePrediction, trainingPaces, weeklyVolume
    case intensity, streak
}

/// The four Progress groups, in hub order.
public enum MetricGroup: String, Codable, Sendable, CaseIterable {
    case formLoad, body, performance, history
}

/// A metric's unit key; the surface turns it into words (and km into miles).
public enum MetricUnit: String, Codable, Sendable {
    case tssPerDay, ratio, bpm, ms, hours, vdot, seconds, secPerKm, km, percent, weeks
}

/// One point a day, or one per 7-day step back from the hub's day.
public enum MetricCadence: String, Codable, Sendable {
    case daily, weekly
}

/// Which way is better, for the change arrow's colour.
public enum MetricBetter: String, Codable, Sendable {
    case higher, lower
}

/// The detail page's range switch.
public enum MetricRange: String, Codable, Sendable, CaseIterable {
    case fourWeeks = "4w"
    case threeMonths = "3m"
    case oneYear = "1y"
    case all
}

/// The colour a status is drawn in (docs/design/progress.md, Tones).
public enum MetricTone: String, Codable, Sendable {
    case neutral, accent, accent2, warn, danger
}

/// Why a tile has no value.
public enum MetricEmptyReason: String, Codable, Sendable {
    case noActivities, noRecentActivities, noReadings, noRecentReadings, noVdot, noPrediction
}

/// Which way a change went.
public enum MetricDirection: String, Codable, Sendable {
    case up, down, flat
}

/// One catalogue entry.
public struct MetricDefinition: Codable, Sendable, Equatable {
    public let id: MetricId
    public let group: MetricGroup
    public let unit: MetricUnit
    /// Decimals the value and change are rounded to.
    public let decimals: Int
    /// The tile's change compares with this many days earlier.
    public let changeDays: Int
    public let cadence: MetricCadence
    /// nil: neither way is better.
    public let better: MetricBetter?
    /// Every status key the metric can return, in a fixed order.
    public let statusKeys: [String]
    /// Anchor of the Methods page section; nil hides the link.
    public let methodsAnchor: String?
    public let related: [MetricId]
}

/// One chart point; `value` is nil on a day (or window) without data.
public struct MetricSeriesPoint: Codable, Sendable, Equatable {
    public let date: String
    public let value: Double?
}

/// The tile's change against `days` earlier. A pace's `from` and `to` keep decimals: ``StrideEngine/paceChange(_:units:)``
/// has it as it is shown.
public struct MetricChange: Codable, Sendable, Equatable {
    public let days: Int
    public let from: Double
    public let to: Double
    public let delta: Double
    public let direction: MetricDirection
}

/// One Progress tile. With `emptyReason` set, value, status and change are nil.
public struct MetricTile: Codable, Sendable, Equatable {
    public let id: MetricId
    public let group: MetricGroup
    public let unit: MetricUnit
    public let value: Double?
    /// One of the catalogue's `statusKeys`; nil without a status.
    public let statusKey: String?
    public let tone: MetricTone
    public let change: MetricChange?
    public let cadence: MetricCadence
    /// 28 daily or 8 weekly points ending on the hub's day, oldest first.
    public let sparkline: [MetricSeriesPoint]
    public let emptyReason: MetricEmptyReason?
}

/// The hub: every metric's tile, in catalogue order.
public struct MetricTiles: Codable, Sendable, Equatable {
    public let asOf: String
    public let tiles: [MetricTile]
}

/// One metric's detail page.
public struct MetricDetail: Codable, Sendable, Equatable {
    public let id: MetricId
    public let range: MetricRange
    public let asOf: String
    public let cadence: MetricCadence
    /// First day of the series; nil when the metric has no data.
    public let from: String?
    public let series: [MetricSeriesPoint]
    /// The tile, exactly as on the hub.
    public let headline: MetricTile
    /// `<id>.<statusKey>`; nil when empty or without a status.
    public let explanationKey: String?
    /// The numbers the explanation reads (``MetricTilesSession/explanation(of:units:)`` fills them in).
    public let explanationValues: [String: Double]
    /// "How Stride works it out": the metric's method template (``MetricTilesSession/method(of:)`` fills it in).
    public let methodKey: MetricId
    /// The numbers the method reads: engine constants, the same for everyone.
    public let methodValues: [String: Double]
    /// The Methods page section (`daniels.md#<anchor>`); set for every metric.
    public let methodsAnchor: String?
    public let related: [MetricId]
}

/// What the Progress hub reads from the database: the rows a sync stores.
public struct MetricTilesRequest: Encodable, Sendable {
    /// Every stored activity.
    public var activities: [RecordedActivity]
    public var profile: RunnerProfile
    /// The stored daily series (its `load` is each day's TSS).
    public var dailyLoads: [StoredDailyLoad]
    /// The stored daily wellness rows (resting HR, HRV, sleep).
    public var wellness: [DailyWellness]
    /// YYYY-MM-DD in the phone's zone: the hub's day.
    public var today: String
    /// The phone's zone (IANA or offset).
    public var zone: String
    /// The stored `race_result` rows.
    public var raceResults: [StoredRaceResult]
    /// The user's race verdicts.
    public var raceOverrides: [RaceVerdict]
    /// Each run's stored intensity split (`activity_metrics` easy / moderate / hard seconds, NAV-005): with these the
    /// hub reads no streams; only runs without one are left in ``MetricTilesSession/streamIds``.
    public var intensity: [ActivityIntensity]
    /// The weekly-volume tile counts runs only, as the week review and the plan do (#1182); false keeps every sport's
    /// distance.
    public var runsOnlyVolume: Bool
    /// The time trials and race conditions the runner typed in.
    public var vdotInputs: VdotUserInputs

    public init(
        activities: [RecordedActivity], profile: RunnerProfile, dailyLoads: [StoredDailyLoad],
        wellness: [DailyWellness], today: String, zone: String, raceResults: [StoredRaceResult] = [],
        raceOverrides: [RaceVerdict] = [], intensity: [ActivityIntensity] = [], runsOnlyVolume: Bool = false,
        vdotInputs: VdotUserInputs = VdotUserInputs()
    ) {
        self.activities = activities
        self.profile = profile
        self.dailyLoads = dailyLoads
        self.wellness = wellness
        self.today = today
        self.zone = zone
        self.raceResults = raceResults
        self.raceOverrides = raceOverrides
        self.intensity = intensity
        self.runsOnlyVolume = runsOnlyVolume
        self.vdotInputs = vdotInputs
    }
}

/// One run's stored intensity split: the `activity_metrics` easy / moderate / hard seconds (NAV-005).
public struct ActivityIntensity: Encodable, Sendable, Equatable {
    public var activityId: Int64
    public var easySec: Double
    public var moderateSec: Double
    public var hardSec: Double

    public init(activityId: Int64, easySec: Double, moderateSec: Double, hardSec: Double) {
        self.activityId = activityId
        self.easySec = easySec
        self.moderateSec = moderateSec
        self.hardSec = hardSec
    }
}

/// The hub over one set of stored rows: add the streams of ``streamIds`` (only runs without a stored intensity split;
/// none after a sync), then read ``tiles()`` and any detail.
public struct MetricTilesSession: Sendable {
    let ref: KotlinRef<StrideEngineKt.MetricTilesSession>
    /// Activities with streams but no stored intensity split, whose streams the split still reads.
    public let streamIds: [Int64]

    /// Adds one activity's streams.
    public func addStreams(_ streams: ActivityStreams) {
        let of = KotlinDoubleArray.of
        let s = streams
        let k = Bridge.kotlin.activityStreams(
            activityId: s.activityId, timeSec: of(s.timeSec), heartRate: s.heartRate.map(of),
            speedMps: s.speedMps.map(of), distanceM: s.distanceM.map(of), altitudeM: s.altitudeM.map(of),
            cadenceSpm: s.cadenceSpm.map(of))
        MetricsBridge.shared.addStreams(session: ref.value, streams: k)
    }

    /// Every tile as of the request's day.
    public func tiles() throws -> MetricTiles {
        let json = try Bridge.call { try MetricsBridge.shared.tiles(session: ref.value) }
        return try MetricsJSON.decode(MetricTiles.self, json, "metric tiles")
    }

    /// One metric's detail page over `range`.
    public func detail(_ id: MetricId, range: MetricRange) throws -> MetricDetail {
        let json = try Bridge.call {
            try MetricsBridge.shared.detail(session: ref.value, id: id.rawValue, range: range.rawValue)
        }
        return try MetricsJSON.decode(MetricDetail.self, json, "metric detail")
    }

    /// The coach's FACTS JSON for metric `id`'s page over `range` (core:shared `buildMetricFacts`, NAV-033): the page's
    /// own numbers, distances and paces in `units`. Pass it to ``StrideEngine/coachFactLines(factsJson:)`` and the
    /// coach's prompt as any other FACTS.
    public func coachFacts(_ id: MetricId, range: MetricRange, units: Units) throws -> String {
        try Bridge.call {
            try MetricsBridge.shared.coachFacts(
                session: ref.value, id: id.rawValue, range: range.rawValue, imperial: units == .imperial)
        }
    }

    /// The detail's explanation with its numbers filled in, distances and paces in `units`; nil when the detail
    /// has none.
    public func explanation(of detail: MetricDetail, units: Units) throws -> String? {
        guard let key = detail.explanationKey else { return nil }
        let values = try Bridge.json(detail.explanationValues)
        return try Bridge.call {
            try MetricsBridge.shared.explanation(
                explanationKey: key, valuesJson: values, imperial: units == .imperial)
        }
    }

    /// The detail's "How Stride works it out" sentence with its numbers filled in (NAV-004).
    public func method(of detail: MetricDetail) throws -> String? {
        let values = try Bridge.json(detail.methodValues)
        return try Bridge.call {
            try MetricsBridge.shared.methodText(methodKey: detail.methodKey.rawValue, valuesJson: values)
        }
    }
}

enum MetricsJSON {
    static func decode<T: Decodable>(_ type: T.Type, _ json: String, _ what: String) throws -> T {
        do {
            return try JSONDecoder().decode(T.self, from: Data(json.utf8))
        } catch {
            throw EngineError(message: "could not read the engine's \(what): \(error)")
        }
    }
}

extension StrideEngine {
    /// The Progress hub over the stored rows (core:shared `MetricTilesSession`); `plan` is the saved plan, whose goal
    /// sets the race prediction's distance and whose checkpoints feed the VDOT history.
    public func metricTilesSession(_ request: MetricTilesRequest, plan: TrainingPlan? = nil) throws
        -> MetricTilesSession
    {
        let json = try Bridge.json(request)
        let k = try Bridge.call {
            try MetricsBridge.shared.metricTilesSession(requestJson: json, plan: plan?.ref.value)
        }
        return MetricTilesSession(ref: KotlinRef(k), streamIds: k.streamIds.map(\.int64Value))
    }

    /// The metric catalogue, in hub order.
    public func metricCatalogue() throws -> [MetricDefinition] {
        let json = try Bridge.call { try MetricsBridge.shared.catalogue() }
        return try MetricsJSON.decode([MetricDefinition].self, json, "metric catalogue")
    }

    /// A pace's change as the runner reads it: both paces in whole seconds per km or mile, as they are printed, and the
    /// difference between those, so that the line agrees with the paces beside it.
    public func paceChange(_ change: MetricChange, units: Units) throws -> MetricChange {
        let json = try Bridge.json(change)
        let shown = try Bridge.call {
            try MetricsBridge.shared.paceChange(changeJson: json, imperial: units == .imperial)
        }
        return try MetricsJSON.decode(MetricChange.self, shown, "pace change")
    }

    /// The tile's status word ("Building", "Too few readings"); nil without a status.
    public func statusWord(of tile: MetricTile) -> String? {
        guard let key = tile.statusKey else { return nil }
        return MetricsBridge.shared.statusWord(id: tile.id.rawValue, statusKey: key)
    }

    /// The empty tile's text ("No readings yet. ..."); nil when the tile has a value.
    public func emptyText(of tile: MetricTile) -> String? {
        guard let reason = tile.emptyReason else { return nil }
        return MetricsBridge.shared.emptyText(reason: reason.rawValue)
    }

    /// A metric value in kilometres (``MetricUnit/km``: weekly volume) as distance text in `units`, "67.3" or
    /// "41.8": the Progress views print it without converting it themselves.
    public func distance(km: Double, units: Units, decimals: Int) -> String {
        distance(km * Self.metresPerKm, units: units, decimals: decimals)
    }

    private static let metresPerKm = 1000.0
}
