internal import StrideEngineKt

/// One model's estimate for a distance (`predictions.ts#PredictionEstimator`). `role`: "fused" or "optimistic-bound".
public struct PredictionEstimator: Codable, Sendable, Equatable {
    public let id: String
    public let timeSec: Double
    public let role: String
    public let relSd: Double?
    public let detail: String
}

/// Fused median and 80% interval, whole seconds.
public struct PredictionRange: Codable, Sendable, Equatable {
    public let medianSec: Double
    public let lowSec: Double
    public let highSec: Double
    public let coverage: Double
}

/// The effort every prediction is scaled from (`kind`: "race" or "anchor").
public struct PredictionSource: Codable, Sendable, Equatable {
    public let kind: String
    public let vdot: Double
    public let distanceM: Double
    public let timeSec: Double
    public let date: String?
    public let ageDays: Int?
    public let activityId: String?
    public let name: String?
    public let decidedBy: String?
    /// The engine's sentence about the source.
    public let description: String
}

/// The estimate for one standard distance (`predictions.ts#RacePrediction`).
public struct RacePrediction: Codable, Sendable, Equatable {
    /// "5k", "10k", "half" or "marathon".
    public let distance: String
    public let label: String
    public let meters: Double
    public let vdotTimeSec: Double
    public let riegelTimeSec: Double
    public let spreadSec: Double
    public let confidence: Double
    public let confidenceLevel: String
    public let range: PredictionRange?
    public let estimators: [PredictionEstimator]?
}

/// Mean weekly km and pace over the last 8 weeks.
public struct PredictionVolume: Codable, Sendable, Equatable {
    public let weeklyKm: Double
    public let paceSecPerKm: Double?
}

/// A per-runner Riegel exponent.
public struct IndividualExponent: Codable, Sendable, Equatable {
    public let exponent: Double
    public let rawExponent: Double
    public let n: Int
}

/// Race-time estimates (`predictions.ts#RacePredictions`). Pass it back to
/// ``StrideEngine/assessGoal(_:predictions:)`` as is.
public struct RacePredictions: Encodable, Sendable, Equatable {
    public let estimate: Bool
    /// YYYY-MM-DD.
    public let asOfDate: String
    public let source: PredictionSource?
    public let predictions: [RacePrediction]
    public let reason: String?
    public let notes: [String]
    public let volume: PredictionVolume?
    public let riegelExponent: IndividualExponent?

    let ref: KotlinRef<StrideEngineKt.ScienceRacePredictions>

    private enum CodingKeys: String, CodingKey {
        case estimate, asOfDate, source, predictions, reason, notes, volume, riegelExponent
    }

    /// Stored or golden predictions JSON, read by the engine.
    public init(json: String) throws {
        self.init(try Bridge.call { try Bridge.kotlin.decodePredictions(json: json) })
    }

    public static func == (a: RacePredictions, b: RacePredictions) -> Bool {
        a.estimate == b.estimate && a.asOfDate == b.asOfDate && a.source == b.source && a.predictions == b.predictions
            && a.reason == b.reason && a.notes == b.notes && a.volume == b.volume
            && a.riegelExponent == b.riegelExponent
    }
}

/// Low and high of the fused interval.
public struct GoalRange: Codable, Sendable, Equatable {
    public let lowSec: Double
    public let highSec: Double
}

/// A goal rated against the predictions (`predictions.ts#GoalAssessment`). `rating`: "realistic", "stretch" or
/// "unrealistic"; nil with a `reason` when it cannot be rated.
public struct GoalAssessment: Codable, Sendable, Equatable {
    public let estimate: Bool
    public let rating: String?
    public let reason: String?
    public let goalDistanceM: Double?
    public let goalTimeSec: Double?
    public let predictedTimeSec: Double?
    public let riegelTimeSec: Double?
    public let vdotTimeSec: Double?
    public let range: GoalRange?
    public let gapSec: Double?
    public let requiredVdot: Double?
    public let currentVdot: Double?
    public let improvementPct: Double?
    public let daysToRace: Int?
}

