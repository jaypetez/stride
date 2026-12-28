import Foundation
import StrideEngine
import Testing

/// The plan builder and the "Lanes and splits" view (IOS-046): plan-visuals.json and plan-builder.json, every case,
/// through the facade. plan-builder.json is Kotlin-generated and Android's `PlanBuilderParityTest` builds the same
/// plans, so a match here means iOS makes and shows the same plan as Android.
@Suite struct PlanBuilderBridgeTests {
    /// A `planView` case whose plan the builder refused.
    struct NotBuilt: Error {
        let name: String
    }

    let engine = StrideEngine.shared

    private func progress(_ c: GoldenCase) throws -> PlanProgress? {
        guard let value = c.input["progress"], !(value is NSNull) else { return nil }
        return try PlanProgress(json: try c.json("progress"))
    }

    private func units(_ c: GoldenCase) throws -> Units {
        let name = try #require(c.string("units"))
        return try #require(Units(rawValue: name))
    }

    @Test func planVisualsGoldenMatches() throws {
        try Golden.replay(
            "plan-visuals.json",
            [
                "workoutGlyph": { c in
                    let options: String? = try c.input["opts"] == nil ? nil : c.json("opts")
                    let glyph = try engine.workoutGlyph(stepsJSON: try c.json("steps"), optionsJSON: options)
                    return try Golden.tree(glyph)
                },
                "seasonStrip": { c in
                    let plan = try TrainingPlan(json: try c.json("plan"))
                    let strip = try engine.seasonStrip(
                        plan, progress: try progress(c), asOf: try #require(c.string("asOf")))
                    return try Golden.tree(strip)
                },
                "weekIntensityVsCaps": { c in
                    let week = try #require(try PlanWeek.list(json: "[\(try c.json("week"))]").first)
                    return try Golden.tree(try engine.weekIntensityVsCaps(week))
                },
                "paceLadder": { c in
                    try Golden.tree(try engine.paceLadder(vdot: try #require(c.double("vdot")), units: try units(c)))
                },
                "planA11ySummary": { c in
                    try engine.planA11ySummary(
                        try TrainingPlan(json: try c.json("plan")), progress: try progress(c),
                        asOf: try #require(c.string("asOf")), units: try units(c))
                },
            ])
    }

    private func build(_ c: GoldenCase) throws -> FormPlanBuild {
        try engine.buildFormPlan(
            try c.decode(PlanFormRequest.self, "request"), context: try c.decode(PlanBuildContext.self, "context"),
            kept: KeptCheckIns(stored: nil))
    }

    @Test func planBuilderGoldenMatches() throws {
        try Golden.replay(
            "plan-builder.json",
            [
                "buildFormPlan": { c in
                    switch try build(c) {
                    case .built(let plan, let validation, let repairs, _):
                        return [
                            "outcome": "built", "valid": validation.valid, "repairs": try Golden.tree(repairs),
                            "plan": try Golden.parse(plan.json),
                        ] as [String: Any]
                    case .invalid(let message):
                        return ["outcome": "invalid", "message": message]
                    case .failed(let message):
                        return ["outcome": "failed", "message": message]
                    }
                },
                "planView": { c in
                    guard case .built(let plan, _, _, _) = try build(c) else {
                        throw NotBuilt(name: c.name)
                    }
                    let imperial = (c.input["imperial"] as? Bool) ?? false
                    let view = try engine.planView(
                        plan, today: try #require(c.string("today")), units: imperial ? .imperial : .metric)
                    return try Golden.tree(view)
                },
            ])
    }

    @Test func formDefaultsFollowTheCalendar() throws {
        let d = try engine.planFormDefaults(today: "2026-12-10")
        #expect(d.planStartDate == "2026-12-14")
        #expect(d.earliestRaceDate == "2026-12-20")
        #expect(d.defaultRaceDate == "2027-03-04")
        #expect(d.minRunDays == 3)
        #expect(d.maxRunDays == 7)
        #expect(d.minBuildWeeks == 4)
        #expect(d.maxBuildWeeks == 16)
        #expect(d.defaultBuildWeeks == 8)
        #expect(throws: EngineError.self) { try engine.planFormDefaults(today: "not a day") }
    }

    @Test func formTextParsesAndPrints() {
        #expect(engine.parseGoalTime("1:45:00") == 6300)
        #expect(engine.parseGoalTime("45") == 2700)
        #expect(engine.parseGoalTime("1:60") == nil)
        #expect(engine.formatGoalTime(6300) == "1:45:00")
        #expect(engine.parseCustomDistance("15,5", units: .metric) == 15_500)
        #expect(engine.parseCustomDistance("200", units: .metric) == nil)
        #expect(engine.formatCustomDistance(15_000, units: .imperial) == "9.3")
        #expect(engine.raceDistance(forMetres: 21_097.5) == .half)
        #expect(engine.raceDistance(forMetres: 15_000) == nil)
        let identity = engine.newPlanIdentity(epochSec: 1_796_904_000, zone: "GMT")
        #expect(identity.planId == "plan-1796904000")
        #expect(identity.createdAt == "2026-12-10T12:00:00Z")
        let evening = engine.newPlanIdentity(epochSec: 1_793_584_800, zone: "America/Los_Angeles")
        #expect(evening.createdAt == "2026-11-01T18:00:00-08:00")
    }

    @Test func theDemoSeasonSeedsTheBuildForm() throws {
        let c = try #require(try Golden.cases("plan-builder.json").first { $0.fn == "buildFormPlan" })
        let context = try c.decode(PlanBuildContext.self, "context")
        let seed = try #require(try engine.fitnessSeed(context.activities, today: context.today))
        #expect(seed.runCount >= 3)
        #expect(!seed.weeklyHoursText.isEmpty)
        #expect(try engine.fitnessSeed([], today: context.today) == nil)
    }
}
