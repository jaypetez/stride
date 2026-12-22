import Foundation
import StrideEngine
import Testing

/// The sync recompute entry points (IOS-032): the demo season through `metricsSession` and `planMatchSession`
/// reproduces sync-recompute.json, the rows Android's Room path stores for the same season.
@Suite struct SyncBridgeTests {
    let engine = StrideEngine.shared

    /// Streams as the databases hold them: float32 per sample, NaN kept.
    static func float32(_ s: ActivityStreams) -> ActivityStreams {
        func f(_ values: [Double]) -> [Double] { values.map { Double(Float($0)) } }
        return ActivityStreams(
            activityId: s.activityId, timeSec: f(s.timeSec), heartRate: s.heartRate.map(f),
            speedMps: s.speedMps.map(f), distanceM: s.distanceM.map(f), altitudeM: s.altitudeM.map(f),
            cadenceSpm: s.cadenceSpm.map(f))
    }

    /// Every number of a comma-separated list (HR zone seconds), so JVM and Kotlin/Native text compare as numbers.
    static func numbers(_ text: Any) -> Any {
        guard let text = text as? String else { return text }
        return text.split(separator: ",").map { Double($0) ?? .nan }
    }

    static func normalised(_ output: Any) -> Any {
        guard var root = output as? [String: Any], let metrics = root["activityMetrics"] as? [[String: Any]] else {
            return output
        }
        root["activityMetrics"] = metrics.map { row in
            var row = row
            row["hrZoneSeconds"] = numbers(row["hrZoneSeconds"] ?? NSNull())
            return row
        }
        return root
    }

    static func tree(_ value: Any?) -> Any { value ?? NSNull() }

    static func metricsTree(_ m: ActivityMetricsRow) -> [String: Any] {
        [
            "activityId": m.activityId, "load": m.load, "loadMethod": m.loadMethod, "ngpMps": tree(m.ngpMps),
            "intensityFactor": tree(m.intensityFactor), "trimp": tree(m.trimp), "hrZoneSeconds": tree(m.hrZoneSeconds),
            "efficiencyFactor": tree(m.efficiencyFactor), "decouplingPct": tree(m.decouplingPct), "vdot": tree(m.vdot),
            "engineVersion": m.engineVersion, "anchorsHash": m.anchorsHash, "easySec": m.easySec,
            "moderateSec": m.moderateSec, "hardSec": m.hardSec,
        ]
    }

    @Test func syncRecomputeGoldenMatches() throws {
        let c = try #require(try Golden.cases("sync-recompute.json").first)
        let today = try #require(c.string("today"))
        let now = try #require(c.string("now"))
        let zone = try #require(c.string("zone"))
        let season = try engine.demoSeason(today: today)
        let activities = season.activities.map(\.activity)
        var streams: [Int64: ActivityStreams] = [:]
        for demo in season.activities {
            if let s = demo.streams { streams[s.activityId] = Self.float32(s) }
        }

        var profile = RunnerProfile()
        var stored: [StoredMetricsRef] = []
        var outcome: MetricsOutcome?
        var recalibrated: RecalibratedAnchors?
        for pass in 0..<2 where pass == 0 || recalibrated != nil {
            let session = try engine.metricsSession(
                MetricsPassRequest(
                    activities: activities, profile: profile, stored: stored, changedActivityIds: nil, fromDate: nil,
                    today: today, now: now, zone: zone))
            let computed = try session.toComputeIds.map { try session.compute(activityId: $0, streams: streams[$0]) }
            let result = try session.finish(computed, overrides: [])
            stored = result.metrics.map {
                StoredMetricsRef(
                    activityId: $0.activityId, load: $0.load, loadMethod: $0.loadMethod,
                    engineVersion: $0.engineVersion, anchorsHash: $0.anchorsHash)
            }
            if pass == 0, let anchors = result.anchors {
                recalibrated = anchors
                profile = profile.recalibrated(anchors)
            }
            outcome = result
        }
        let result = try #require(outcome)

        let plan = try TrainingPlan(json: c.json("plan"))
        let matcher = try engine.planMatchSession(
            plan: plan, request: PlanMatcherRequest(activities: activities, profile: profile, today: today, zone: zone))
        for id in matcher.candidateIdsWithStreams {
            if let s = streams[id] { matcher.addStreams(s) }
        }
        let progress = try matcher.match(entries: [], overrides: [], asOf: now)

        let actual: [String: Any] = [
            "activityMetrics": result.metrics.sorted { $0.activityId < $1.activityId }.map(Self.metricsTree),
            "dailyLoads": result.dailyLoads.map { d in
                [
                    "date": d.date, "load": d.load, "ctl": d.ctl, "atl": d.atl, "tsb": d.tsb,
                    "acuteLoad": Self.tree(d.acuteLoad), "chronicLoad": Self.tree(d.chronicLoad),
                    "acwr": Self.tree(d.acwr),
                ] as [String: Any]
            },
            "bestEfforts": result.bestEfforts.sorted { ($0.activityId, $0.distance) < ($1.activityId, $1.distance) }
                .map { b in
                    [
                        "activityId": b.activityId, "distance": b.distance, "meters": b.meters, "timeSec": b.timeSec,
                        "activityName": b.activityName, "date": b.date, "startDate": b.startDate,
                        "startOffsetSec": Self.tree(b.startOffsetSec),
                    ] as [String: Any]
                },
            "raceResults": result.races.sorted { $0.activityId < $1.activityId }.map { r in
                [
                    "activityId": r.activityId, "date": r.date, "startDate": r.startDate,
                    "startEpochSec": r.startEpochSec, "name": r.name, "sport": r.sport, "distanceM": r.distanceM,
                    "movingTimeSec": r.movingTimeSec, "elapsedTimeSec": r.elapsedTimeSec, "vdot": r.vdot,
                    "score": r.score, "isRace": r.isRace, "reasons": r.reasons, "detectedAt": r.detectedAt,
                ] as [String: Any]
            },
            "planProgress": try Golden.tree(progress.entries),
            "profileAnchors": recalibrated.map { a -> Any in
                [
                    "vdot": a.vdot, "thresholdPaceSecPerKm": a.thresholdPaceSecPerKm,
                    "anchorsUpdatedAt": a.anchorsUpdatedAt,
                ]
            } ?? NSNull(),
        ]
        let mismatches = Golden.diff(Self.normalised(c.output), Self.normalised(actual))
        #expect(mismatches.isEmpty, "\(mismatches.prefix(20).joined(separator: "\n"))")
    }

