import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// Parity with Android (IOS-032): the demo season in the iOS database, recomputed by ``MetricsRecomputer`` and
/// matched to the saved plan by ``PlanProgressRefresher``, stores exactly the rows of sync-recompute.json, which
/// Android's Room path (core:data `SyncRecomputeParityTest`) reproduces from the same season.
@Suite("Sync parity with Android")
struct SyncParityTests {
    /// HR zone seconds are stored as text; JVM and Kotlin/Native may print a double differently, so compare numbers.
    static func numbers(_ text: Any) -> Any {
        guard let text = text as? String else { return text }
        return text.split(separator: ",").map { Double($0) ?? .nan }
    }

    static func normalised(_ output: Any) -> Any {
        guard var root = output as? [String: Any], let rows = root["activityMetrics"] as? [[String: Any]] else {
            return output
        }
        root["activityMetrics"] = rows.map { row in
            var row = row
            row["hrZoneSeconds"] = numbers(row["hrZoneSeconds"] ?? NSNull())
            return row
        }
        return root
    }

    static func value(_ optional: Any?) -> Any { optional ?? NSNull() }

    /// Every derived table, in the golden's shape.
    static func tables(_ store: StrideStore, planId: String) throws -> [String: Any] {
        try store.read { db in
            let metrics = try ActivityMetricsRecord.order(Column("activity_id")).fetchAll(db).map { row -> Any in
                [
                    "activityId": row.activityId, "load": row.load, "loadMethod": row.loadMethod,
                    "ngpMps": value(row.ngpMps), "intensityFactor": value(row.intensityFactor),
                    "trimp": value(row.trimp), "hrZoneSeconds": value(row.hrZoneSeconds),
                    "efficiencyFactor": value(row.efficiencyFactor), "decouplingPct": value(row.decouplingPct),
                    "vdot": value(row.vdot), "engineVersion": row.engineVersion, "anchorsHash": row.anchorsHash,
                    "easySec": value(row.easySec), "moderateSec": value(row.moderateSec), "hardSec": value(row.hardSec),
                ]
            }
            let loads = try DailyLoadRecord.order(Column("date")).fetchAll(db).map { row -> Any in
                [
                    "date": row.date, "load": row.load, "ctl": row.ctl, "atl": row.atl, "tsb": row.tsb,
                    "acuteLoad": value(row.acuteLoad), "chronicLoad": value(row.chronicLoad), "acwr": value(row.acwr),
                ]
            }
            let efforts = try BestEffortRecord.order(Column("activity_id"), Column("distance")).fetchAll(db)
                .map { row -> Any in
                    [
                        "activityId": row.activityId, "distance": row.distance, "meters": row.meters,
                        "timeSec": row.timeSec, "activityName": row.activityName, "date": row.date,
                        "startDate": row.startDate, "startOffsetSec": value(row.startOffsetSec),
                    ]
                }
            let races = try RaceResultRecord.order(Column("activity_id")).fetchAll(db).map { row -> Any in
                [
                    "activityId": row.activityId, "date": row.date, "startDate": row.startDate,
                    "startEpochSec": row.startEpochSec, "name": row.name, "sport": row.sport,
                    "distanceM": row.distanceM, "movingTimeSec": row.movingTimeSec,
                    "elapsedTimeSec": row.elapsedTimeSec, "vdot": row.vdot, "score": row.score,
                    "isRace": row.isRace, "reasons": row.reasons, "detectedAt": row.detectedAt,
                ]
            }
            let progress = try PlanProgressRecord.filter(Column("plan_id") == planId).order(Column("session_key"))
                .fetchAll(db).map { row -> Any in
                    [
                        "planId": row.planId, "sessionKey": row.sessionKey, "date": row.date,
                        "sessionIndex": row.sessionIndex, "status": row.status, "activityId": value(row.activityId),
                        "actualDistanceM": value(row.actualDistanceM),
                        "actualDurationSec": value(row.actualDurationSec),
                        "actualPaceSecPerKm": value(row.actualPaceSecPerKm), "matchedAt": value(row.matchedAt),
                        "overridden": row.overridden,
                    ]
                }
            return [
                "activityMetrics": metrics, "dailyLoads": loads, "bestEfforts": efforts, "raceResults": races,
                "planProgress": progress,
            ]
        }
    }