extension RacePredictions {
    init(_ k: StrideEngineKt.ScienceRacePredictions) {
        ref = KotlinRef(k)
        estimate = k.estimate
        asOfDate = k.asOfDate
        source = k.source.map { s in
            PredictionSource(
                kind: s.kind, vdot: s.vdot, distanceM: s.distanceM, timeSec: s.timeSec, date: s.date,
                ageDays: s.ageDays.int, activityId: s.activityId, name: s.name,
                decidedBy: s.decidedBy.map { Bridge.wire($0) },
                description: Bridge.kotlin.sourceDescription(source: s))
        }
        predictions = k.predictions.map { p in
            RacePrediction(
                distance: p.distance, label: p.label, meters: p.meters, vdotTimeSec: p.vdotTimeSec,
                riegelTimeSec: p.riegelTimeSec, spreadSec: p.spreadSec, confidence: p.confidence,
                confidenceLevel: p.confidenceLevel,
                range: p.range.map {
                    PredictionRange(
                        medianSec: $0.medianSec, lowSec: $0.lowSec, highSec: $0.highSec, coverage: $0.coverage)
                },
                estimators: p.estimators?.map {
                    PredictionEstimator(
                        id: $0.id, timeSec: $0.timeSec, role: $0.role, relSd: $0.relSd.double, detail: $0.detail)
                })
        }
        reason = k.reason
        notes = k.notes
        volume = k.volume.map { PredictionVolume(weeklyKm: $0.weeklyKm, paceSecPerKm: $0.paceSecPerKm.double) }
        riegelExponent = k.riegelExponent.map {
            IndividualExponent(exponent: $0.exponent, rawExponent: $0.rawExponent, n: Int($0.n))
        }
    }
}

extension GoalAssessment {
    init(_ k: StrideEngineKt.ScienceGoalAssessment) {
        self.init(
            estimate: k.estimate, rating: k.rating, reason: k.reason, goalDistanceM: k.goalDistanceM.double,
            goalTimeSec: k.goalTimeSec.double, predictedTimeSec: k.predictedTimeSec.double,
            riegelTimeSec: k.riegelTimeSec.double, vdotTimeSec: k.vdotTimeSec.double,
            range: k.range.map { GoalRange(lowSec: $0.lowSec, highSec: $0.highSec) }, gapSec: k.gapSec.double,
            requiredVdot: k.requiredVdot.double, currentVdot: k.currentVdot.double,
            improvementPct: k.improvementPct.double, daysToRace: k.daysToRace.int)
    }
}

/// predictRaces' context.
public struct PredictionInput: Codable, Sendable, Equatable {
    public var profile: AthleteProfile
    public var raceResults: [PredictionRace]
    /// ISO-8601 or YYYY-MM-DD.
    public var asOfDate: String
    /// Nil: no daily-load series (no Vickers or Tanda estimate).
    public var dailyLoads: [DailyLoad]?
    /// The runner's time trials, used like races; nil for none.
    public var timeTrials: [TimeTrial]?

    public init(
        profile: AthleteProfile, raceResults: [PredictionRace], asOfDate: String, dailyLoads: [DailyLoad]? = nil,
        timeTrials: [TimeTrial]? = nil
    ) {
        self.profile = profile
        self.raceResults = raceResults
        self.asOfDate = asOfDate
        self.dailyLoads = dailyLoads
        self.timeTrials = timeTrials
    }

    /// Without `raceResults` there are none, as the engine reads it too.
    public init(from decoder: any Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        self.init(
            profile: try values.decode(AthleteProfile.self, forKey: .profile),
            raceResults: try values.decodeIfPresent([PredictionRace].self, forKey: .raceResults) ?? [],
            asOfDate: try values.decode(String.self, forKey: .asOfDate),
            dailyLoads: try values.decodeIfPresent([DailyLoad].self, forKey: .dailyLoads),
            timeTrials: try values.decodeIfPresent([TimeTrial].self, forKey: .timeTrials))
    }
}

extension StrideEngine {
    /// Riegel: the time for `d2M` metres given `t1Sec` over `d1M` (`riegelTimeSec`; population exponent 1.06).
    public func riegelTimeSec(t1Sec: Double, d1M: Double, d2M: Double, exponent: Double? = nil) throws -> Double {
        // nil: the engine's own default exponent.
        let e = exponent.map { KotlinDouble(value: $0) }
        return try Bridge.call { try Bridge.kotlin.riegelTimeSec(t1Sec: t1Sec, d1M: d1M, d2M: d2M, exponent: e) }
    }

    /// The goal race's distance in metres (`goalDistanceM`).
    public func goalDistanceM(_ goal: RaceGoal) throws -> Double {
        let json = try Bridge.json(goal)
        return try Bridge.call { try Bridge.kotlin.goalDistanceM(goalJson: json) }
    }

    /// Race-time estimates for 5k, 10k, half and marathon (`predictRaces`).
    public func predict(_ input: PredictionInput) throws -> RacePredictions {
        let json = try Bridge.json(input)
        return RacePredictions(try Bridge.call { try Bridge.kotlin.predictRaces(requestJson: json) })
    }

    /// Rates `goal` against `predictions` (`assessGoal`).
    public func assessGoal(_ goal: RaceGoal?, predictions: RacePredictions) throws -> GoalAssessment {
        let json = try goal.map(Bridge.json)
        return GoalAssessment(
            try Bridge.call { try Bridge.kotlin.assessGoal(goalJson: json, predictions: predictions.ref.value) })
    }
}
