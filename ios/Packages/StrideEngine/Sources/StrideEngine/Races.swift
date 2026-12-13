internal import StrideEngineKt

// The Races & records screen (IOS-043, RACE-016): the scored runs with the user's verdicts applied and the personal-
// record table. The Kotlin side is core:shared's `RacesView`, which Android's `RacesParityTest` holds to the Android
// Races screen on the demo season.

/// A stored `race_result` row, as both apps store it (`reasons` joined by a newline).
public struct StoredRaceResult: Codable, Sendable, Equatable {
    public let activityId: Int64
    public let date: String
    public let startDate: String
    public let startEpochSec: Int64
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
        activityId: Int64, date: String, startDate: String, startEpochSec: Int64, name: String, sport: String,
        distanceM: Double, movingTimeSec: Double, elapsedTimeSec: Double, vdot: Double, score: Double, isRace: Bool,
        reasons: String, detectedAt: String
    ) {
        self.activityId = activityId
        self.date = date
        self.startDate = startDate
        self.startEpochSec = startEpochSec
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

/// A stored `best_effort` row: a run's fastest stretch over a standard distance.
public struct StoredBestEffort: Codable, Sendable, Equatable {
    public let activityId: Int64
    /// "400m", "1k", "1mi", "5k", "10k", "half" or "marathon".
    public let distance: String
    public let meters: Double
    public let timeSec: Double
    public let activityName: String
    public let date: String
    public let startDate: String
    public let startOffsetSec: Double?

    public init(
        activityId: Int64, distance: String, meters: Double, timeSec: Double, activityName: String, date: String,
        startDate: String, startOffsetSec: Double?
    ) {
        self.activityId = activityId
        self.distance = distance
        self.meters = meters
        self.timeSec = timeSec
        self.activityName = activityName
        self.date = date
        self.startDate = startDate
        self.startOffsetSec = startOffsetSec
    }
}

/// One scored run on the Races screen, after the user's verdict (Android's `RaceEntry`).
public struct ScoredRace: Sendable, Equatable, Identifiable {
    public let activityId: Int64
    public let name: String
    /// Local calendar day, YYYY-MM-DD.
    public let date: String
    public let startEpochSec: Int64
    public let distanceM: Double
    /// The race clock: elapsed time, or moving time when there is none.
    public let raceTimeSec: Double
    /// Daniels VDOT of the effort; 0 when pace isn't trusted.
    public let vdot: Double
    /// Scorer confidence, 0...1.
    public let score: Double
    /// The final verdict: the user's when set, else the scorer's.
    public let isRace: Bool
    public let detectedIsRace: Bool
    /// The user's verdict, "confirmed" or "rejected"; nil when the scorer decided.
    public let verdict: String?
    /// Why the scorer thinks so, strongest signal first.
    public let reasons: [String]
    /// Whether the user decided (a verdict is set).
    public let decidedByUser: Bool

    public var id: Int64 { activityId }
}

/// One effort that set a PR: a stretch of a run, or a whole race.
public struct RecordEffort: Sendable, Equatable {
    public let timeSec: Double
    public let activityId: Int64
    public let activityName: String
    /// Local calendar day, YYYY-MM-DD.
    public let date: String
    public let isRace: Bool
}

/// The record for one distance.
public struct PersonalRecord: Sendable, Equatable, Identifiable {
    /// "400m", "1k", "1mi", "5k", "10k", "half" or "marathon".
    public let distance: String
    public let best: RecordEffort
    /// Every PR ever set at this distance, oldest first; the last one is ``best``.
    public let history: [RecordEffort]
    /// Set within the last week.
    public let isNew: Bool
    /// Seconds the current PR took off the previous one; nil for a first effort.
    public let improvementSec: Double?
    /// The improvement the screen shows: only a real gain.
    public let gainSec: Double?

    public var id: String { distance }
}

/// The PR table: one record per distance with an effort, then the distances still to run.
public struct PersonalRecordTable: Sendable, Equatable {
    public let records: [PersonalRecord]
    /// Distance keys with no effort yet, shortest first.
    public let missing: [String]
}

extension Bridge {
    static var races: RacesBridge { RacesBridge.shared }
}

extension StrideEngine {
    /// The scored runs with the user's verdicts applied (a verdict always wins; one with no scored run is ignored),
    /// newest first.
    public func races(results: [StoredRaceResult], overrides: [RaceVerdict]) throws -> [ScoredRace] {
        let resultsJson = try Bridge.json(results)
        let overridesJson = try Bridge.json(overrides)
        return try Bridge.call { try Bridge.races.races(resultsJson: resultsJson, overridesJson: overridesJson) }
            .map { r in
                ScoredRace(
                    activityId: r.activityId, name: r.name, date: r.date, startEpochSec: r.startEpochSec,
                    distanceM: r.distanceM, raceTimeSec: r.raceTimeSec, vdot: r.vdot, score: r.score, isRace: r.isRace,
                    detectedIsRace: r.detectedIsRace, verdict: r.verdict, reasons: r.reasons,
                    decidedByUser: r.decidedByUser)
            }
    }

    /// The PR table as of `asOf` (YYYY-MM-DD): the stored segment efforts plus the whole-race times of the runs that
    /// are races after the user's verdicts.
    public func personalRecords(
        efforts: [StoredBestEffort], results: [StoredRaceResult], overrides: [RaceVerdict], asOf: String
    ) throws -> PersonalRecordTable {
        let effortsJson = try Bridge.json(efforts)
        let resultsJson = try Bridge.json(results)
        let overridesJson = try Bridge.json(overrides)
        let table = try Bridge.call {
            try Bridge.races.personalRecords(
                effortsJson: effortsJson, resultsJson: resultsJson, overridesJson: overridesJson, asOf: asOf)
        }
        func effort(_ e: RacesEffort) -> RecordEffort {
            RecordEffort(
                timeSec: e.timeSec, activityId: e.activityId, activityName: e.activityName, date: e.date,
                isRace: e.isRace)
        }
        return PersonalRecordTable(
            records: table.records.map { r in
                PersonalRecord(
                    distance: r.distanceKey, best: effort(r.best), history: r.history.map(effort), isNew: r.isNew,
                    improvementSec: r.improvementSec.double, gainSec: r.gainSec.double)
            },
            missing: table.missing)
    }

    /// A race or PR time, "20:35" or "1:36:05".
    public func effortTime(_ seconds: Double) -> String {
        (try? Bridge.call { try Bridge.races.effortTime(seconds: seconds) }) ?? missingValue
    }
}
