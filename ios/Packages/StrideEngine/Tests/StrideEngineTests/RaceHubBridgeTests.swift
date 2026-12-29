import Foundation
import StrideEngine
import Testing

/// The race page through the facade (IOS-140): race-hub.json, over the plan and rows of today-day.json's fixture.
@Suite struct RaceHubBridgeTests {
    let engine = StrideEngine.shared
    let none = KeptCheckIns(stored: nil)
    let raceDay = "2027-01-31"

    func kept(_ steps: [DayBridgeTests.Step]) throws -> KeptCheckIns {
        try steps.reduce(none) { was, step in
            switch step.do {
            case "illness":
                let name = try #require(step.symptom)
                let symptom = try #require(CheckInSymptom(rawValue: name.uppercased()))
                return try engine.illnessAnswered(was, symptom: symptom, today: step.today, at: 0)
            case "pain":
                let report = try #require(step.report)
                return try engine.painAnswered(was, report: report, today: step.today, plans: []).kept
            default:
                let stored: String = try #require(step.stored)
                return KeptCheckIns(stored: stored)
            }
        }
    }

    /// The day of a case of race-hub.json or race-pages.json.
    func day(_ c: GoldenCase, _ fixture: DayBridgeTests.Fixture) throws -> EngineDay {
        var request = fixture.request(try #require(c.string("today")))
        request.zone = try #require(c.string("zone"))
        request.now = try #require(c.string("now"))
        if c.input["racePlan"] != nil { request.racePlan = try c.decode(RacePlanInputs.self, "racePlan") }
        let answered = try self.kept(try c.decode([DayBridgeTests.Step].self, "steps"))
        return engine.day(
            request, plan: try plan(of: c, fixture),
            kept: KeptCheckIns(stored: answered.stored),
            units: c.input["imperial"] as? Bool == true ? .imperial : .metric)
    }

    /// The fixture's plan; with a `goal` in the case, for that race, which takes no time from the plan's own (Kotlin
    /// `RacePageCases.planOf`).
    private func plan(of c: GoldenCase, _ fixture: DayBridgeTests.Fixture) throws -> TrainingPlan? {
        guard c.input["plan"] as? Bool == true else { return nil }
        guard let goal = c.input["goal"] as? [String: Any] else { return fixture.plan }
        let data = Data(fixture.plan.json.utf8)
        var plan = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        plan["goal"] = goal
        let weeks = try #require(plan["weeks"] as? [[String: Any]])
        plan["weeks"] = weeks.map { week in
            Self.changed(week, "days") { day in
                Self.changed(day, "sessions") { session in
                    session["type"] as? String == "race"
                        ? session.filter { $0.key != "targetDurationSec" } : session
                }
            }
        }
        return try TrainingPlan(json: try Golden.text(plan))
    }

    private static func changed(
        _ object: [String: Any], _ key: String, _ change: ([String: Any]) -> [String: Any]
    ) -> [String: Any] {
        var object = object
        object[key] = (object[key] as? [[String: Any]])?.map(change)
        return object
    }

    @Test func raceHubGoldenMatches() throws {
        let fixture = try DayBridgeTests.Fixture()
        let checked = try Golden.replay(
            "race-hub.json",
            [
                "racePage": { c in
                    let page = try self.day(c, fixture).racePage(try c.decode(RaceEntries.self, "entries"))
                    return try Golden.tree(page)
                }
            ])
        #expect(checked == 25)
    }

    /// A stop is a stop here too: on race day, after a restart, with another plan and after the race.
    @Test func aStopHasNoTarget() throws {
        let fixture = try DayBridgeTests.Fixture()
        let heart = try engine.illnessAnswered(none, symptom: .cardiac, today: "2026-12-10", at: 0)
        let other = try TrainingPlan(json: fixture.plan.json.replacingOccurrences(of: "coach-facts", with: "another"))
        for stored in [heart.stored, "not a check-in"] {
            for plan in [fixture.plan, other] {
                for today in ["2026-12-10", raceDay] {
                    let page = engine.day(
                        fixture.request(today), plan: plan, kept: KeptCheckIns(stored: stored), units: .metric
                    ).racePage(RaceEntries(hasHealthFlags: false))
                    #expect(page.kind == .halted && page.ahead == nil && !page.messages.isEmpty)
                }
            }
        }
    }

    /// Without a plan every page about the race still has the stop, and no way to make a plan.
    @Test func aStopWithoutAPlan() throws {
        let fixture = try DayBridgeTests.Fixture()
        let heart = try engine.illnessAnswered(none, symptom: .cardiac, today: "2026-12-10", at: 0)
        let day = engine.day(
            fixture.request("2026-12-10"), plan: nil, kept: KeptCheckIns(stored: heart.stored), units: .metric)
        let entries = RaceEntries(hasHealthFlags: false)
        let page = day.racePage(entries)
        #expect(page.kind == .halted && !page.hasPlan && !page.messages.isEmpty)
        #expect(day.pacingPage(entries).state.kind == .halted && day.raceWeek(entries).page.state.kind == .halted)
        #expect(day.fuelPage(entries).messages == page.messages)
    }

    /// What cannot be read is a stop, and quotes nothing.
    @Test func whatCannotBeReadHasNoTarget() throws {
        let fixture = try DayBridgeTests.Fixture()
        var request = fixture.request("2026-12-10")
        request.stateJson = #"{"adaptation":"Knee pain check-in"}"#
        let page = engine.day(request, plan: fixture.plan, kept: none, units: .metric)
            .racePage(RaceEntries(hasHealthFlags: false))
        #expect(page.kind == .halted && page.ahead == nil && page.messages.count == 1)
        #expect(!page.messages[0].lowercased().contains("pain"))
    }
}
