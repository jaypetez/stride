import Foundation
import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// The race page (IOS-141; Android `RaceScreenTest`): what the hero says, that a stop and a held race show no goal,
/// prediction or target, that what the runner entered is read, and that nothing leads to a page the app has not got.
@MainActor
@Suite("Race page")
struct RacePageTests {
    @Test("Before the race: the days left, the range as a sentence, and the goal against it")
    func ahead() throws {
        let ahead = try RaceFixture.ahead()
        let hero = RaceHeroContent(ahead)
        #expect(hero.number == "\(ahead.cockpit.daysToRace)" && hero.unit == RaceText.daysUnit(2))
        #expect(hero.tag == RaceText.tag && hero.spoken == ahead.cockpit.countdownText)
        let prediction = try #require(ahead.cockpit.prediction)
        let range = try #require(ahead.range)
        #expect(0 < range.low && range.low < range.median && range.median < range.high && range.high < 1)
        let spoken = RaceRangeView.spoken(goal: ahead.cockpit.goal, prediction: prediction)
        #expect(spoken.hasPrefix("You could finish in \(prediction.rangeText)"))
        if let goal = ahead.cockpit.goal.timeText { #expect(spoken.contains(RaceText.goal(goal))) }
    }

    @Test("Race week and race day say so")
    func raceWeek() throws {
        let week = RaceHeroContent(try RaceFixture.ahead("race week with the splits saved and a warm forecast"))
        #expect(week.tag == RaceText.tagWeek && week.number == "3")
        let day = RaceHeroContent(try RaceFixture.ahead("race day"))
        #expect(day.number == RaceText.raceDay && day.unit == nil && day.spoken == nil)
    }

    nonisolated private static let held = [
        "a fever that reaches the race", "a head cold on race morning", "pain that reaches the race",
    ]

    @Test("A hold that reaches race day leaves no goal, prediction or target, only until when", arguments: held)
    func heldRace(_ name: String) throws {
        let content = RaceContent(page: try RaceFixture.page(name))
        #expect(content.page.kind == .held && !content.isStopped)
        #expect(content.page.ahead == nil && content.page.passed == nil)
        let until = try #require(content.page.hold?.until)
        #expect(RaceText.holdStopMessage(PlanDates.day(until)).contains(PlanDates.day(until)))
    }

    @Test("A hold that ends before the race is a notice above the page")
    func holdBefore() throws {
        let page = try RaceFixture.page("a fever that ends before the race")
        #expect(page.kind == .ahead && page.hold != nil && page.ahead != nil)
    }

    @Test("A warning sign leaves only the stop: the next day, with a new plan, after an undo and after the race")
    func stopped() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        #expect(try RaceFixture.content(fixture, checkIns).page.kind == .ahead)
        try checkIns.answer(.cardiac, .real, clock: fixture.clock)
        for days in [0, 1, TodayFixture.daysToRace] {
            try Self.expectStopped(try RaceFixture.content(fixture, checkIns, days: days), "day \(days)")
        }
        try RaceFixture.savePlan(fixture, id: "another")
        try Self.expectStopped(try RaceFixture.content(fixture, checkIns, days: 1), "with a new plan")
        _ = try fixture.store.restorePreviousPlan()
        try Self.expectStopped(try RaceFixture.content(fixture, checkIns, days: 1), "after an undo")

        let raceDate = try #require(try TrainingPlan(json: SyncGolden.planJSON()).raceDate)
        for outcome in [nil, "finished", "not_started"] {
            try fixture.store.updateRacePlan(raceDate: raceDate) { $0.outcome = outcome }
            let after = try RaceFixture.content(fixture, checkIns, days: TodayFixture.daysToRace + 2)
            #expect(after.isStopped && after.stop != nil && after.page.ahead == nil, "\(outcome ?? "not asked")")
        }

        try checkIns.clinicianCleared(.real, clock: fixture.clock)
        #expect(try RaceFixture.content(fixture, checkIns, days: 1).page.kind == .ahead)
    }

