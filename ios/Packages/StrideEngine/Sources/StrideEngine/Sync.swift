import Foundation
internal import StrideEngineKt

// The sync recompute (IOS-032): the metrics pipeline and the plan matcher Android's sync runs (core:shared
// `MetricsPass` and `PlanMatcher`, which Android's ScienceMetricsRecomputer delegates to). The app loads rows from its
// database (platform I/O) and stores what comes back; every number is the engine's. contracts/science-golden's
// sync-recompute.json pins the rows for the demo season on both apps.

/// The user's profile as the app stores it (Android's `core:model` `AthleteProfile`): explicit overrides, which
/// always win over the anchors the engine estimates from history.
public struct RunnerProfile: Codable, Sendable, Equatable {
    public var name: String = ""
    public var birthYear: Int?
    /// "FEMALE", "MALE" or "UNSPECIFIED".
    public var sex: String = "UNSPECIFIED"
    /// "METRIC" or "IMPERIAL".
    public var unitSystem: String = "METRIC"
    public var maxHr: Int?
    public var restingHr: Int?
    public var thresholdHr: Int?
    public var thresholdPaceSecPerKm: Double?
    /// The VDOT anchor a race or break recalibration wrote (PLAN-004).
    public var vdot: Double?
    /// When the anchors were last recalibrated (ISO-8601).
    public var anchorsUpdatedAt: String?
    /// The race the runner is training for, set in the profile form (You → Edit profile).
    public var raceGoal: ProfileRaceGoal?

    public init() {}

    public init(from decoder: any Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        birthYear = try c.decodeIfPresent(Int.self, forKey: .birthYear)
        sex = try c.decodeIfPresent(String.self, forKey: .sex) ?? "UNSPECIFIED"
        unitSystem = try c.decodeIfPresent(String.self, forKey: .unitSystem) ?? "METRIC"
        maxHr = try c.decodeIfPresent(Int.self, forKey: .maxHr)
        restingHr = try c.decodeIfPresent(Int.self, forKey: .restingHr)
        thresholdHr = try c.decodeIfPresent(Int.self, forKey: .thresholdHr)
        thresholdPaceSecPerKm = try c.decodeIfPresent(Double.self, forKey: .thresholdPaceSecPerKm)
        vdot = try c.decodeIfPresent(Double.self, forKey: .vdot)
        anchorsUpdatedAt = try c.decodeIfPresent(String.self, forKey: .anchorsUpdatedAt)
        raceGoal = try c.decodeIfPresent(ProfileRaceGoal.self, forKey: .raceGoal)
    }

    /// The profile with a recalibrated anchor stored (as Android's ScienceMetricsRecomputer does).
    public func recalibrated(_ anchors: RecalibratedAnchors) -> RunnerProfile {
        var next = self
        next.vdot = anchors.vdot
        next.thresholdPaceSecPerKm = anchors.thresholdPaceSecPerKm
        next.anchorsUpdatedAt = anchors.anchorsUpdatedAt
        return next
    }
}

/// The stored `activity_metrics` columns a pass needs.
public struct StoredMetricsRef: Codable, Sendable, Equatable {
    public let activityId: Int64
    public let load: Double
    public let loadMethod: String
    public let engineVersion: Int
    public let anchorsHash: String

    public init(activityId: Int64, load: Double, loadMethod: String, engineVersion: Int, anchorsHash: String) {
        self.activityId = activityId
        self.load = load
        self.loadMethod = loadMethod
        self.engineVersion = engineVersion
        self.anchorsHash = anchorsHash
    }
}

/// The user's race confirm or reject (`race_override`): `verdict` is "confirmed" or "rejected".
public struct StoredRaceVerdict: Codable, Sendable, Equatable {
    public let activityId: Int64
    public let verdict: String
    public let setAt: String

    public init(activityId: Int64, verdict: String, setAt: String) {
        self.activityId = activityId
        self.verdict = verdict
        self.setAt = setAt
    }
}

/// A metrics pass's inputs.
public struct MetricsPassRequest: Encodable, Sendable {
    /// Every stored activity.
    public var activities: [RecordedActivity]
    public var profile: RunnerProfile
    public var stored: [StoredMetricsRef]
    /// Nil: everything changed (a full rebuild).
    public var changedActivityIds: [Int64]?
    /// The earliest date whose daily load may have changed; nil rewrites the whole series.
    public var fromDate: String?
    /// YYYY-MM-DD in the phone's zone.
    public var today: String
    /// The current instant (ISO-8601): races' `detectedAt`, the anchors' date.
    public var now: String
    /// The phone's zone (IANA or offset): dates an activity without one.
    public var zone: String
    /// Daily loads kept from Strava runs swept after 7 days (INTEG-016, ADR 0002): they still count.
    public var swept: [SweptDayLoad]

