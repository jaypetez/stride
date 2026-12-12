import Foundation
import StrideEngine
import Testing

/// The coach's facade entries (IOS-051): activity facts against `coach-facts.json`, the trend inputs from stored rows,
/// the "What Stride sends" lines and the shared prompts.
@Suite struct CoachBridgeTests {
    let engine = StrideEngine.shared

    @Test func activityFactsGoldenMatches() throws {
        try Golden.replay(
            "coach-facts.json",
            [
                "buildActivityFacts": { c in
                    let units: Units = c.string("units") == "IMPERIAL" ? .imperial : .metric
                    return try Golden.parse(
                        try engine.coachActivityFacts(
                            activityJson: c.json("activity"), metricsJson: c.json("metrics"), units: units,
                            zone: try #require(c.string("zone"))))
                }
            ], only: ["buildActivityFacts"])
    }

    @Test func activityFactsWithoutMetrics() throws {
        let cases = try Golden.cases("coach-facts.json").filter { $0.fn == "buildActivityFacts" }
        let first = try #require(cases.first)
        let json = try engine.coachActivityFacts(
            activityJson: first.json("activity"), metricsJson: nil, units: .metric, zone: "UTC")
        #expect(json.contains("\"avg_pace\""))
        #expect(!json.contains("\"load\""))
    }

    private let trendRequest = """
        {"today":"2026-11-04",
         "dailyLoads":[{"date":"2026-11-03","load":60,"ctl":40,"atl":52.5,"tsb":-12.5}],
         "activities":[{"localDate":"2026-11-02","sport":"RUN","distanceM":10000,"durationSec":3000,"load":60},
                       {"localDate":"2026-11-01","sport":"RUN","distanceM":8000,"durationSec":2400}]}
        """

    @Test func trendInputsFromStoredRows() throws {
        let inputs = try #require(try engine.coachTrendInputs(requestJson: trendRequest))
        let facts = try engine.coachTrendFacts(inputsJson: inputs, vdot: nil, units: .metric)
        let tree = try #require(try Golden.parse(facts) as? [String: Any])
        let fitness = try #require(tree["fitness"] as? [String: Any])
        #expect(fitness["form_band"] as? String == "Productive")
        let thisWeek = try #require(fitness["this_week"] as? [String: Any])
        #expect((thisWeek["runs"] as? NSNumber)?.intValue == 1)
        #expect(try engine.coachTrendInputs(requestJson: "{\"today\":\"2026-11-04\"}") == nil)
        #expect(throws: EngineError.self) { try engine.coachTrendInputs(requestJson: "{}") }
    }

    @Test func factLinesAndPromptsCarryTheSameFacts() throws {
        let inputs = try #require(try engine.coachTrendInputs(requestJson: trendRequest))
        let facts = try engine.coachTrendFacts(inputsJson: inputs, vdot: 48.27, units: .metric)
        let lines = try engine.coachFactLines(factsJson: facts)
        #expect(lines.map(\.key) == ["date", "ctl", "atl", "tsb", "acwr", "this_week", "last_week", "vdot"])
        #expect(lines.first { $0.key == "tsb" }?.values == ["-12.5", "Productive"])
        let prompt = try engine.coachUserPrompt(factsJson: facts)
        #expect(prompt.hasPrefix("FACTS:\n\(facts)\n\n"))
        #expect(engine.coachSystemPrompt.hasPrefix("You are Stride's running coach."))
        #expect(engine.coachDisclaimer.hasPrefix("Stride is for informational and educational purposes only"))
        #expect(throws: EngineError.self) { try engine.coachFactLines(factsJson: "not json") }
    }
}