    @Test("Answers that cannot be read stop the page, and deleting them does not help")
    func unreadable() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let folder = FileManager.default.temporaryDirectory.appending(
            component: "race-\(UUID().uuidString)", directoryHint: .isDirectory)
        defer { try? FileManager.default.removeItem(at: folder) }
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try Data("not a check-in".utf8).write(to: folder.appending(component: CheckInStore.fileName))
        let checkIns = CheckInStore(directory: folder)
        for days in [0, 1, TodayFixture.daysToRace] {
            try checkIns.deleteAnswers(in: fixture.store, clock: SessionFixture.clock(fixture, days: days))
            try Self.expectStopped(try RaceFixture.content(fixture, checkIns, days: days), "day \(days)")
        }
    }

    private static func expectStopped(_ content: RaceContent, _ when: Comment) throws {
        #expect(content.isStopped && content.page.kind == .halted, when)
        #expect(content.page.ahead == nil && content.page.passed == nil && content.page.hold == nil, when)
        // The page says what Today says.
        let hero = TodayHeroContent(try #require(content.stop, when))
        #expect(hero.tone == .stop && !hero.lines.isEmpty, when)
    }

    @Test("A fever on the eve of the race holds it, and no screen offers a target")
    func feverOnTheEve() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        let eve = TodayFixture.daysToRace - 1
        try checkIns.answer(.systemic, .real, clock: SessionFixture.clock(fixture, days: eve))
        for days in [eve, eve + 1] {
            let content = try RaceFixture.content(fixture, checkIns, days: days)
            #expect(content.page.kind == .held && content.page.ahead == nil, "day \(days)")
        }
    }

    @Test("A goal far outside the range says so plainly, and its flag stands outside the band")
    func goalFarOutside() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let prediction = try #require(try RaceFixture.content(fixture).page.ahead?.cockpit.prediction)
        // Half the time of a good day.
        try RaceFixture.savePlan(fixture, goalTimeSec: (prediction.lowSec / 2).rounded())
        let ahead = try #require(try RaceFixture.content(fixture).page.ahead)
        let goal = ahead.cockpit.goal
        #expect(goal.rating == .unrealistic && goal.ratingText == "Too fast for now" && !goal.summary.isEmpty)
        let range = try #require(ahead.range)
        #expect(try #require(range.goal) < range.low)
        let spoken = RaceRangeView.spoken(goal: goal, prediction: try #require(ahead.cockpit.prediction))
        #expect(spoken.contains("Too fast for now"))
    }

    @Test("What the runner entered is read as the engine reads it")
    func entered() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let plan = try TrainingPlan(json: SyncGolden.planJSON())
        let raceDate = try #require(plan.raceDate)
        #expect(try fixture.store.racePlanInputs(of: plan) == nil)
        try fixture.store.updateRacePlan(raceDate: raceDate) { row in
            row.targetSec = 6_000
            row.tempC = 21
            row.dewPointC = 14
            row.course = "0.0,10.0 5000.0,42.5"
            row.outcome = "not_started"
        }
        let inputs = try #require(try fixture.store.racePlanInputs(of: plan))
        #expect(inputs.raceDate == raceDate && inputs.targetSec == 6_000 && inputs.outcome == .notStarted)
        #expect(inputs.conditions == ExpectedConditions(tempC: 21, dewPointC: 14))
        #expect(inputs.course?.map(\.elevationM) == [10, 42.5])

        try fixture.store.updateRaceChecklistItem(raceDate: raceDate, itemId: "bib") { $0.hidden = true }
        try fixture.store.updateRaceChecklistItem(raceDate: "2020-01-01", itemId: "old") { $0.hidden = true }
        try fixture.store.saveFuelSettings(FuelSettingsRecord(goalGPerHour: 60))
        let entries = try fixture.store.raceEntries(of: plan, hasHealthFlags: true)
        #expect(entries.checklist.map(\.itemId) == ["bib"] && entries.gPerHour == 60 && entries.hasHealthFlags)

        // Not started: nothing is asked of the runner and no gentle days follow.
        let after = try RaceFixture.content(fixture, days: TodayFixture.daysToRace + 1)
        #expect(after.page.passed?.outcome == .notStarted && after.page.passed?.outcomeEntered == true)
    }

    @Test("Once the race is over the page says what is known, and offers no target")
    func over() throws {
        let finished = try #require(try RaceFixture.page("after a finish").passed)
        #expect(RaceOverContent(finished).title.hasPrefix("Congratulations"))
        let unknown = try #require(try RaceFixture.page("after the race, not asked yet").passed)
        #expect(RaceOverContent(unknown).title == RaceText.overTitle)
        let stopped = RaceContent(page: try RaceFixture.page("after a finish, with a cardiac sign"))
        #expect(stopped.isStopped)
        #expect(!RaceContent(page: try RaceFixture.page("after a finish")).isStopped)
    }

    @Test("Without a race the page says how to get one")
    func none() throws {
        let page = try RaceFixture.page("no plan")
        #expect(page.kind == .none && !page.hasPlan && page.ahead == nil)
    }

    @Test("Nothing leads to a page the app has not got")
    func leads() throws {
        let ids = ["goal_time", "fitness_check", "pacing_plan", "forecast", "fuel", "race_week", "long_runs"]
        let shown = try RaceFixture.ahead().cockpit.checklist.map(\.id)
        #expect(!shown.isEmpty)
        for id in ids + shown {
            if case .page(let route) = RaceLead(id) { #expect(route.hasScreen, "\(id)") }
        }
        #expect(RaceLead("fitness_check") == .page(.races) && RaceLead("long_runs") == .plan)
        #expect(try RaceNext(RaceFixture.ahead())?.route.hasScreen != false)
        #expect(Route.race.hasScreen)
    }

    @Test("The plan's hero opens the race page while there is a race to come")
    func fromThePlan() throws {
        #expect(try Self.opensRace("phase", daysToGo: 40) && Self.opensRace("held_race", daysToGo: 1))
        #expect(try Self.opensRace("race_run"))
        #expect(try !Self.opensRace("phase") && !Self.opensRace("over"))
    }

    private static func opensRace(_ subject: String, daysToGo: Int? = nil) throws -> Bool {
        var hero: [String: Any] = [
            "subject": subject, "calm": false, "rests": false, "weekTitle": "Week 3 of 12", "weeksLeft": 9,
            "phase": "base", "phaseName": "Base",
        ]
        hero["daysToGo"] = daysToGo
        let data = try JSONSerialization.data(withJSONObject: hero)
        return PlanHeroContent(try JSONDecoder().decode(PlanHero.self, from: data)).opensRace
    }

    @Test("The labels of the lane stay inside it and off each other")
    func laneLabels() {
        let apart = LaneLabels(places: [0.2, 0.8]).lefts([40, 40], in: 300)
        #expect(apart == [40, 220])
        let close = LaneLabels(places: [0.88, 0.9]).lefts([60, 60], in: 300)
        #expect(close == [172, 240])
        let first = LaneLabels(places: [0.01]).lefts([60], in: 300)
        #expect(first == [0])
    }

    @Test("A slow older load cannot bring back a target a stop has taken away")
    func newestLoadWins() async throws {
        let before = RaceContent(page: try RaceFixture.page("weeks before the race"))
        let stop = RaceContent(page: try RaceFixture.page("a cardiac sign"))
        let gate = DispatchSemaphore(value: 0)
        let calls = Mutex(0)
        let model = RacePageModel(source: {
            let first = calls.withLock { count in
                count += 1
                return count == 1
            }
            guard first else { return stop }
            gate.wait()
            return before
        })
        let slow = Task { await model.load() }
        while calls.withLock({ $0 }) == 0 { await Task.yield() }
        await model.load()
        gate.signal()
        await slow.value
        #expect(model.state == .loaded(stop))
    }
}
