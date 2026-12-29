import Foundation
import Testing

@testable import StrideEngine

/// Plan → Paces (IOS-127) through the facade: the paces, the weather and the time-trial form as core:shared writes them, and
/// the engine's own heat table and predictions with time trials.
@Suite("Plan paces bridge")
struct PlanPacesBridgeTests {
    private let engine = StrideEngine.shared

    private func units(_ c: GoldenCase) -> Units { c.input["imperial"] as? Bool == true ? .imperial : .metric }

    @Test func planPacesGoldenMatches() throws {
        let checked = try Golden.replay(
            "plan-paces.json",
            [
                "planPaces": { c in
                    let weather = try c.decode(ExpectedConditions?.self, "conditions")
                    let vdot = try #require(c.double("vdot"))
                    return try Golden.tree(try engine.planPaces(vdot: vdot, units: units(c), weather: weather))
                },
                "movedConditions": { c in
                    let warmer = Int(try #require(c.double("warmer")))
                    let damper = Int(try #require(c.double("damper")))
                    let moved = try engine.moved(try engine.startConditions(), warmer: warmer, damper: damper)
                    return try Golden.tree(moved)
                },
                "checkTrial": { c in
                    let draft = try c.decode(TimeTrialDraft.self, "draft")
                    let today = try #require(c.string("today"))
                    return try Golden.tree(try engine.check(draft, today: today, units: units(c)))
                },
                "trialDraft": { c in
                    let trial = try c.decode(TimeTrial.self, "trial")
                    let today = try #require(c.string("today"))
                    return try Golden.tree(try engine.timeTrialDraft(trial, today: today, units: units(c)))
                },
                "trialText": { c in
                    try Golden.tree(try engine.text(of: try c.decode(TimeTrial.self, "trial"), units: units(c)))
                },
                "trialDistances": { _ in try Golden.tree(try engine.timeTrialDistances()) },
            ])
        #expect(checked > 30)
    }

    @Test func heatGoldenMatches() throws {
        // The other functions of the file work on a workout, which the app does not adjust.
        try Golden.replay(
            "heat.json",
            [
                "heatAdjustmentPct": { c in
                    let temp = try #require(c.double("tempC"))
                    let dew = try #require(c.double("dewPointC"))
                    return try Golden.parse(try engine.heatAdjustmentJSON(tempC: temp, dewPointC: dew))
                },
                "heatAdjustPace": { c in
                    let pace = try #require(c.double("paceSecPerKm"))
                    let temp = try #require(c.double("tempC"))
                    let dew = try #require(c.double("dewPointC"))
                    return try Golden.parse(try engine.heatPaceJSON(secPerKm: pace, tempC: temp, dewPointC: dew))
                },
            ], only: ["heatAdjustmentPct", "heatAdjustPace"])
    }

    @Test func predictionsWithTimeTrialsGoldenMatches() throws {
        try Golden.replay(
            "predictions-time-trials.json",
            ["predictRaces": { c in try Golden.tree(try engine.predict(try c.decode(PredictionInput.self, "ctx"))) }])
    }

    /// A typed distance left empty is refused: the engine never falls back to its usual one.
    @Test func anEmptyDistanceIsRefused() throws {
        var draft = try engine.timeTrialDraft(today: "2026-11-25", units: .metric)
        #expect(draft.distanceM == 5000)
        draft.distanceM = nil
        draft.time = "21:50"
        #expect(try engine.check(draft, today: "2026-11-25", units: .metric).problem == .distance)
        let degrees = engine.timeTrialTemperatures()
        #expect(degrees.range.contains(degrees.start))
        #expect(engine.temperatureText(celsius: 24, units: .imperial) == "75 °F")
    }
}
