import Foundation
internal import StrideEngineKt

// You (IOS-050): the data export, from core:shared `DataExport`. The export is the document Android's `DataExporter`
// writes, built by the same Kotlin, so both apps' exports validate against one schema. The profile form's rules are
// onboarding's (`Onboarding.swift`, core:shared `ProfileRules`).

/// A runner's race goal in the profile (Android's `core:model` `RaceGoal`).
public struct ProfileRaceGoal: Codable, Sendable, Equatable {
    public var distanceM: Double
    /// `yyyy-MM-dd`.
    public var date: String
    public var targetTimeSec: Double?

    public init(distanceM: Double, date: String, targetTimeSec: Double? = nil) {
        self.distanceM = distanceM
        self.date = date
        self.targetTimeSec = targetTimeSec
    }
}

/// An `activity_metrics` row as stored, for the export.
public struct StoredActivityMetrics: Codable, Sendable, Equatable {
    public var activityId: Int64
    public var load: Double
    /// "rtss", "trimp" or "duration".
    public var loadMethod: String
    public var ngpMps: Double?
    public var intensityFactor: Double?
    public var trimp: Double?
    /// Seconds per HR zone, comma separated, as stored.
    public var hrZoneSeconds: String?
    public var efficiencyFactor: Double?
    public var decouplingPct: Double?
    public var vdot: Double?

    public init(
        activityId: Int64, load: Double, loadMethod: String, ngpMps: Double? = nil, intensityFactor: Double? = nil,
        trimp: Double? = nil, hrZoneSeconds: String? = nil, efficiencyFactor: Double? = nil,
        decouplingPct: Double? = nil, vdot: Double? = nil
    ) {
        self.activityId = activityId
        self.load = load
        self.loadMethod = loadMethod
        self.ngpMps = ngpMps
        self.intensityFactor = intensityFactor
        self.trimp = trimp
        self.hrZoneSeconds = hrZoneSeconds
        self.efficiencyFactor = efficiencyFactor
        self.decouplingPct = decouplingPct
        self.vdot = vdot
    }
}

/// Everything an export holds, read from the open database and the preferences. Secrets are never part of it.
public struct DataExportRequest: Encodable, Sendable {
    /// ISO-8601.
    public var exportedAt: String
    /// Whether the open database is the demo season.
    public var demo: Bool
    public var profile: RunnerProfile
    /// Oldest first.
    public var activities: [RecordedActivity]
    public var metrics: [StoredActivityMetrics]
    public var laps: [Lap]
    public var wellness: [DailyWellness]
    public var dailyLoads: [StoredDailyLoad]
    public var raceOverrides: [StoredRaceVerdict]
    /// What the runner entered by hand, and the saved plan; nil for none.
    public var entered: ExportRows?

    public init(
        exportedAt: String, demo: Bool, profile: RunnerProfile, activities: [RecordedActivity] = [],
        metrics: [StoredActivityMetrics] = [], laps: [Lap] = [], wellness: [DailyWellness] = [],
        dailyLoads: [StoredDailyLoad] = [], raceOverrides: [StoredRaceVerdict] = [],
        entered: ExportRows? = nil
    ) {
        self.exportedAt = exportedAt
        self.demo = demo
        self.profile = profile
        self.activities = activities
        self.metrics = metrics
        self.laps = laps
        self.wellness = wellness
        self.dailyLoads = dailyLoads
        self.raceOverrides = raceOverrides
        self.entered = entered
    }
}

/// The rows a runner filled by hand and the saved plan, as the database holds them (core:shared `EnteredRows`): any
/// value that encodes to that class's names, so the app hands over its own records. The engine reads them and leaves
/// out what must stay on the phone.
public struct ExportRows: Encodable, Sendable {
    private let write: @Sendable (any Encoder) throws -> Void

    public init(_ rows: some Encodable & Sendable) {
        write = { encoder in try rows.encode(to: encoder) }
    }

    public func encode(to encoder: any Encoder) throws {
        try write(encoder)
    }
}

/// What a written export holds, read back with the export's strict schema.
public struct DataExportSummary: Sendable, Equatable {
    /// "stride-export".
    public let format: String
    public let version: Int
    public let demo: Bool
    public let activityCount: Int
    public let lapCount: Int
    public let wellnessCount: Int
    public let dailyLoadCount: Int
    public let raceOverrideCount: Int
}

extension StrideEngine {
    /// The export's JSON, pretty-printed (`DataExport.build` + `encode`, Android's `DataExporter` document).
    public func dataExport(_ request: DataExportRequest) throws -> String {
        let json = try Bridge.json(request)
        return try Bridge.call { try Bridge.kotlin.dataExportJson(requestJson: json) }
    }

    /// Reads an export back with the strict schema (`DataExport.summarize`); throws when it is not a Stride export.
    public func readDataExport(_ json: String) throws -> DataExportSummary {
        let k = try Bridge.call { try Bridge.kotlin.readDataExport(json: json) }
        return DataExportSummary(
            format: k.format, version: Int(k.version), demo: k.demo, activityCount: Int(k.activityCount),
            lapCount: Int(k.lapCount), wellnessCount: Int(k.wellnessCount), dailyLoadCount: Int(k.dailyLoadCount),
            raceOverrideCount: Int(k.raceOverrideCount))
    }
}
