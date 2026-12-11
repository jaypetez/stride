import Foundation
import StrideEngine
import Testing

/// The remaining facade entry points: PMC (pmc.json), plan building and matching, the demo season
/// (demo-season.json) and the coach (coach-facts.json). Every entry point has at least one bridge test.
@Suite struct PlansLoadDemoCoachBridgeTests {
    let engine = StrideEngine.shared

    @Test func pmcGoldenMatches() throws {
        try Golden.replay(
            "pmc.json",
            [
                "buildPmcSeries": { c in
                    try Golden.tree(
                        try engine.pmc(
                            dailyLoads: c.decode([DailyLoad].self, "dailyLoads"),
                            options: c.decode(PmcOptions.self, "options")))
                }
            ], only: ["buildPmcSeries"])
    }

    private func request() -> PlanRequest {
        var r = PlanRequest(
            asOf: "2026-12-30T07:00:00Z", goal: RaceGoal(distance: .tenK, date: "2027-02-28", goalTimeSec: 2520),
            startDate: "2027-01-04", weeks: 8, planId: "bridge")
        r.currentVdot = GivenVdot(vdot: 48, source: .race)
        r.runs = ["2026-12-21", "2026-12-23", "2026-12-25", "2026-12-27", "2026-12-28"].map {
            PlanHistoryRun(date: $0, distanceM: 8000)
        }
        return r
    }

    @Test func buildPlanRoundTripsAndMatches() throws {
        let built = try engine.buildPlan(request())
        #expect(built.validation.valid)
        #expect(built.inputs.vdot == 48)
        #expect(built.inputs.vdotSource == "race")
        #expect(built.plan.weeks.count == 8)
        #expect(built.plan.methodology == "daniels")
        #expect(built.plan.goal.distance == .tenK)

        // The stored JSON reads back to the same plan.
        let stored = try TrainingPlan(json: built.plan.json)
        #expect(try Golden.text(Golden.tree(stored)) == (try Golden.text(Golden.tree(built.plan))))

        // A run on the first planned session's day is matched to it.
        let week = try #require(built.plan.weeks.first)
        let day = try #require(week.days.first { d in d.sessions.contains { $0.type != "rest" } })
        let session = try #require(day.sessions.first)
        let date = try engine.planDayDate(plan: built.plan, week: week, day: day)
        let run = Activity(
            id: "a1", name: "Easy", startDate: "\(date)T07:00:00Z", startDateLocal: "\(date)T07:00:00",
            distance: session.targetDistanceM ?? 8000, movingTime: session.targetDurationSec ?? 2700,
            elapsedTime: session.targetDurationSec ?? 2700)
        let progress = try engine.matchPlan(
            built.plan, request: MatchRequest(activities: [run], asOf: "\(date)T20:00:00Z"))
        let entry = try #require(progress.entries.first { $0.key == "\(date).0" })
        #expect(entry.activityId == "a1")
        #expect(entry.status == .completed)
        #expect(try PlanProgress(json: progress.json).entries == progress.entries)

        let summary = try engine.progressSummary(built.plan, progress: progress, asOf: "\(date)T20:00:00Z")
        #expect(summary.completed == 1)
        #expect(summary.planId == "bridge")
    }

    @Test func demoSeasonMatchesGolden() throws {
        let c = try #require(try Golden.cases("demo-season.json").first)
        let out = try #require(c.output as? [String: Any])
        let goldenActivities = try #require(out["activities"] as? [[String: Any]])
        let season = try engine.demoSeason(
            today: try #require(c.string("today")), seed: Int64(try #require(c.double("seed"))))
        #expect(season.activities.count == goldenActivities.count)
        var failures: [String] = []
        for (a, g) in zip(season.activities, goldenActivities) {
            var summary = g
            summary["laps"] = nil
            summary["streams"] = nil
            summary["route"] = nil
            failures += Golden.diff(summary, try Golden.tree(a.activity), "activity \(a.activity.id)")
            // MAP-004: the route golden is {seq, distanceM, polyline}; the facade carries the polyline.
            let route = g["route"] as? [String: Any]
            let polyline: Any = a.route ?? NSNull()
            failures += Golden.diff(route?["polyline"] ?? NSNull(), polyline, "activity \(a.activity.id) route")
            let laps = try #require(g["laps"] as? [String: Any])
            failures += Golden.diff(laps["count"] ?? NSNull(), a.laps.count, "activity \(a.activity.id) laps")
            if let streams = g["streams"] as? [String: Any], let time = streams["timeSec"] as? [String: Any] {
                failures += Golden.diff(time["count"] ?? NSNull(), a.streams?.timeSec.count ?? -1, "streams count")
                failures += Golden.diff(time["sum"] ?? NSNull(), a.streams?.timeSec.reduce(0, +) ?? -1, "streams sum")
            }
        }
        failures += Golden.diff(out["wellness"] ?? NSNull(), try Golden.tree(season.wellness), "wellness")
        #expect(failures.isEmpty, "\(failures.prefix(20).joined(separator: "\n"))")
    }

    @Test func coachFactsGoldenMatches() throws {
        func units(_ c: GoldenCase) -> Units { c.string("units") == "IMPERIAL" ? .imperial : .metric }
        try Golden.replay(
            "coach-facts.json",
            [
                "checkReplyNumbers": { c in
                    try Golden.tree(
                        try engine.checkReplyNumbers(try #require(c.string("reply")), factsJson: c.json("facts")))
                },
                "buildTrendFacts": { c in
                    try Golden.parse(
                        try engine.coachTrendFacts(inputsJson: c.json("today"), vdot: c.double("vdot"), units: units(c))
                    )
                },
                "buildPlanFacts": { c in
                    let legacy = (c.input["legacy"] as? NSNumber)?.boolValue ?? false
                    let plan = try TrainingPlan(json: EngineFixtures.danielsPlan(c.json("planParams"), legacy: legacy))
                    let vdot = c.input["vdot"] is [String: Any] ? try c.json("vdot") : nil
                    return try Golden.parse(
                        try engine.coachPlanFacts(
                            plan: plan, today: try #require(c.string("today")), units: units(c), vdotJson: vdot,
                            adaptations: (c.input["adaptations"] as? [String]) ?? []))
                },
            ], only: ["checkReplyNumbers", "buildTrendFacts", "buildPlanFacts"])
    }
}
