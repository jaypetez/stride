import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The clock on race day (IOS-143): midnight, a start that is missing, tapped or put right, and a zone that changes on
/// the way to the race.
@MainActor
@Suite("Race day clock", .appCheckInsStayEmpty)
struct RaceClockTests {
    private let race = RaceWeekFixture.raceDate

    /// The model on the demo plan with `startTime`, loaded at `instant`.
    private func loaded(
        _ fixture: TodayFixture.Synced, _ clock: TurnableClock, startTime: String? = nil
    ) async throws -> RaceWeekPageModel {
        try fixture.store.updateRacePlan(raceDate: race) { $0.startTime = startTime }
        let model = RaceWeekFixture.model(fixture, clock)
        await model.load()
        return model
    }

    @Test("At midnight the open page turns into race day, and the next midnight ends it")
    func midnight() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let clock = try TurnableClock("2027-01-30T23:59:59Z")
        let model = try await loaded(fixture, clock, startTime: "09:30")
        #expect(model.state.content?.isRaceDay == false && model.raceClock?.phase == .unset)
        try clock.turn(to: "\(race)T00:00:00Z")
        await model.tick()
        #expect(model.state.content?.isRaceDay == true)
        #expect(model.raceClock?.phase == .before && model.raceClock?.toStartText == "9 h 30 min")
        try clock.turn(to: "2027-02-01T00:00:00Z")
        await model.tick()
        #expect(model.state.content?.page.state.kind == .passed && model.state.content?.ahead == nil)
        #expect(model.raceClock?.phase == .unset)
    }

    @Test("A race started by a tap goes on past midnight until its clock stops")
    func pastMidnight() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try fixture.store.updateRacePlan(raceDate: race) { $0.targetSec = 5_400 }
        let clock = try TurnableClock("\(race)T22:30:00Z")
        let model = try await loaded(fixture, clock)
        await model.save(.start)
        try clock.turn(to: "2027-02-01T00:30:00Z")
        await model.tick()
        #expect(model.state.content?.isRaceDay == true && model.state.content?.day == "2027-02-01")
        #expect(model.raceClock?.phase == .running && model.raceClock?.elapsedText == "2:00:00")
        // Twice the target.
        try clock.turn(to: "2027-02-01T01:30:01Z")
        await model.tick()
        #expect(model.state.content?.page.state.kind == .passed && model.state.content?.ahead == nil)
        #expect(model.raceClock?.phase == .unset)
    }

    @Test("A start put right after midnight keeps the clock, also as the planned start")
    func correctedAfterMidnight() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try fixture.store.updateRacePlan(raceDate: race) { $0.targetSec = 5_400 }
        let clock = try TurnableClock("\(race)T22:30:00Z")
        let model = try await loaded(fixture, clock, startTime: "22:00")
        await model.save(.start)
        try clock.turn(to: "2027-02-01T00:30:00Z")
        await model.tick()
        await model.save(.startTime("22:25"))
        #expect(model.raceClock?.elapsedText == "2:05:00" && model.state.content?.ahead?.startTime == "22:00")
        #expect(try fixture.store.racePlan(raceDate: race)?.startedAt == "\(race)T22:25:00Z")
        await model.save(.undoStart)
        #expect(model.raceClock?.elapsedText == "2:30:00" && model.state.content?.isRaceDay == true)
        #expect(try fixture.store.racePlan(raceDate: race)?.startedAt == "\(race)T22:00:00Z")
    }

    @Test("The planned start picked during the race keeps the clock past midnight")
    func plannedStartPastMidnight() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try fixture.store.updateRacePlan(raceDate: race) { $0.targetSec = 5_400 }
        let clock = try TurnableClock("\(race)T22:34:00Z")
        let model = try await loaded(fixture, clock, startTime: "22:30")
        await model.save(.start)
        try clock.turn(to: "\(race)T22:40:00Z")
        await model.save(.undoStart)
        #expect(model.raceClock?.elapsedText == "10:00")
        try clock.turn(to: "2027-02-01T00:00:00Z")
        await model.tick()
        #expect(model.raceClock?.elapsedText == "1:30:00" && model.state.content?.isRaceDay == true)
    }

    @Test(
        "A check-in after midnight takes the clock away at once",
        arguments: [CheckInSymptom.cardiac, .systemic, .aboveNeck])
    func heldAfterMidnight(_ symptom: CheckInSymptom) async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try fixture.store.updateRacePlan(raceDate: race) { $0.targetSec = 5_400 }
        let clock = try TurnableClock("\(race)T22:30:00Z")
        let checkIns = CheckInStore()
        let model = RaceWeekFixture.model(fixture, clock, checkIns)
        await model.load()
        await model.save(.start)
        try clock.turn(to: "2027-02-01T00:15:00Z")
        await model.tick()
        #expect(model.raceClock?.phase == .running)
        try checkIns.answer(symptom, .real, clock: clock.now)
        await model.load()
        #expect(model.state.content?.ahead == nil && model.raceClock?.phase == .unset)
        #expect(model.state.content?.isStopped == (symptom == .cardiac))
    }

    @Test("The clock counts from the planned start each time it ticks")
    func counts() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let clock = try TurnableClock("\(race)T09:29:59Z")
        let model = try await loaded(fixture, clock, startTime: "09:30")
        #expect(model.raceClock?.phase == .before)
        try clock.turn(to: "\(race)T09:42:00Z")
        await model.tick()
        #expect(model.raceClock?.phase == .running && model.raceClock?.elapsedText == "12:00")
        #expect(model.raceClock?.nextSplit != nil)
        try clock.turn(to: "\(race)T23:00:00Z")
        await model.tick()
        #expect(model.raceClock?.phase == .over && model.raceClock?.elapsedText == nil)
    }

    @Test("After a flight the planned start is the local time of the new place")
    func newZone() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let clock = try TurnableClock("\(race)T12:30:00Z", zone: "Europe/Paris")
        let model = try await loaded(fixture, clock, startTime: "15:00")
        // Half past one in Paris.
        #expect(model.raceClock?.toStartText == "1 h 30 min")
        try clock.turn(to: "\(race)T12:30:00Z", zone: "America/New_York")
        await model.tick()
        // Half past seven in New York.
        #expect(model.state.content?.zone == "America/New_York")
        #expect(model.raceClock?.toStartText == "7 h 30 min")
    }

    @Test("A flight that turns the day changes the page with it")
    func newZoneOnAnotherDay() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let clock = try TurnableClock("2027-01-30T20:00:00Z", zone: "Europe/Paris")
        let model = try await loaded(fixture, clock, startTime: "10:30")
        #expect(model.state.content?.isRaceDay == false)
        try clock.turn(to: "2027-01-30T20:00:00Z", zone: "Pacific/Auckland")
        await model.tick()
        // Nine in the morning of race day in Auckland.
        #expect(model.state.content?.isRaceDay == true && model.raceClock?.toStartText == "1 h 30 min")
    }

    @Test("A start that was tapped is an instant: another zone does not move it")
    func tappedStart() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let clock = try TurnableClock("\(race)T09:31:00Z")
        let model = try await loaded(fixture, clock)
        #expect(await model.save(.start))
        #expect(try fixture.store.racePlan(raceDate: race)?.startedAt == "\(race)T09:31:00Z")
        try clock.turn(to: "\(race)T09:39:00Z", zone: "Europe/Paris")
        await model.tick()
        #expect(model.raceClock?.phase == .running && model.raceClock?.elapsedText == "8:00")
    }

    @Test("Without a start time, or with one that cannot be read, nothing counts, and a tap starts the clock")
    func missingStart() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let clock = try TurnableClock("\(race)T09:00:00Z")
        for time in [nil, "soon"] {
            let model = try await loaded(fixture, clock, startTime: time)
            #expect(model.state.content?.isRaceDay == true && model.raceClock?.phase == .unset)
            #expect(RaceTimes.text(model.state.content?.ahead?.startTime) == nil)
        }
        let model = try await loaded(fixture, clock)
        #expect(await model.save(.start))
        #expect(model.raceClock?.phase == .running)
        #expect(model.raceClock?.elapsedText == "0:00")
    }

    @Test("A wrong start is put right: typed again, or back to the planned one")
    func corrected() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let clock = try TurnableClock("\(race)T09:40:00Z")
        let model = try await loaded(fixture, clock, startTime: "09:30")
        await model.save(.start)
        #expect(model.raceClock?.elapsedText == "0:00" && model.state.content?.ahead?.started == true)
        await model.save(.undoStart)
        #expect(model.raceClock?.elapsedText == "10:00" && model.state.content?.ahead?.started == true)
        await model.save(.start)
        await model.save(.startTime("09:35"))
        #expect(model.raceClock?.elapsedText == "5:00" && model.state.content?.ahead?.started == true)
        // Not yet: a time still to come is a plan again.
        await model.save(.startTime("10:00"))
        #expect(model.raceClock?.phase == .before && model.state.content?.ahead?.started == false)
    }

    @Test("The finish is kept, and the page is then about a race that is over")
    func finished() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let clock = try TurnableClock("\(race)T11:20:00Z")
        let model = try await loaded(fixture, clock, startTime: "09:30")
        #expect(await model.save(.over(.finished)))
        #expect(try fixture.store.racePlan(raceDate: race)?.outcome == "finished")
        #expect(model.state.content?.page.state.kind == .passed && model.state.content?.isRaceDay == false)
    }

    @Test("A change that is not saved says so and changes nothing")
    func notSaved() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let clock = try TurnableClock("\(race)T09:00:00Z")
        struct Full: Error {}
        let context = RaceWeekFixture.context(fixture, clock)
        let model = RaceWeekPageModel(
            source: { try RaceWeekLoader.load(context) }, now: { clock.now }, saving: { _, _ in throw Full() })
        await model.load()
        #expect(await model.save(.start) == false)
        #expect(model.saveFailed && model.failures == 1 && model.starts == 0 && model.raceClock?.phase == .unset)
        await model.load()
        #expect(model.saveFailed, "reading the page again saves nothing")

        // A change made in a form after it was saved: the page no longer says that one was not.
        let sheets = RaceWeekSheets(context: context)
        sheets.pickTime(nil, raceDate: race)
        await sheets.save(sheets.edit)
        #expect(sheets.saves == 1 && !sheets.failed)
        model.formSaved()
        #expect(!model.saveFailed)
    }

    @Test("A start time goes through the picker and back unchanged, whatever the phone's language and zone")
    func times() throws {
        for key in ["00:00", "09:30", "12:00", "23:59"] {
            #expect(RaceTimes.key(try #require(RaceTimes.date(key))) == key)
        }
        #expect(RaceTimes.date("25:99") == nil && RaceTimes.text("soon") == nil && RaceTimes.text(nil) == nil)
        // With or without the first zero, as the system writes it.
        let british = try #require(RaceTimes.text("09:30", locale: Locale(identifier: "en_GB")))
        #expect(["9:30", "09:30"].contains(british))
        let american = try #require(RaceTimes.text("14:05", locale: Locale(identifier: "en_US")))
        #expect(american.hasPrefix("2:05") && american.hasSuffix("PM"))
    }
}
