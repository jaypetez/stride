import Foundation
import StrideEngine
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
        #expect(hero.supporting.contains(PlanDates.dayWithYear(ahead.cockpit.raceDate)))
        #expect(PlanDates.dayWithYear("2026-11-01", locale: Locale(identifier: "en_US")) == "Sun, Nov 1, 2026")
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
        let message = try #require(RaceHeldHero(hold: content.page.hold).message)
        #expect(message.hasPrefix("Your recovery days run until the end of \(PlanDates.day(until)), "))
        #expect(RaceScreen.warning(.loaded(content)) == RaceText.holdStopTitle)
    }

    @Test("A hold that ends before the race is a notice above the page")
    func holdBefore() throws {
        let page = try RaceFixture.page("a fever that ends before the race")
        #expect(page.kind == .ahead && page.hold != nil && page.ahead != nil)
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
        let hero = RaceOverContent(finished)
        #expect(hero.title.hasPrefix("Congratulations") && hero.tag == RaceText.tagFinished)
        let unknown = try #require(try RaceFixture.page("after the race, not asked yet").passed)
        #expect(RaceOverContent(unknown).title == RaceText.overTitle)
        #expect(RaceOverContent(unknown).supporting == PlanDates.dayWithYear(unknown.raceDate))
        for name in ["after the race, not asked yet", "a race that was not finished", "a race that was not started"] {
            #expect(RaceOverContent(try #require(try RaceFixture.page(name).passed)).tag == RaceText.tag, "\(name)")
        }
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
}
