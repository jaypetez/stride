import Foundation
import StrideEngine
import Testing

/// The days after the race through the facade (IOS-144): after-race.json, over the days of race-hub.json's fixture.
@Suite struct AfterRaceBridgeTests {
    let days = RaceHubBridgeTests()

    @Test func afterRaceGoldenMatches() throws {
        let fixture = try DayBridgeTests.Fixture()
        let checked = try Golden.replay(
            "after-race.json",
            [
                "afterRace": { c in
                    let page = try days.day(c, fixture).afterRace(try c.decode(RaceEntries.self, "entries"))
                    return try Golden.tree(try #require(page))
                }
            ])
        #expect(checked == 22)
    }

    /// Before the race, without a plan, and on a day that cannot be worked out there is no page after the race.
    @Test func onlyAfterTheRace() throws {
        let fixture = try DayBridgeTests.Fixture()
        let entries = RaceEntries(hasHealthFlags: false)
        let engine = StrideEngine.shared
        let none = KeptCheckIns(stored: nil)
        let today = "2026-12-10"
        for plan in [fixture.plan, nil] {
            let day = engine.day(fixture.request(today), plan: plan, kept: none, units: .metric)
            #expect(day.afterRace(entries) == nil)
        }
        var request = fixture.request("2027-02-02")
        request.stateJson = #"{"adaptation":"broken"}"#
        let broken = engine.day(request, plan: fixture.plan, kept: none, units: .metric)
        #expect(broken.afterRace(entries) == nil && broken.racePage(entries).kind == .halted)
    }
}