    public init(
        activities: [RecordedActivity], profile: RunnerProfile, stored: [StoredMetricsRef],
        changedActivityIds: [Int64]?, fromDate: String?, today: String, now: String, zone: String,
        swept: [SweptDayLoad] = []
    ) {
        self.swept = swept
        self.activities = activities
        self.profile = profile
        self.stored = stored
        self.changedActivityIds = changedActivityIds
        self.fromDate = fromDate
        self.today = today
        self.now = now
        self.zone = zone
    }
}

/// One `activity_metrics` row, as the engine computed it.
public struct ActivityMetricsRow: Sendable, Equatable {
    public let activityId: Int64
    public let load: Double
    public let loadMethod: String
    public let ngpMps: Double?
    public let intensityFactor: Double?
    public let trimp: Double?
    /// Seconds per HR zone, comma separated (stored as is).
    public let hrZoneSeconds: String?
    public let efficiencyFactor: Double?
    public let decouplingPct: Double?
    public let vdot: Double?
    public let engineVersion: Int
    public let anchorsHash: String
    /// Easy / moderate / hard seconds (NAV-005), read by the Progress hub's intensity split instead of streams.
    public let easySec: Double
    public let moderateSec: Double
    public let hardSec: Double
}

/// One `best_effort` row.
public struct BestEffortRow: Sendable, Equatable {
    public let activityId: Int64
    public let distance: String
    public let meters: Double
    public let timeSec: Double
    public let activityName: String
    public let date: String
    public let startDate: String
    public let startOffsetSec: Double?
}

/// One `daily_load` row.
public struct DailyLoadRow: Sendable, Equatable {
    public let date: String
    public let load: Double
    public let ctl: Double
    public let atl: Double
    public let tsb: Double
    public let acuteLoad: Double?
    public let chronicLoad: Double?
    public let acwr: Double?
}

/// One `race_result` row.
public struct RaceResultRow: Codable, Sendable, Equatable {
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

/// A recalibrated VDOT anchor to store in the profile.
public struct RecalibratedAnchors: Sendable, Equatable {
    public let vdot: Double
    public let thresholdPaceSecPerKm: Double
    public let anchorsUpdatedAt: String
}

/// One activity's computed metrics and best efforts, to hand back to ``MetricsSession/finish(_:overrides:)``.
public struct ComputedMetrics: Sendable {
    let ref: KotlinRef<StrideEngineKt.ComputedActivity>
    public let metrics: ActivityMetricsRow
    public let bestEfforts: [BestEffortRow]
}

/// What a pass stores: upsert `metrics`; replace the best efforts of `computedActivityIds` with `bestEfforts`; delete
/// `daily_load` from `dailyLoadsFrom` on and insert `dailyLoads`; replace every race result with `races`. When
/// `anchors` is set (and the data is not the demo), store it in the profile and run a full pass again.
public struct MetricsOutcome: Sendable, Equatable {
    public let metrics: [ActivityMetricsRow]
    public let computedActivityIds: [Int64]
    public let bestEfforts: [BestEffortRow]
    public let dailyLoadsFrom: String
    public let dailyLoads: [DailyLoadRow]
    public let races: [RaceResultRow]
    public let anchors: RecalibratedAnchors?
}

/// One metrics pass: compute each of ``toComputeIds`` (one activity's streams at a time), then
/// ``finish(_:overrides:)``.
public struct MetricsSession: Sendable {
    let ref: KotlinRef<StrideEngineKt.MetricsPass>
    /// The activities to compute, oldest first.
    public let toComputeIds: [Int64]
    /// Whether the daily series is rewritten from the start.
    public let fullRebuild: Bool

    /// One activity's metrics; `streams` when it has them.
    public func compute(activityId: Int64, streams: ActivityStreams?) throws -> ComputedMetrics {
        // The Kotlin types are inferred, never named. Streams cross as arrays: a NaN gap cannot travel as JSON.
        let of = KotlinDoubleArray.of
        let kotlinStreams = streams.map { s in
            Bridge.kotlin.activityStreams(
                activityId: s.activityId, timeSec: of(s.timeSec), heartRate: s.heartRate.map(of),
                speedMps: s.speedMps.map(of), distanceM: s.distanceM.map(of), altitudeM: s.altitudeM.map(of),
                cadenceSpm: s.cadenceSpm.map(of))
        }
        let k = try Bridge.call {
            try Bridge.kotlin.computeActivityMetrics(pass: ref.value, activityId: activityId, streams: kotlinStreams)
        }
        return ComputedMetrics(
            ref: KotlinRef(k), metrics: ActivityMetricsRow(k.metrics),
            bestEfforts: k.bestEfforts.map(BestEffortRow.init))
    }

