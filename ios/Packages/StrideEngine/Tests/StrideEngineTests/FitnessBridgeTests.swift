import Foundation
import StrideEngine
import Testing

/// The Fitness screen (IOS-044): the synced demo season through `fitnessSession` reproduces fitness-screen.json, the
/// screen core:shared builds from the same rows (and Android's InsightsRepository computes with the same functions).
@Suite struct FitnessBridgeTests {
    let engine = StrideEngine.shared

    /// The request fitness-screen.json was built from: the demo season, plus sync-recompute.json's daily loads, race
    /// results, recalibrated profile anchors and saved plan.
    func syncedSession(today: String, zone: String) throws -> FitnessSession {
        let sync = try #require(try Golden.cases("sync-recompute.json").first)
        let output = try #require(sync.output as? [String: Any])
        let loads = try #require(output["dailyLoads"] as? [[String: Any]])
        let dailyLoads = try loads.map { row in
            StoredDailyLoad(
                date: try #require(row["date"] as? String), load: try #require(row["load"] as? Double),
                ctl: try #require(row["ctl"] as? Double), atl: try #require(row["atl"] as? Double),
                tsb: try #require(row["tsb"] as? Double), acwr: row["acwr"] as? Double)
        }
        var profile = RunnerProfile()
        if let anchors = output["profileAnchors"] as? [String: Any] {
            profile.vdot = anchors["vdot"] as? Double
            profile.thresholdPaceSecPerKm = anchors["thresholdPaceSecPerKm"] as? Double
            profile.anchorsUpdatedAt = anchors["anchorsUpdatedAt"] as? String
        }
        let raceRows = try #require(output["raceResults"] as? [[String: Any]])
        let races = try JSONDecoder().decode([StoredRaceResult].self, from: Data(try Golden.text(raceRows).utf8))
        let plan = try TrainingPlan(json: try sync.json("plan"))
        let season = try engine.demoSeason(today: today)
        let session = try engine.fitnessSession(
            FitnessRequest(
                activities: season.activities.map(\.activity), profile: profile, dailyLoads: dailyLoads,
                wellness: season.wellness.map { RestingHrReading(date: $0.date, restingHr: $0.restingHr) },
                today: today, zone: zone, raceResults: races),
            plan: plan)
        let streams = Dictionary(
            season.activities.compactMap(\.streams).map { ($0.activityId, $0) },
            uniquingKeysWith: { first, _ in first })
        for id in session.zoneRunIds {
            if let s = streams[id] { session.addStreams(SyncBridgeTests.float32(s)) }
        }
        return session
    }

    @Test func fitnessScreenGoldenMatches() throws {
        let first = try #require(try Golden.cases("fitness-screen.json").first)
        let session = try syncedSession(
            today: try #require(first.string("today")), zone: try #require(first.string("zone")))
        #expect(session.hasActivities)
        let checked = try Golden.replay(
            "fitness-screen.json",
            [
                "fitnessScreen": { c in
                    let imperial = (c.input["imperial"] as? Bool) ?? false
                    return try Golden.tree(try session.screen(range: c.string("range"), imperial: imperial))
                }
            ])
        #expect(checked == 2)
    }

    /// The VDOT card (IOS-045) for the demo season: the step history, the plan's half-marathon goal with its band to
    /// race day, and the four fused estimates, as Android's VdotCard shows them.
    @Test func theVdotCardHasTheHistoryTheGoalAndTheEstimates() throws {
        let first = try #require(try Golden.cases("fitness-screen.json").first)
        let session = try syncedSession(
            today: try #require(first.string("today")), zone: try #require(first.string("zone")))
        let card = try #require(try session.screen(range: nil, imperial: false).vdot)
        #expect(card.currentVdotText != nil)
        let progression = try #require(card.progression)
        let chart = try #require(progression.chart)
        #expect(!progression.steps.isEmpty)
        #expect(progression.goal?.race == "half")
        #expect(progression.prediction != nil)
        #expect(!progression.band.isEmpty && chart.band.count == progression.band.count)
        #expect(chart.goalVdot != nil)
        #expect(chart.stepLine.last?.day == chart.todayDay)
        #expect(chart.marks.contains { $0.mark == "used" })
        #expect(card.predictions.map(\.race) == ["5k", "10k", "half", "marathon"])
    }

    @Test func anEmptyDatabaseHasNoCards() throws {
        let session = try engine.fitnessSession(
            FitnessRequest(
                activities: [], profile: RunnerProfile(), dailyLoads: [], wellness: [], today: "2026-12-10",
                zone: "UTC"))
        let screen = try session.screen(range: nil, imperial: false)
        #expect(!session.hasActivities)
        #expect(screen.noPmc)
        #expect(screen.range == "THREE_MONTHS")
        #expect(screen.pmc == nil && screen.acwr == nil && screen.intensity == nil && screen.zones == nil)
        #expect(screen.vdot == nil)
        #expect(screen.ranges.map(\.days) == [42, 91, 182, 365])
    }

    @Test func formatNumberPrintsAsAndroidDoes() throws {
        #expect(try engine.formatNumber(2.675, decimals: 2) == "2.68")
        #expect(try engine.formatNumber(48.44, decimals: 1) == "48.4")
        #expect(try engine.formatNumber(-0.04, decimals: 1) == "-0.0")
        #expect(throws: EngineError.self) { try engine.formatNumber(1, decimals: -1) }
    }
}
