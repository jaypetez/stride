import Foundation
import Testing

@testable import StrideEngine

/// Pacing, race week and fuel through the facade (IOS-140): race-pages.json over the days of race-hub.json, and the engine's
/// own goldens for the rules under them.
@Suite struct RacePagesBridgeTests {
    let engine = StrideEngine.shared
    let days = RaceHubBridgeTests()

    private func entries(_ c: GoldenCase) throws -> RaceEntries { try c.decode(RaceEntries.self, "entries") }

    private func int(_ c: GoldenCase, _ key: String) throws -> Int { Int(try #require(c.double(key))) }

    @Test func racePagesGoldenMatches() throws {
        let fixture = try DayBridgeTests.Fixture()
        let checked = try Golden.replay(
            "race-pages.json",
            [
                "pacingPage": { c in try Golden.tree(try days.day(c, fixture).pacingPage(try entries(c))) },
                "raceWeek": { c in try Golden.tree(try days.day(c, fixture).raceWeek(try entries(c)).page) },
                "raceClock": { c in
                    let clock = try days.day(c, fixture).raceWeek(try entries(c)).clock(
                        epochSec: Int64(try int(c, "at")))
                    return try Golden.tree(clock)
                },
                "fuelPage": { c in try Golden.tree(try days.day(c, fixture).fuelPage(try entries(c))) },
                "runFuel": { c in
                    let run = Int64(try int(c, "activityId"))
                    return try Golden.tree(try days.day(c, fixture).runFuel(try entries(c), activityId: run))
                },
                "course": { c in
                    let gpx = Data(try #require(c.string("gpx")).utf8)
                    let metres = try #require(c.double("distanceM"))
                    return try Golden.tree(engine.course(gpx: gpx, distanceM: metres, units: .metric))
                },
                "reworded": { c in
                    let item = try c.decode(RaceChecklistEdit.self, "item")
                    let days = try int(c, "daysBefore")
                    return try Golden.tree(try engine.reworded(item, text: c.string("text"), daysBefore: days))
                },
                "ownItem": { c in
                    let id = try #require(c.string("newId"))
                    let text = try #require(c.string("text"))
                    return try Golden.tree(
                        try engine.ownItem(newId: id, text: text, daysBefore: try int(c, "daysBefore")))
                },
                "product": { c in
                    let grams = try #require(c.double("carbsG"))
                    let name = try #require(c.string("name"))
                    return try Golden.tree(try engine.fuelProduct(id: "gel", name: name, carbsG: grams))
                },
                "rate": { c in try Golden.tree(engine.fuelRate(c.double("gPerHour"))) },
                "stepped": { c in
                    let inputs = try c.decode(RacePlanInputs.self, "inputs")
                    let minutes = try int(c, "minutes")
                    return try Golden.tree(try engine.stepped(inputs, minutes: minutes, shownSec: c.double("shownSec")))
                },
                "startingAt": { c in
                    let inputs = try c.decode(RacePlanInputs.self, "inputs")
                    let time = try #require(c.string("time"))
                    let zoneName = try #require(c.string("zone"))
                    let zone = try #require(TimeZone(identifier: zoneName))
                    return try Golden.tree(
                        try engine.starting(inputs, at: time, epochSec: Int64(try int(c, "at")), zone: zone))
                },
                "logged": { c in
                    let draft = try c.decode(FuelLogDraft.self, "draft")
                    let comfort = try c.decode(StomachComfort.self, "comfort")
                    return try Golden.tree(try engine.logged(draft, comfort: comfort, takenG: c.double("takenG")))
                },
                "logEntry": { c in
                    try Golden.tree(try engine.fuelLogEntry(try c.decode(FuelLogEntry.self, "entry")))
                },
            ])
        #expect(checked == 87)
    }

    /// The rules under the pages, as the TypeScript engine has them.
    @Test func pacingGoldenMatches() throws {
        try Golden.replay(
            "pacing.json",
            [
                "pacingPlan": engineOutput, "pacingInputError": engineOutput, "resampleProfile": engineOutput,
                "parseGpxProfile": engineOutput, "raceDayReadiness": engineOutput,
            ])
    }

    @Test func raceWeekGoldenMatches() throws {
        try Golden.replay("race-week.json", ["RACE_CHECKLIST": engineOutput, "raceWeekView": engineOutput])
    }

    @Test func recoveryGoldenMatches() throws {
        try Golden.replay(
            "recovery.json",
            [
                "recoveryBlockDays": engineOutput, "usualWeeklyMinutes": engineOutput, "recoveryBlock": engineOutput,
                "validateRecoveryBlock": engineOutput, "recoveryConflicts": engineOutput,
            ])
    }

    @Test func fuellingGoldenMatches() throws {
        try Golden.replay(
            "fuelling.json",
            [
                "carbRange": engineOutput, "fuelVisibility": engineOutput, "gutTrainingPlan": engineOutput,
                "toleratedGPerHour": engineOutput, "practiceLimitGPerHour": engineOutput, "raceFuel": engineOutput,
                "fuelSchedule": engineOutput, "sweatLoss": engineOutput, "hydrationGuide": engineOutput,
                "planFuelRuns": engineOutput, "planRaceMinutes": engineOutput,
            ])
    }

    private struct Evidence: Decodable {
        let confidence: String
        let prediction: CockpitPrediction
    }

    /// The models as the pages read them.
    @Test func raceModelGoldensMatch() throws {
        func output(_ c: GoldenCase) throws -> Data {
            Data(try EngineFixtures.raceOutput(c.fn, try Golden.text(["name": c.name])).utf8)
        }
        try Golden.replay(
            "race-cockpit.json",
            ["raceCockpit": { c in try Golden.tree(try JSONDecoder().decode(RaceCockpit.self, from: output(c))) }])
        try Golden.replay(
            "race-day.json",
            ["raceDay": { c in try Golden.tree(try JSONDecoder().decode(RaceDayModel.self, from: output(c))) }])
        try Golden.replay(
            "race-evidence.json",
            [
                "racePrediction": { c in
                    let evidence = try JSONDecoder().decode(Evidence.self, from: output(c))
                    let shown = evidence.prediction
                    return [
                        "confidence": evidence.confidence, "rangeText": shown.rangeText,
                        "basisText": shown.basisText,
                        "evidenceText": shown.evidenceText.map { $0 as Any } ?? NSNull(),
                    ]
                }
            ])
    }

    private func engineOutput(_ c: GoldenCase) throws -> Any {
        try Golden.parse(try EngineFixtures.raceOutput(c.fn, try Golden.text(c.input)))
    }

    /// While training is stopped every page has only the stop: on race day, after a restart and with another plan.
    @Test func aStopHasNoNumbersOnAnyPage() throws {
        let fixture = try DayBridgeTests.Fixture()
        let heart = try engine.illnessAnswered(days.none, symptom: .cardiac, today: "2026-12-10", at: 0)
        let other = try TrainingPlan(json: fixture.plan.json.replacingOccurrences(of: "coach-facts", with: "another"))
        let product = FuelProduct(id: "gel", name: "Gel", carbsG: 25)
        let entered = RaceEntries(hasHealthFlags: false, products: [product], gPerHour: 45)
        for stored in [heart.stored, "not a check-in"] {
            for plan in [fixture.plan, other] {
                var request = fixture.request(days.raceDay)
                request.racePlan = RacePlanInputs(raceDate: days.raceDay)
                request.racePlan?.startTime = "09:30"
                let day = engine.day(request, plan: plan, kept: KeptCheckIns(stored: stored), units: .metric)
                let pacing = day.pacingPage(entered)
                #expect(pacing.state.kind == .halted && pacing.ahead == nil && !pacing.state.messages.isEmpty)
                let week = day.raceWeek(entered)
                #expect(week.page.state.kind == .halted && week.page.ahead == nil)
                #expect(week.clock(epochSec: 1_801_388_520) == .unset)
                let fuel = day.fuelPage(entered)
                #expect(fuel.kind == .halted && fuel.amounts == nil && !fuel.messages.isEmpty)
            }
        }
    }

    /// A file that is too large is refused before it is read, and one that is no text does not crash.
    @Test func aCourseFileThatCannotBeRead() {
        let large = engine.course(gpx: nil, distanceM: 10_000, units: .metric)
        #expect(large.course == nil && large.problem == "The GPX file is too large.")
        let bytes = engine.course(gpx: Data([0xFF, 0x00, 0xFE]), distanceM: 10_000, units: .metric)
        #expect(bytes.course == nil && bytes.problem != nil)
        #expect(engine.maxCourseBytes > 1_000_000)
    }

    /// While a check-in holds the race the runner cannot confirm an amount they do not see, and none is lost.
    @Test func aHiddenAmountIsAskedFor() throws {
        let json = #"{"run":{"date":"2026-12-06","durationMin":100,"activityId":7},"plannedG":50,"plannedHidden":true}"#
        let draft = try JSONDecoder().decode(FuelLogDraft.self, from: Data(json.utf8))
        #expect(draft.shownG == nil)
        #expect(throws: EngineError.self) { try engine.logged(draft, comfort: .good) }
        let entry = try engine.logged(draft, comfort: .good, takenG: 20)
        #expect(entry.plannedG == 50 && entry.takenG == 20)
    }

    @Test func theChecklistKnowsItsOwnItems() {
        #expect(engine.isOwnItem("own-1") && !engine.isOwnItem(engine.pacePlanItem))
        #expect(engine.raceMinute(130) == "2 h 10 min")
    }
}