    /// The daily series, races and anchor recalibration from the stored loads plus `computed`.
    public func finish(_ computed: [ComputedMetrics], overrides: [StoredRaceVerdict]) throws -> MetricsOutcome {
        let json = try Bridge.json(overrides)
        let k = try Bridge.call {
            try Bridge.kotlin.finishMetrics(pass: ref.value, computed: computed.map(\.ref.value), overridesJson: json)
        }
        return MetricsOutcome(
            metrics: k.metrics.map(ActivityMetricsRow.init),
            computedActivityIds: k.computedActivityIds.map(\.int64Value),
            bestEfforts: k.bestEfforts.map(BestEffortRow.init),
            dailyLoadsFrom: k.dailyLoadsFrom,
            dailyLoads: k.dailyLoads.map { d in
                DailyLoadRow(
                    date: d.date, load: Bridge.kotlin.dailyLoad(row: d), ctl: d.ctl, atl: d.atl, tsb: d.tsb,
                    acuteLoad: d.acuteLoad.double, chronicLoad: d.chronicLoad.double, acwr: d.acwr.double)
            },
            races: k.races.map { r in
                RaceResultRow(
                    activityId: r.activityId, date: r.date, startDate: r.startDate, startEpochSec: r.startEpochSec,
                    name: r.name, sport: r.sport, distanceM: r.distanceM, movingTimeSec: r.movingTimeSec,
                    elapsedTimeSec: r.elapsedTimeSec, vdot: r.vdot, score: r.score, isRace: r.isRace,
                    reasons: r.reasons, detectedAt: r.detectedAt)
            },
            anchors: k.anchors.map { a in
                RecalibratedAnchors(
                    vdot: a.vdot, thresholdPaceSecPerKm: a.thresholdPaceSecPerKm, anchorsUpdatedAt: a.anchorsUpdatedAt)
            })
    }
}

/// A plan matcher's inputs: every stored activity (the profile's estimates read their summaries).
public struct PlanMatcherRequest: Encodable, Sendable {
    public var activities: [RecordedActivity]
    public var profile: RunnerProfile
    public var today: String
    public var zone: String

    public init(activities: [RecordedActivity], profile: RunnerProfile, today: String, zone: String) {
        self.activities = activities
        self.profile = profile
        self.today = today
        self.zone = zone
    }
}

/// One `plan_progress` row (`status` lowercase; `overridden` for a user's mark).
public struct ProgressRow: Codable, Sendable, Equatable {
    public let planId: String
    public let sessionKey: String
    public let date: String
    public let sessionIndex: Int
    public let status: String
    public let activityId: String?
    public let actualDistanceM: Double?
    public let actualDurationSec: Double?
    public let actualPaceSecPerKm: Double?
    public let matchedAt: String?
    public let overridden: Bool

    public init(
        planId: String, sessionKey: String, date: String, sessionIndex: Int, status: String, activityId: String?,
        actualDistanceM: Double?, actualDurationSec: Double?, actualPaceSecPerKm: Double?, matchedAt: String?,
        overridden: Bool
    ) {
        self.planId = planId
        self.sessionKey = sessionKey
        self.date = date
        self.sessionIndex = sessionIndex
        self.status = status
        self.activityId = activityId
        self.actualDistanceM = actualDistanceM
        self.actualDurationSec = actualDurationSec
        self.actualPaceSecPerKm = actualPaceSecPerKm
        self.matchedAt = matchedAt
        self.overridden = overridden
    }
}

/// One `plan_progress_override` row (`action` lowercase: "done", "skipped" or "unlink").
public struct ProgressOverrideRow: Codable, Sendable, Equatable {
    public let planId: String
    public let sessionKey: String
    public let action: String
    public let setAt: String

    public init(planId: String, sessionKey: String, action: String, setAt: String) {
        self.planId = planId
        self.sessionKey = sessionKey
        self.action = action
        self.setAt = setAt
    }
}

/// A plan's progress as rows, entries sorted by session key.
public struct ProgressRows: Sendable, Equatable {
    public let entries: [ProgressRow]
    public let overrides: [ProgressOverrideRow]

    public init(entries: [ProgressRow], overrides: [ProgressOverrideRow]) {
        self.entries = entries
        self.overrides = overrides
    }
}

/// Re-matches a saved plan: add the streams of ``candidateIdsWithStreams``, then
/// ``match(entries:overrides:asOf:extra:)``.
public struct PlanMatchSession: Sendable {
    let ref: KotlinRef<StrideEngineKt.PlanMatcher>
    /// The candidate runs (within the match window of a session) that have streams to add.
    public let candidateIdsWithStreams: [Int64]