    @Test("The demo season stores the rows Android stores (sync-recompute.json)")
    func demoSeasonMatchesTheGolden() throws {
        let golden = try SyncGolden.onlyCase()
        let input = try #require(golden["input"] as? [String: Any])
        let today = try #require(input["today"] as? String)
        let now = try #require(input["now"] as? String)
        let instant = try #require(ISO8601DateFormatter().date(from: now))
        let clock = StrideClock.pinned(at: instant, zone: .gmt)
        let suite = "SyncParityTests-\(UUID().uuidString)"
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }
        let preferences = SyncPreferences(defaults: try #require(UserDefaults(suiteName: suite)))

        let store = try StrideStore.inMemory(.real)
        try DemoMode.load(into: store, today: today, fallbackZone: clock.zone)
        let plan = try TrainingPlan(json: SyncGolden.planJSON())
        try store.savePlan(id: plan.id, json: plan.json, keepingPrevious: false)

        try MetricsRecomputer(store: store, preferences: preferences, clock: clock).recompute(changed: nil, from: nil)
        let progress = try PlanProgressRefresher(store: store, preferences: preferences, clock: clock).refresh()
        #expect(progress?.entries.isEmpty == false)

        var actual = try Self.tables(store, planId: plan.id)
        let profile = preferences.profile
        if profile.anchorsUpdatedAt == nil {
            actual["profileAnchors"] = NSNull()
        } else {
            actual["profileAnchors"] = [
                "vdot": Self.value(profile.vdot), "thresholdPaceSecPerKm": Self.value(profile.thresholdPaceSecPerKm),
                "anchorsUpdatedAt": Self.value(profile.anchorsUpdatedAt),
            ]
        }
        let mismatches = SyncGolden.diff(
            Self.normalised(golden["output"] ?? NSNull()), Self.normalised(actual))
        #expect(mismatches.isEmpty, "\(mismatches.prefix(20).joined(separator: "\n"))")

        // Re-matching with nothing new writes nothing and returns the same rows.
        #expect(try PlanProgressRefresher(store: store, preferences: preferences, clock: clock).refresh() == progress)
    }

    @Test("Without a saved plan there is no progress; without activities the daily series is cleared")
    func emptyCases() throws {
        let store = try StrideStore.inMemory(.real)
        let suite = "SyncParityTests-\(UUID().uuidString)"
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }
        let preferences = SyncPreferences(defaults: try #require(UserDefaults(suiteName: suite)))
        let clock = StrideClock.pinned(at: SyncHarnessClock.now, zone: .gmt)
        #expect(try PlanProgressRefresher(store: store, preferences: preferences, clock: clock).refresh() == nil)
        try store.write { db in
            try DailyLoadRecord(
                date: "2026-12-01", load: 1, ctl: 1, atl: 1, tsb: 0, acuteLoad: nil, chronicLoad: nil, acwr: nil
            ).save(db)
        }
        try MetricsRecomputer(store: store, preferences: preferences, clock: clock).recompute(changed: nil, from: nil)
        #expect(try store.read { db in try DailyLoadRecord.fetchCount(db) } == 0)
    }

    @Test("A recalibrated anchor is stored in the profile, never from demo data")
    func recalibrationStaysOutOfTheDemo() throws {
        // A confirmed 40:00 10 km race, far faster than the profile's threshold, recalibrates it (as Android's
        // ScienceMetricsRecomputerTest).
        let race = ActivityRecord(
            id: 7, name: "Town 10k", sport: "RUN", startEpochSec: 1_796_299_200, localDate: "2026-12-03",
            timeZone: "UTC", durationSec: 2_400, movingTimeSec: 2_400, distanceM: 10_000, elevationGainM: nil,
            avgHr: nil, maxHr: nil, avgSpeedMps: nil, maxSpeedMps: nil, avgCadenceSpm: nil, calories: nil,
            source: "GARMIN", hasStreams: false, isRaceFlagged: true)
        let clock = StrideClock.pinned(at: SyncHarnessClock.now, zone: .gmt)
        for mode in [StoreMode.real, .demo] {
            let store = try StrideStore.inMemory(mode)
            let suite = "SyncParityTests-\(UUID().uuidString)"
            defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }
            let preferences = SyncPreferences(defaults: try #require(UserDefaults(suiteName: suite)))
            var start = RunnerProfile()
            start.thresholdPaceSecPerKm = 330
            preferences.profile = start
            try store.write { db in
                try race.save(db)
                try RaceOverrideRecord(activityId: 7, verdict: "confirmed", setAt: "2026-12-04T08:00:00Z").save(db)
            }
            try MetricsRecomputer(store: store, preferences: preferences, clock: clock)
                .recompute(changed: nil, from: nil)
            let profile = preferences.profile
            if mode == .real {
                #expect(profile.vdot != nil)
                #expect(profile.thresholdPaceSecPerKm != 330)
                #expect(profile.anchorsUpdatedAt == clock.nowISO)
                // The second pass stored rows with the new anchors.
                let rows = try store.read { db in try ActivityMetricsRecord.fetchAll(db) }
                #expect(rows.count == 1)
            } else {
                #expect(profile == start)
            }
        }
    }
}

/// The pinned instant the sync tests share (2026-12-10T12:00:00Z).
enum SyncHarnessClock {
    static let now = Date(timeIntervalSince1970: 1_796_904_000)
}
