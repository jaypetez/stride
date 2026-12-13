internal import StrideEngineKt

// FIT files to laps and streams (IOS-031). The app reads the messages with Garmin's FIT Swift SDK (platform I/O,
// ios/Stride/Garmin/Fit); the engine turns them into laps and streams with core:shared's FitActivityMapper, the
// mapper Android's core:garmin runs on the FIT Java SDK's messages. contracts/fit-golden pins both.

/// One FIT `record` message's fields as the FIT SDK decodes them (the engine's `FitRecordFields`): raw values,
/// already scaled by the SDK, nothing derived. A field the record does not carry is nil.
public struct FitDecodedRecord: Codable, Sendable, Equatable {
    /// Seconds since the FIT epoch (1989-12-31T00:00:00Z).
    public var timestamp: Int64?
    public var heartRate: Double?
    public var speed: Double?
    public var enhancedSpeed: Double?
    public var distance: Double?
    public var altitude: Double?
    public var enhancedAltitude: Double?
    /// Strides (one foot) per minute for a run.
    public var cadence: Double?
    public var fractionalCadence: Double?
    /// Semicircles.
    public var positionLat: Int32?
    public var positionLong: Int32?

    public init(
        timestamp: Int64? = nil, heartRate: Double? = nil, speed: Double? = nil, enhancedSpeed: Double? = nil,
        distance: Double? = nil, altitude: Double? = nil, enhancedAltitude: Double? = nil, cadence: Double? = nil,
        fractionalCadence: Double? = nil, positionLat: Int32? = nil, positionLong: Int32? = nil
    ) {
        self.timestamp = timestamp
        self.heartRate = heartRate
        self.speed = speed
        self.enhancedSpeed = enhancedSpeed
        self.distance = distance
        self.altitude = altitude
        self.enhancedAltitude = enhancedAltitude
        self.cadence = cadence
        self.fractionalCadence = fractionalCadence
        self.positionLat = positionLat
        self.positionLong = positionLong
    }
}

/// One FIT `lap` message's fields (the engine's `FitLapFields`), as ``FitDecodedRecord``.
public struct FitDecodedLap: Codable, Sendable, Equatable {
    /// Seconds since the FIT epoch.
    public var startTime: Int64?
    public var totalTimerTime: Double?
    public var totalElapsedTime: Double?
    public var totalDistance: Double?
    public var avgHeartRate: Double?
    public var maxHeartRate: Double?
    public var avgSpeed: Double?
    public var enhancedAvgSpeed: Double?
    public var totalAscent: Double?
    public var avgRunningCadence: Double?
    public var avgCadence: Double?

    public init(
        startTime: Int64? = nil, totalTimerTime: Double? = nil, totalElapsedTime: Double? = nil,
        totalDistance: Double? = nil, avgHeartRate: Double? = nil, maxHeartRate: Double? = nil, avgSpeed: Double? = nil,
        enhancedAvgSpeed: Double? = nil, totalAscent: Double? = nil, avgRunningCadence: Double? = nil,
        avgCadence: Double? = nil
    ) {
        self.startTime = startTime
        self.totalTimerTime = totalTimerTime
        self.totalElapsedTime = totalElapsedTime
        self.totalDistance = totalDistance
        self.avgHeartRate = avgHeartRate
        self.maxHeartRate = maxHeartRate
        self.avgSpeed = avgSpeed
        self.enhancedAvgSpeed = enhancedAvgSpeed
        self.totalAscent = totalAscent
        self.avgRunningCadence = avgRunningCadence
        self.avgCadence = avgCadence
    }
}

/// The messages of one FIT file Stride reads, in file order (the engine's `FitMessages`).
public struct FitDecodedFile: Codable, Sendable, Equatable {
    public var records: [FitDecodedRecord]
    public var laps: [FitDecodedLap]
    /// The first `session` message's `sport` as its FIT enum value (1 = running); nil without one.
    public var sport: Int?

    public init(records: [FitDecodedRecord] = [], laps: [FitDecodedLap] = [], sport: Int? = nil) {
        self.records = records
        self.laps = laps
        self.sport = sport
    }
}

/// GPS fixes in degrees, one per record of the streams; NaN where a record has no fix.
public struct FitPositions: Sendable, Equatable {
    public let latDeg: [Double]
    public let lngDeg: [Double]
}

/// A decoded FIT activity: laps and per-sample streams, all SI units (Android's `FitActivity`).
public struct FitActivity: Sendable, Equatable {
    /// The first timestamped record's time, Unix seconds; nil when it is the FIT epoch itself.
    public let startEpochSec: Int64?
    public let laps: [Lap]
    public let streams: ActivityStreams
    /// The session's FIT `sport` value (1 = running), when the file has one.
    public let sport: Int?
    /// Nil when no record has a fix (a treadmill or indoor run).
    public let positions: FitPositions?
    /// The route to store (MAP-020, Android's `FitRoutes`): nil when the file has no usable GPS, so no route is kept.
    public let route: ActivityRoute?
}