    /// A candidate's streams; they refine its intensity.
    public func addStreams(_ streams: ActivityStreams) {
        let of = KotlinDoubleArray.of
        let s = streams
        let k = Bridge.kotlin.activityStreams(
            activityId: s.activityId, timeSec: of(s.timeSec), heartRate: s.heartRate.map(of),
            speedMps: s.speedMps.map(of), distanceM: s.distanceM.map(of), altitudeM: s.altitudeM.map(of),
            cadenceSpm: s.cadenceSpm.map(of))
        Bridge.kotlin.addMatcherStreams(matcher: ref.value, activityId: s.activityId, streams: k)
    }

    /// Matches with the stored rows as the prior; `asOf` is the current instant (ISO-8601). `extra` is the user's
    /// new mark (done, skipped or unlink), which replaces any stored one for its session and beats the matcher.
    public func match(
        entries: [ProgressRow], overrides: [ProgressOverrideRow], asOf: String, extra: ProgressOverrideRow? = nil
    ) throws -> ProgressRows {
        struct Request: Encodable {
            let entries: [ProgressRow]
            let overrides: [ProgressOverrideRow]
            let asOf: String
            let extra: ProgressOverrideRow?
        }
        let json = try Bridge.json(Request(entries: entries, overrides: overrides, asOf: asOf, extra: extra))
        let k = try Bridge.call { try Bridge.kotlin.matchPlanRows(matcher: ref.value, requestJson: json) }
        return ProgressRows(
            entries: k.entries.map { e in
                ProgressRow(
                    planId: e.planId, sessionKey: e.sessionKey, date: e.date, sessionIndex: Int(e.sessionIndex),
                    status: e.status, activityId: e.activityId, actualDistanceM: e.actualDistanceM.double,
                    actualDurationSec: e.actualDurationSec.double, actualPaceSecPerKm: e.actualPaceSecPerKm.double,
                    matchedAt: e.matchedAt, overridden: e.overridden)
            },
            overrides: k.overrides.map { o in
                ProgressOverrideRow(planId: o.planId, sessionKey: o.sessionKey, action: o.action, setAt: o.setAt)
            })
    }
}

extension StrideEngine {
    /// Starts a metrics pass over the stored activities (`MetricsPass`): the profile is resolved and the activities
    /// to compute are chosen (all on a full rebuild or a changed anchor/engine, else the changed and missing ones).
    public func metricsSession(_ request: MetricsPassRequest) throws -> MetricsSession {
        let json = try Bridge.json(request)
        let k = try Bridge.call { try Bridge.kotlin.metricsPass(requestJson: json) }
        return MetricsSession(
            ref: KotlinRef(k), toComputeIds: k.toComputeIds.map(\.int64Value), fullRebuild: k.fullRebuild)
    }

    /// Starts re-matching `plan` against the stored activities (`PlanMatcher`).
    public func planMatchSession(plan: TrainingPlan, request: PlanMatcherRequest) throws -> PlanMatchSession {
        let json = try Bridge.json(request)
        let k = try Bridge.call { try Bridge.kotlin.planMatcher(plan: plan.ref.value, requestJson: json) }
        return PlanMatchSession(ref: KotlinRef(k), candidateIdsWithStreams: k.candidateIdsWithStreams.map(\.int64Value))
    }
}

// MARK: - Mapping

extension ActivityMetricsRow {
    init(_ m: StrideEngineKt.ActivityMetricsValues) {
        self.init(
            activityId: m.activityId, load: Bridge.kotlin.metricsLoad(row: m), loadMethod: m.loadMethod,
            ngpMps: m.ngpMps.double, intensityFactor: m.intensityFactor.double, trimp: m.trimp.double,
            hrZoneSeconds: m.hrZoneSeconds, efficiencyFactor: m.efficiencyFactor.double,
            decouplingPct: m.decouplingPct.double, vdot: m.vdot.double,
            engineVersion: Int(m.engineVersion), anchorsHash: m.anchorsHash, easySec: m.easySec,
            moderateSec: m.moderateSec, hardSec: m.hardSec)
    }
}

extension BestEffortRow {
    init(_ b: StrideEngineKt.BestEffortValues) {
        self.init(
            activityId: b.activityId, distance: b.distance, meters: b.meters, timeSec: b.timeSec,
            activityName: b.activityName, date: b.date, startDate: b.startDate, startOffsetSec: b.startOffsetSec.double)
    }
}

extension KotlinDoubleArray {
    /// A Kotlin `DoubleArray` holding `values`.
    static func of(_ values: [Double]) -> KotlinDoubleArray {
        let array = KotlinDoubleArray(size: Int32(values.count))
        for (index, value) in values.enumerated() {
            array.set(index: Int32(index), value: value)
        }
        return array
    }
}
