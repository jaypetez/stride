import Foundation
import StrideEngine
import Testing

/// daniels-paces.json and predictions.json, every case, through the facade (IOS-014).
@Suite struct PacesAndPredictionsBridgeTests {
    let engine = StrideEngine.shared

    @Test func danielsPacesGoldenMatches() throws {
        try Golden.replay(
            "daniels-paces.json",
            [
                "velocityAtVo2": { c in try engine.velocityAtVo2(try #require(c.double("vo2"))) },
                "danielsPaces": { c in try Golden.tree(try engine.paces(vdot: try #require(c.double("vdot")))) },
            ])
    }

    @Test func predictionsGoldenMatches() throws {
        try Golden.replay(
            "predictions.json",
            [
                "riegelTimeSec": { c in
                    try engine.riegelTimeSec(
                        t1Sec: try #require(c.double("t1Sec")), d1M: try #require(c.double("d1M")),
                        d2M: try #require(c.double("d2M")), exponent: c.double("exponent"))
                },
                "predictRaces": { c in try Golden.tree(try engine.predict(try c.decode(PredictionInput.self, "ctx"))) },
                "assessGoal": { c in
                    let goal = try c.decode(RaceGoal?.self, "goal")
                    let predictions = try RacePredictions(json: try c.json("predictions"))
                    return try Golden.tree(try engine.assessGoal(goal, predictions: predictions))
                },
                "goalDistanceM": { c in try engine.goalDistanceM(try c.decode(RaceGoal.self, "goal")) },
            ])
    }

    /// Daniels' Table 5.2 at VDOT 50, read through the facade: optionals (blank splits) arrive as Swift nil.
    @Test func vdot50MatchesTable52() throws {
        let p = try engine.paces(vdot: 50)
        #expect(p.vdot == 50)
        #expect(!p.outOfTable)
        #expect(p.splits.threshold.m400 == 102)
        #expect(p.splits.threshold.m1000 == 255)
        #expect(p.splits.threshold.mile == 411)
        #expect(p.splits.interval.m400 == 94)
        #expect(p.splits.interval.m1000 == 235)
        #expect(p.splits.interval.m1200 == 281)
        #expect(p.splits.interval.mile == nil)
        #expect(p.splits.repetition.m200 == 44)
        #expect(p.splits.repetition.m400 == 88)
        #expect(p.splits.repetition.m600 == nil)
    }

    /// A Kotlin `require` becomes a Swift `throws`, never a crash.
    @Test func nanThrowsInsteadOfCrashing() {
        #expect(throws: EngineError.self) { try engine.paces(vdot: .nan) }
    }

    @Test func badDocumentsThrow() {
        #expect(throws: EngineError.self) { try RacePredictions(json: "{") }
        #expect(throws: EngineError.self) { try TrainingPlan(json: "{}") }
    }

    /// The bridge is cheap enough to call per row.
    @Test func callCost() throws {
        let start = Date()
        for v in stride(from: 30.0, through: 85.0, by: 0.05) { _ = try engine.paces(vdot: v) }
        print("[bridge] 1101 paces(vdot:) calls took \(Int(Date().timeIntervalSince(start) * 1000)) ms")
    }
}
