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
            kept: KeptCheckIns(stored: nil), log: noDays)
    }

    @Test func planBuilderGoldenMatches() throws {
        try Golden.replay(
            "plan-builder.json",
            [
                "buildFormPlan": { c in
                    switch try build(c) {
                    case .built(let plan, let validation, let repairs, _, _):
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
                    guard case .built(let plan, _, _, _, _) = try build(c) else {
                        throw NotBuilt(name: c.name)
                    }
                    let imperial = (c.input["imperial"] as? Bool) ?? false
                    let view = try engine.planView(
                        plan, today: try #require(c.string("today")), units: imperial ? .imperial : .metric)
                    return try Golden.tree(view)
                },
                "formPreview": { c in
                    let imperial = (c.input["imperial"] as? Bool) ?? false
                    let preview = try engine.planFormPreview(
                        try c.decode(PlanFormRequest.self, "request"),
                        context: try c.decode(PlanBuildContext.self, "context"),
                        kept: KeptCheckIns(stored: c.string("kept")), log: noDays,
                        rows: try c.decode(PlanAdaptRows.self, "rows"), zone: "UTC",
                        units: imperial ? .imperial : .metric)
                    return try preview.map { try Golden.tree($0) } ?? NSNull()
                },
            ])
    }

    /// Whole weeks that end on race day, and the Monday a build starts on.
    @Test func formLength() throws {
        let race = try engine.planFormLength(raceDate: "2027-03-10", weeks: 8, today: "2026-12-10")
        #expect(race == PlanFormLength(weeks: 12, startDate: "2026-12-17"))
        let build = try engine.planFormLength(raceDate: nil, weeks: 6, today: "2026-12-10")
        #expect(build == PlanFormLength(weeks: 6, startDate: "2026-12-14"))
    }

    /// Nothing is known of the days of earlier plans.
    private let noDays = PlanDayLog(stored: nil)

    /// Four weeks of 70 km before Monday 2026-12-14, and a marathon with longer long runs asked for (#1219).
    /// Fast enough for them: at 5:30 per km, 28 km would take over 3 hours (core:shared's `KeptAnswerLongRunsTest`).
    private var longRuns: (request: PlanFormRequest, context: PlanBuildContext) {
        let days: [(String, Double)] = [
            ("11-17", 17.5), ("11-19", 17.5), ("11-20", 14), ("11-22", 21), ("11-24", 17.5), ("11-26", 17.5),
            ("11-27", 14), ("11-29", 21), ("12-01", 17.5), ("12-03", 17.5), ("12-04", 14), ("12-06", 21),
            ("12-08", 17.5), ("12-10", 17.5), ("12-11", 14), ("12-13", 21),
        ]
        let rows = days.map { day, km in
            PlanActivityRow(
                id: day, localDate: "2026-\(day)", sport: "RUN", distanceM: km * 1000, durationSec: km * 285)
        }
        return (
            PlanFormRequest(
                distance: .marathon, raceDate: "2027-04-18", preferences: PlanPreferences(extraLongRuns: true)),
            PlanBuildContext(
                today: "2026-12-13", createdAt: "2026-12-13T08:00:00Z", planId: "p", activities: rows)
        )
    }

    /// Pain that is over holds no day, but no longer long run comes within 14 days of it, as on Android.
    @Test func longerLongRunsWaitAfterAKeptPainAnswer() throws {
        let form = longRuns
        func build(_ kept: KeptCheckIns, replacing old: TrainingPlan? = nil) throws -> TrainingPlan {
            guard
                case .built(let plan, _, _, _, _) = try engine.buildFormPlan(
                    form.request, context: form.context, kept: kept, replacing: old, log: noDays)
            else { throw NotBuilt(name: "longer long runs") }
            return plan
        }
        let none = KeptCheckIns(stored: nil)
        let sore = try engine.painAnswered(
            none, report: PainReport(area: .knee, severity: .moderate, changesStride: false), today: "2026-12-10",
            plans: []
        ).kept
        let fine = try engine.painAnswered(
            sore, report: PainReport(area: .knee, severity: .none, changesStride: false), today: "2026-12-12",
            plans: []
        ).kept
        let plan = try build(none)
        #expect(plan.weeks.contains { $0.extraLongRun == true })
        #expect(!plan.json.contains("longRunsNotUntil"))
        for old in [nil, plan] {
            #expect(try build(fine, replacing: old).json.contains("\"longRunsNotUntil\":\"2026-12-24\""))
        }
        // The plan already saved learns it too, from the loop that runs after every sync.
        let request = PlanAdaptRequest(
            stateJson: nil, rows: PlanAdaptRows(), today: "2026-12-13", now: "2026-12-13T12:00:00Z", zone: "UTC",
            kept: fine)
        #expect(try engine.adaptPlan(plan, request: request).stateJson.contains("\"easedUntil\":\"2026-12-10\""))
        // Also when the loop ran before that answer on the same day; once stored there is nothing new.
        func again(_ state: String?, _ kept: KeptCheckIns) throws -> PlanAdaptDecision {
            try engine.adaptPlan(
                plan,
                request: PlanAdaptRequest(
                    stateJson: state, rows: PlanAdaptRows(), today: "2026-12-13", now: "2026-12-13T12:00:00Z",
                    zone: "UTC", kept: kept))
        }
        let checked = try again(nil, none)
        let told = try again(checked.stateJson, fine)
        #expect(told.logChanged)
        #expect(told.stateJson.contains("\"easedUntil\":\"2026-12-10\""))
        #expect(try !again(told.stateJson, fine).logChanged)
    }

    /// Two planned runs in a row that did not happen are a break: no longer long run comes within 14 days of them (#1219).
    @Test func longerLongRunsWaitForTheLoggedDays() throws {
        let form = longRuns
        var context = form.context
        context.activities.removeAll { $0.localDate == "2026-12-10" }
        let missed = PlanDayLog(
            stored: """
                {"days":[{"date":"2026-12-09","missed":1,"open":0},{"date":"2026-12-10","missed":1,"open":0}]}
                """)
        func wait(_ log: PlanDayLog) throws -> Bool {
            guard
                case .built(let plan, _, _, _, _) = try engine.buildFormPlan(
                    form.request, context: context, kept: KeptCheckIns(stored: nil), log: log)
            else { throw NotBuilt(name: "after two missed runs") }
            return plan.json.contains("\"longRunsNotUntil\":\"2026-12-24\"")
        }
        #expect(try !wait(noDays))
        #expect(try wait(missed))
    }

    /// A deleted plan comes back whole; after an illness its state knows of, not with a longer long run too soon.
    @Test func aPlanBroughtBackKeepsItsWait() throws {
        let form = longRuns
        let none = KeptCheckIns(stored: nil)
        guard
            case .built(let plan, _, _, _, _) = try engine.buildFormPlan(
                form.request, context: form.context, kept: none, log: noDays)
        else { throw NotBuilt(name: "a plan to bring back") }
        func back(_ state: String?) throws -> (plan: TrainingPlan, stateJson: String)? {
            try engine.broughtBack(
                plan,
                request: PlanAdaptRequest(
                    stateJson: state, rows: PlanAdaptRows(), today: "2026-12-13", now: "2026-12-13T12:00:00Z",
                    zone: "UTC", kept: none))
        }
        let first = try #require(plan.weeks.first { $0.extraLongRun == true }?.weekNumber)
        let sick = #"{"adaptation":{"easedUntil":"2027-01-31"}}"#
        let waits = try #require(try back(sick))
        #expect(waits.plan.json.contains("longRunsNotUntil"))
        #expect(waits.plan.weeks.first { $0.weekNumber == first }?.extraLongRun != true)
        #expect(waits.stateJson.contains(#""easedUntil":"2027-01-31""#))
    }

    /// Only the longer long runs are left of a deleted plan; the next plan has none beside the last of them (#1219).
    @Test func aDeletedPlanLeavesItsLongerLongRuns() throws {
        let form = longRuns
        let none = KeptCheckIns(stored: nil)
        func build(deleted: TrainingPlan?) throws -> TrainingPlan {
            guard
                case .built(let plan, _, _, _, _) = try engine.buildFormPlan(
                    form.request, context: form.context, kept: none, deleted: deleted, log: noDays)
            else { throw NotBuilt(name: "after a deleted plan") }
            return plan
        }
        let old = try TrainingPlan(json: PlanSamples.beforeSunday13December)
        let left = try #require(engine.longerLongRunsOnly(old))
        #expect(left.weeks.map(\.weekNumber) == [9])
        #expect(!left.json.contains("knee"))
        let next = try build(deleted: left)
        #expect(next.json.contains("\"longRunsNotUntil\":\"2026-12-21\""))
        #expect(try #require(next.weeks.first?.targetDistanceKm) <= 70 * 0.905)
        #expect(engine.longerLongRunsOnly(try build(deleted: nil)) != nil)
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

/// A plan as the store holds one: week 9 has a longer long run of 28 km on Sunday 13 December 2026, in 70 km.
private enum PlanSamples {
    static let beforeSunday13December = """
        {"id":"old","createdAt":"2026-10-11T08:00:00Z","goal":{"distance":"marathon"},"startDate":"2026-10-12",
        "methodology":"daniels","replanReason":"knee pain","weeks":[
        {"weekNumber":8,"phase":"build","focus":"","days":[{"day":7,"date":"2026-12-06","sessions":[]}]},
        {"weekNumber":9,"phase":"build","focus":"knee pain","extraLongRun":true,"days":[
        {"day":2,"date":"2026-12-08","sessions":[
        {"type":"easy","title":"Easy","description":"","rationale":"","targetDistanceM":42000}]},
        {"day":7,"date":"2026-12-13","sessions":[
        {"type":"long","title":"Long","description":"","rationale":"knee pain","targetDistanceM":28000}]}]}]}
        """
}
