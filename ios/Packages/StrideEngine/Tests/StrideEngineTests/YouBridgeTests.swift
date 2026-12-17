import Foundation
import StrideEngine
import Testing

/// You's engine calls through the facade (IOS-050): the data export (core:shared `DataExport`, Android's export
/// document), and the stored profile through onboarding's profile rules (core:shared `ProfileRules`).
@Suite struct YouBridgeTests {
    let engine = StrideEngine.shared

    private func request() throws -> DataExportRequest {
        let season = try engine.demoSeason(today: "2026-11-01")
        let run = try #require(season.activities.first { !$0.laps.isEmpty })
        var profile = RunnerProfile()
        profile.name = "Ada"
        return DataExportRequest(
            exportedAt: "2026-11-01T12:00:00Z", demo: true, profile: profile,
            activities: season.activities.map(\.activity),
            metrics: [
                StoredActivityMetrics(
                    activityId: run.activity.id, load: 64.5, loadMethod: "rtss", hrZoneSeconds: "60.0,120.0")
            ],
            laps: season.activities.flatMap(\.laps), wellness: season.wellness,
            dailyLoads: [StoredDailyLoad(date: "2026-11-01", load: 64.5, ctl: 40, atl: 50, tsb: -10, acwr: nil)],
            raceOverrides: [
                StoredRaceVerdict(activityId: run.activity.id, verdict: "confirmed", setAt: "2026-11-01T10:00:00Z")
            ])
    }

    @Test func writesAnExportThatReadsBackWithTheSchema() throws {
        let request = try request()
        let json = try engine.dataExport(request)
        #expect(json.contains("\"format\": \"stride-export\""))
        let summary = try engine.readDataExport(json)
        #expect(summary.format == "stride-export")
        #expect(summary.version == 1)
        #expect(summary.demo)
        #expect(summary.activityCount == request.activities.count)
        #expect(summary.lapCount == request.laps.count)
        #expect(summary.wellnessCount == request.wellness.count)
        #expect(summary.dailyLoadCount == 1)
        #expect(summary.raceOverrideCount == 1)
    }

    @Test func refusesWhatIsNotAnExport() {
        #expect(throws: EngineError.self) { try engine.readDataExport("{\"format\":\"x\"}") }
        #expect(throws: EngineError.self) { try engine.readDataExport("not json") }
    }

    /// The profile You edits (`RunnerProfile`, race goal included) goes through onboarding's profile rules and back.
    @Test func roundTripsARunnerProfileThroughTheProfileRules() throws {
        var base = RunnerProfile()
        base.name = "Ada"
        base.birthYear = 1990
        base.vdot = 50.1
        base.raceGoal = ProfileRaceGoal(distanceM: 10_000, date: "2026-12-01", targetTimeSec: 2700)
        let stored = String(decoding: try JSONEncoder().encode(base), as: UTF8.self)
        let entry = try engine.profileEntry(stored: stored)
        #expect(entry.raceDistance == "10k")
        #expect(entry.birthYear == "1990")
        let check = try engine.checkProfile(entry, today: "2026-11-01", base: stored)
        let json = try #require(check.profileJSON)
        #expect(try JSONDecoder().decode(RunnerProfile.self, from: Data(json.utf8)) == base)
    }
}