    @Test func anIncrementalPassComputesOnlyWhatChanged() throws {
        let season = try engine.demoSeason(today: "2026-12-10")
        let activities = season.activities.map(\.activity)
        func request(_ stored: [StoredMetricsRef], changed: [Int64]?) -> MetricsPassRequest {
            MetricsPassRequest(
                activities: activities, profile: RunnerProfile(), stored: stored, changedActivityIds: changed,
                fromDate: changed == nil ? nil : "2026-12-01", today: "2026-12-10", now: "2026-12-10T12:00:00Z",
                zone: "UTC")
        }
        let first = try engine.metricsSession(request([], changed: nil))
        #expect(first.fullRebuild)
        let result = try first.finish(
            try first.toComputeIds.map { try first.compute(activityId: $0, streams: nil) }, overrides: [])
        let stored = result.metrics.map {
            StoredMetricsRef(
                activityId: $0.activityId, load: $0.load, loadMethod: $0.loadMethod, engineVersion: $0.engineVersion,
                anchorsHash: $0.anchorsHash)
        }
        let last = try #require(activities.max { $0.startEpochSec < $1.startEpochSec })
        let next = try engine.metricsSession(request(stored, changed: [last.id]))
        #expect(next.toComputeIds == [last.id])
        #expect(!next.fullRebuild)
        #expect(try next.finish([], overrides: []).dailyLoadsFrom == "2026-12-01")
    }

    @Test func unknownActivitiesAndBadRequestsThrow() throws {
        let session = try engine.metricsSession(
            MetricsPassRequest(
                activities: [], profile: RunnerProfile(), stored: [], changedActivityIds: nil, fromDate: nil,
                today: "2026-12-10", now: "2026-12-10T12:00:00Z", zone: "UTC"))
        #expect(session.toComputeIds.isEmpty)
        #expect(throws: EngineError.self) { try session.compute(activityId: 1, streams: nil) }
        #expect(try session.finish([], overrides: []).dailyLoads.isEmpty)
        #expect(throws: EngineError.self) {
            try engine.metricsSession(
                MetricsPassRequest(
                    activities: [], profile: RunnerProfile(), stored: [], changedActivityIds: nil, fromDate: nil,
                    today: "not a day", now: "", zone: "UTC"))
        }
    }

    @Test func aStoredProfileDecodesWithDefaults() throws {
        let decoded = try JSONDecoder().decode(RunnerProfile.self, from: Data(#"{"maxHr":190}"#.utf8))
        var expected = RunnerProfile()
        expected.maxHr = 190
        #expect(decoded == expected)
        #expect(decoded.sex == "UNSPECIFIED" && decoded.unitSystem == "METRIC")
    }
}
