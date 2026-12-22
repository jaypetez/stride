internal import StrideEngineKt

// Apple Health (IOS-090). The app reads HealthKit (platform I/O, ios/Stride/Health) and copies its values into these
// inputs; the engine turns a workout into the activity, streams and route to store with core:shared's
// AppleHealthImport, the Health Connect import's rules (Android, INTEG-015) plus the workout route, and decides when
// two records are the same run.

/// Metres covered between two times (Unix milliseconds), as HealthKit's distance samples give them.
public struct HealthIntervalInput: Codable, Sendable, Equatable {
    public var startMs: Int64
    public var endMs: Int64
    public var metres: Double

    public init(startMs: Int64, endMs: Int64, metres: Double) {
        self.startMs = startMs
        self.endMs = endMs
        self.metres = metres
    }
}

/// One heart-rate sample in beats per minute; `sourceId` is the app that wrote it, nil when it is the workout's.
public struct HealthSampleInput: Codable, Sendable, Equatable {
    public var timeMs: Int64
    public var value: Double
    public var sourceId: String?

    public init(timeMs: Int64, value: Double, sourceId: String? = nil) {
        self.timeMs = timeMs
        self.value = value
        self.sourceId = sourceId
    }
}

/// One GPS fix of a workout route in degrees; `speedMps` is nil when the fix has no valid speed.
public struct HealthLocationInput: Codable, Sendable, Equatable {
    public var timeMs: Int64
    public var latDeg: Double
    public var lngDeg: Double
    public var speedMps: Double?

    public init(timeMs: Int64, latDeg: Double, lngDeg: Double, speedMps: Double? = nil) {
        self.timeMs = timeMs
        self.latDeg = latDeg
        self.lngDeg = lngDeg
        self.speedMps = speedMps
    }
}

/// One running workout as HealthKit returns it, with the samples read for it (the engine's `AppleHealthWorkout`).
/// HealthKit's values unchanged; nothing derived.
public struct HealthWorkoutInput: Codable, Sendable, Equatable {
    /// The workout's HealthKit UUID.
    public var uuid: String
    /// The bundle id of the app or watch that wrote it.
    public var sourceId: String
    public var startMs: Int64
    public var endMs: Int64
    /// The zone it was recorded in (`HKMetadataKeyTimeZone`), or nil.
    public var timeZone: String?
    /// `HKMetadataKeyIndoorWorkout`.
    public var indoor: Bool
    /// `HKWorkout.duration` in milliseconds: the active time, without pauses.
    public var durationMs: Int64?
    /// The workout's own total distance, used when it has no distance samples.
    public var totalDistanceM: Double?
    public var distances: [HealthIntervalInput]
    public var heartRate: [HealthSampleInput]
    /// The route's fixes, oldest first; empty without a route.
    public var route: [HealthLocationInput]

    public init(
        uuid: String, sourceId: String, startMs: Int64, endMs: Int64, timeZone: String? = nil, indoor: Bool = false,
        durationMs: Int64? = nil, totalDistanceM: Double? = nil, distances: [HealthIntervalInput] = [],
        heartRate: [HealthSampleInput] = [], route: [HealthLocationInput] = []
    ) {
        self.uuid = uuid
        self.sourceId = sourceId
        self.startMs = startMs
        self.endMs = endMs
        self.timeZone = timeZone
        self.indoor = indoor
        self.durationMs = durationMs
        self.totalDistanceM = totalDistanceM
        self.distances = distances
        self.heartRate = heartRate
        self.route = route
    }
}

/// One resting heart-rate reading (beats per minute) on its local `yyyy-MM-dd` date.
public struct HealthReadingInput: Codable, Sendable, Equatable {
    public var date: String
    public var timeMs: Int64
    public var value: Double
    public var sourceId: String

    public init(date: String, timeMs: Int64, value: Double, sourceId: String = "") {
        self.date = date
        self.timeMs = timeMs
        self.value = value
        self.sourceId = sourceId
    }
}

/// A workout as Stride stores it: source "APPLE_HEALTH", with its streams and route when it has them.
public struct HealthImportedRun: Sendable, Equatable {
    public let activity: RecordedActivity
    public let streams: ActivityStreams?
    public let route: ActivityRoute?
}

/// Whether a workout is stored: left out because `keptId` is the same run with as much data, or stored in place of
/// `replacedIds`, poorer health copies of it.
public struct HealthRunDecision: Sendable, Equatable {
    public let keptId: Int64?
    public let replacedIds: [Int64]