extension StrideEngine {
    /// The laps, streams and route of one FIT file's decoded messages (`FitActivityMapper.map`, then `FitRoutes.from`
    /// for the route); nil when no record has a timestamp. `fallbackIsRun` is the Garmin summary's sport, used for
    /// cadence when the file has no session sport.
    public func fitActivity(_ file: FitDecodedFile, activityId: Int64, fallbackIsRun: Bool = false) throws
        -> FitActivity?
    {
        let json = try Bridge.json(file)
        let mapped = try Bridge.call {
            try Bridge.kotlin.fitActivity(messagesJson: json, activityId: activityId, fallbackIsRun: fallbackIsRun)
        }
        // The Kotlin types are inferred, never named.
        return try mapped.map { a in
            let s = a.streams
            let route = try Bridge.call { try Bridge.kotlin.fitRoute(activity: a) }
            return FitActivity(
                startEpochSec: a.startEpochSec?.int64Value,
                laps: a.laps.map { l in
                    Lap(
                        activityId: l.activityId, index: Int(l.index), startOffsetSec: l.startOffsetSec,
                        durationSec: l.durationSec, distanceM: l.distanceM, avgHr: l.avgHr.double,
                        maxHr: l.maxHr.double, avgSpeedMps: l.avgSpeedMps.double,
                        elevationGainM: l.elevationGainM.double, avgCadenceSpm: l.avgCadenceSpm.double)
                },
                streams: ActivityStreams(
                    activityId: s.activityId, timeSec: s.timeSec.doubles, heartRate: s.heartRate?.doubles,
                    speedMps: s.speedMps?.doubles, distanceM: s.distanceM?.doubles, altitudeM: s.altitudeM?.doubles,
                    cadenceSpm: s.cadenceSpm?.doubles),
                sport: a.sport.int,
                positions: a.positions.map { p in FitPositions(latDeg: p.latDeg.doubles, lngDeg: p.lngDeg.doubles) },
                route: route.map { r in
                    ActivityRoute(
                        activityId: r.activityId, polyline: r.polyline, pointCount: Int(r.size),
                        timeSec: r.timeSec?.doubles, distanceM: r.distanceM?.doubles)
                })
        }
    }
}

/// A FIT file imported by hand (IOS-034): the activity summary to store, and the file's laps, streams and route.
public struct FitImportedRun: Sendable, Equatable {
    /// Source "FIT_IMPORT", with a negative id from the start time, the same for every import of one file.
    public let activity: RecordedActivity
    public let fit: FitActivity
}

extension StrideEngine {
    /// What a FIT file the runner imports is stored as (`FitImport.read`): the summary from its laps and streams, and
    /// its laps, streams and route under the import's id. Nil when no record has a usable timestamp.
    public func fitImport(_ file: FitDecodedFile) throws -> FitImportedRun? {
        let json = try Bridge.json(file)
        let imported = try Bridge.call { try Bridge.kotlin.fitImportSummary(messagesJson: json) }
        guard let summary = imported else { return nil }
        let activity = RecordedActivity(
            id: summary.id, name: summary.name, sport: summary.sport.name, startEpochSec: summary.startEpochSec,
            timeZone: summary.timeZone, durationSec: summary.durationSec, movingTimeSec: summary.movingTimeSec.double,
            distanceM: summary.distanceM, elevationGainM: summary.elevationGainM.double, avgHr: summary.avgHr.double,
            maxHr: summary.maxHr.double, avgSpeedMps: summary.avgSpeedMps.double,
            maxSpeedMps: summary.maxSpeedMps.double, avgCadenceSpm: summary.avgCadenceSpm.double,
            calories: summary.calories.double, source: summary.source.name, hasStreams: summary.hasStreams,
            isRaceFlagged: summary.isRaceFlagged)
        // The same mapping, under the import's id (`FitImport.FALLBACK_IS_RUN`: a file without a session is a run).
        guard let fit = try fitActivity(file, activityId: activity.id, fallbackIsRun: true) else { return nil }
        return FitImportedRun(activity: activity, fit: fit)
    }

    /// The id of the stored activity an import of `candidate` would duplicate (`FitImport.duplicateOf`): the same file
    /// imported before, or the same run from Garmin (start within two minutes, distance within 5 % or 100 m). Nil when
    /// the run is new.
    public func fitImportDuplicate(of candidate: RecordedActivity, among stored: [RecordedActivity]) throws -> Int64? {
        let candidateJson = try Bridge.json(candidate)
        let storedJson = try Bridge.json(stored)
        let id = try Bridge.call {
            try Bridge.kotlin.fitImportDuplicate(candidateJson: candidateJson, storedJson: storedJson)
        }
        return id?.int64Value
    }

    /// Ids of `stored` imports that the synced `incoming` activities replace (`FitImport.importsReplacedBy`): the
    /// Garmin copy of a run wins over its imported file.
    public func fitImportsReplaced(by incoming: [RecordedActivity], stored: [RecordedActivity]) throws -> [Int64] {
        let incomingJson = try Bridge.json(incoming)
        let storedJson = try Bridge.json(stored)
        let ids = try Bridge.call {
            try Bridge.kotlin.fitImportsReplaced(incomingJson: incomingJson, storedJson: storedJson)
        }
        return ids.map(\.int64Value)
    }
}
