import Foundation
import StrideEngine
import Testing

@testable import Stride

/// Today's question about a run that was not the session, and the race Today counts down to (IOS-120).
@MainActor
@Suite("Today's run and race", .appCheckInsStayEmpty)
struct TodayDayTests {
    @Test("A run that is not the session is asked about once, and the answer counts everywhere")
    func ranSomethingElse() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try TodayFixture.freeTodaysRun(fixture)
        let loader = TodayFixture.loader(fixture, CheckInStore())
        let page = try loader.load()
        #expect(page.report.askIfDone)
        let run = try #require(page.report.beside.lastRun?.activityId)

        // "No, still to do": the session is back, and the same run is not asked about again.
        let model = TodayModel { try loader.load() }
        await model.stillToDo(after: run, preferences: fixture.preferences)
        guard case .loaded(let kept) = model.state else {
            Issue.record("the page did not load")
            return
        }
        #expect(!kept.report.askIfDone && kept.report.answer.session?.done == false)

        // "Yes, mark it done".
        let plan = PlanModel(context: TodayCheckInTests.context(fixture, CheckInStore(), fixture.clock))
        await plan.mark("\(TodayFixture.day).0", action: .done)
        #expect(plan.adaptMessage == nil)
        #expect(try loader.load().report.answer.kind == .done)
    }

    @Test("A race a fever holds is offered by no surface and not counted down to")
    func raceDayWithAFever() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        let loader = TodayFixture.loader(fixture, checkIns, days: TodayFixture.daysToRace)
        let before = try loader.load()
        #expect(before.report.answer.kind == .race)
        #expect(TodayScreen.race(before.report) == TodayText.raceDay)

        try checkIns.answer(.systemic, fixture.store.mode, clock: loader.clock)
        let report = try loader.load().report
        #expect(report.answer.kind == .rest)
        #expect(report.noRacing && report.raceHeld && report.beside.race == nil)
        #expect(report.beside.raceHeldToday && TodayScreen.race(report) == TodayText.noRacing)
        #expect(!TodayScreen.subtitle(report, isShort: false).contains(TodayText.raceDay))
        let noRace = "Do not race while you are recovering."
        let widget = try loader.widget()
        #expect(widget.kind == "rest")
        #expect(widget.note == noRace)
        #expect(widget.answer == "Today is a rest day. \(noRace)")
        #expect(try loader.morningReport().body.hasSuffix("Today: rest day. \(noRace)"))
    }

    @Test("A race only the profile has is held by a check-in too, in Android's words")
    func raceOfTheProfile() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try fixture.store.deletePlan()
        var profile = fixture.preferences.profile
        profile.raceGoal = ProfileRaceGoal(distanceM: 10_000, date: TodayFixture.day)
        fixture.preferences.profile = profile
        let checkIns = CheckInStore()
        let loader = TodayFixture.loader(fixture, checkIns)
        #expect(TodayScreen.race(try loader.load().report) == TodayText.raceDay)

        try checkIns.answer(.systemic, fixture.store.mode, clock: loader.clock)
        let report = try loader.load().report
        #expect(report.beside.race == nil && TodayScreen.race(report) == TodayText.noRacing)
        #expect(TodayScreen.subtitle(report, isShort: false).hasSuffix(TodayText.noRacing))
    }

    @Test("The runner's own race is not the demo runner's")
    func demoRace() throws {
        let store = try StrideStore.inMemory(.demo)
        let clock = StrideClock.pinned(at: SyncHarnessClock.now, zone: .gmt)
        try DemoMode.load(into: store, today: clock.today, fallbackZone: .gmt)
        let suite = "TodayDayTests-\(UUID().uuidString)"
        defer { UserDefaults(suiteName: suite)?.removePersistentDomain(forName: suite) }
        let preferences = SyncPreferences(defaults: try #require(UserDefaults(suiteName: suite)))
        var profile = RunnerProfile()
        profile.raceGoal = ProfileRaceGoal(distanceM: 10_000, date: "2027-01-10")
        preferences.profile = profile
        #expect(try TodayLoader(store: store, preferences: preferences, clock: clock).load().report.beside.race == nil)
    }
}