    public init(keptId: Int64?, replacedIds: [Int64]) {
        self.keptId = keptId
        self.replacedIds = replacedIds
    }
}

/// One day's resting heart rate from Apple Health.
public struct HealthRestingHr: Sendable, Equatable {
    public let date: String
    public let restingHr: Int

    public init(date: String, restingHr: Int) {
        self.date = date
        self.restingHr = restingHr
    }
}

extension StrideEngine {
    /// The id a HealthKit workout is stored under, known before its samples are read (`AppleHealthImport.activityId`).
    public func healthActivityId(uuid: String) throws -> Int64 {
        try Bridge.call { try Bridge.kotlin.healthActivityId(uuid: uuid) }
    }

    /// What a HealthKit workout is stored as (`AppleHealthImport.read`).
    public func healthRun(_ workout: HealthWorkoutInput) throws -> HealthImportedRun {
        let json = try Bridge.json(workout)
        let run = try Bridge.call { try Bridge.kotlin.appleHealthRun(workoutJson: json) }
        // The Kotlin types are inferred, never named.
        let a = run.activity
        let activity = RecordedActivity(
            id: a.id, name: a.name, sport: a.sport.name, startEpochSec: a.startEpochSec, timeZone: a.timeZone,
            durationSec: a.durationSec, movingTimeSec: a.movingTimeSec.double, distanceM: a.distanceM,
            elevationGainM: a.elevationGainM.double, avgHr: a.avgHr.double, maxHr: a.maxHr.double,
            avgSpeedMps: a.avgSpeedMps.double, maxSpeedMps: a.maxSpeedMps.double,
            avgCadenceSpm: a.avgCadenceSpm.double, calories: a.calories.double, source: a.source.name,
            hasStreams: a.hasStreams, isRaceFlagged: a.isRaceFlagged)
        let streams = run.streams.map { s in
            ActivityStreams(
                activityId: s.activityId, timeSec: s.timeSec.doubles, heartRate: s.heartRate?.doubles,
                speedMps: s.speedMps?.doubles, distanceM: s.distanceM?.doubles, altitudeM: s.altitudeM?.doubles,
                cadenceSpm: s.cadenceSpm?.doubles)
        }
        let route = run.route.map { r in
            ActivityRoute(
                activityId: r.activityId, polyline: r.polyline, pointCount: Int(r.size), timeSec: r.timeSec?.doubles,
                distanceM: r.distanceM?.doubles)
        }
        return HealthImportedRun(activity: activity, streams: streams, route: route)
    }

    /// Whether `candidate`, a workout just read, is stored among `stored` (`AppleHealthImport.decide`): Garmin's and an
    /// imported FIT file's copy of the same run win, and of two health copies the one with more data.
    public func healthDecision(for candidate: RecordedActivity, among stored: [RecordedActivity]) throws
        -> HealthRunDecision
    {
        let candidateJson = try Bridge.json(candidate)
        let storedJson = try Bridge.json(stored)
        let decision = try Bridge.call {
            try Bridge.kotlin.healthDecision(candidateJson: candidateJson, storedJson: storedJson)
        }
        return HealthRunDecision(
            keptId: decision.keptId?.int64Value, replacedIds: decision.replacedIds.map(\.int64Value))
    }

    /// Ids of `stored` Apple Health runs that `incoming` runs from Garmin or a FIT import replace
    /// (`AppleHealthImport.replacedBy`).
    public func healthRunsReplaced(by incoming: [RecordedActivity], stored: [RecordedActivity]) throws -> [Int64] {
        let incomingJson = try Bridge.json(incoming)
        let storedJson = try Bridge.json(stored)
        let ids = try Bridge.call {
            try Bridge.kotlin.healthRunsReplaced(incomingJson: incomingJson, storedJson: storedJson)
        }
        return ids.map(\.int64Value)
    }

    /// Resting heart rate per day, oldest first: each day's last reading (`AppleHealthImport.restingHr`).
    public func healthRestingHr(_ readings: [HealthReadingInput]) throws -> [HealthRestingHr] {
        let json = try Bridge.json(readings)
        let days = try Bridge.call { try Bridge.kotlin.healthRestingHr(readingsJson: json) }
        return days.map { HealthRestingHr(date: $0.date, restingHr: Int($0.restingHr)) }
    }
}
