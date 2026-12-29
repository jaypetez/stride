import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The days after the race (IOS-144; Android `RaceScreenTest`): how it went and taking that back, the gentle days,
/// which a check-in only ever slows, and a stop, which leaves the result as a record.
@MainActor
@Suite("After the race", .appCheckInsStayEmpty)
struct AfterRaceTests {
    private static let raceDate = RaceWeekFixture.raceDate

    /// The demo season with its race finished.
    private static func finished() throws -> TodayFixture.Synced {
        let fixture = try TodayFixture.demoAfterSync()
        try fixture.store.updateRacePlan(raceDate: raceDate) { $0.outcome = "finished" }
        return fixture
    }

    /// The page and Today's answer, `days` after the race.
    private static func read(
        _ fixture: TodayFixture.Synced, _ checkIns: CheckInStore = CheckInStore(), days: Int
    ) throws -> (content: RaceContent, today: DayReport) {
        let context = SessionFixture.context(fixture, checkIns, days: TodayFixture.daysToRace + days)
        let today = try RaceLoader.today(context, clock: context.clock.stopped)
        return (try RaceLoader.load(context), today.day.report)
    }

    private static func clock(_ fixture: TodayFixture.Synced, after days: Int) -> StrideClock {
        SessionFixture.clock(fixture, days: TodayFixture.daysToRace + days)
    }

    // MARK: How it went

    @Test("The page asks how it went, then says it, each way in its own words")
    func outcomes() throws {
        let asked = try RaceFixture.after("after the race, not asked yet") { $0["raceName"] = "the City Run" }
        #expect(AfterRaceHeroContent(asked).title == AfterRaceText.ask("the City Run"))
        #expect(asked.recoveryCard == .none && asked.correction == nil && asked.nextGoal == nil)

        let finished = try RaceFixture.after("after a finish")
        let hero = AfterRaceHeroContent(finished)
        #expect(hero.title == AfterRaceText.finishedUnnamed && hero.tag == AfterRaceText.tagFinished)
        #expect(hero.tone == .go)
        #expect(hero.time == nil && hero.supporting == AfterRaceText.finishWaiting && hero.note == nil)

        for name in ["a race that was not finished", "a race that was not started"] {
            let page = try RaceFixture.after(name)
            #expect(AfterRaceHeroContent(page).tone == .calm && page.correction == .change, "\(name)")
        }
        #expect(try RaceFixture.after("a race that was not started").recoveryCard == .none)
        #expect(try RaceFixture.after("a race that was not finished").recoveryCard == .offer)
    }

    @Test("The time of the runner's own run stands with the goal and the pace")
    func ownTime() throws {
        let hero = AfterRaceHeroContent(try RaceFixture.after("after a finish", change: Self.withFinish))
        #expect(hero.time == "1:44:41" && hero.note == AfterRaceText.ownTime)
        #expect(hero.supporting == "0:19 faster than your goal · 21.1 km · 4:58 /km")
    }

    static func withFinish(_ page: inout [String: Any]) {
        page["finish"] = [
            "raceName": "Half marathon", "raceDateText": "Sun, Jan 31", "timeSec": 6_281.0, "timeText": "1:44:41",
            "distanceText": "21.1 km", "paceText": "4:58 /km", "goalText": "0:19 faster than your goal",
            "goalMet": true, "fullDistance": true,
        ]
    }

    @Test("A wrong tap is taken back: on race day the race and its clock are there again")
    func takenBack() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let clock = try TurnableClock("\(Self.raceDate)T09:40:00Z")
        let week = RaceWeekFixture.model(fixture, clock)
        await week.load()
        await week.save(.start)
        try clock.turn(to: "\(Self.raceDate)T09:45:00Z")
        #expect(await week.save(.over(.notFinished)))
        #expect(week.state.content?.page.state.kind == .passed)

        let page = RacePageModel(context: RaceWeekFixture.context(fixture, clock))
        await page.load()
        #expect(page.state.after?.outcome == .notFinished && page.state.after?.correction == .change)
        await page.save(.outcome(nil))
        #expect(page.saves == 1 && !page.saveFailed && page.state.after == nil)
        #expect(try fixture.store.racePlan(raceDate: Self.raceDate)?.outcome == nil)

        await week.load()
        #expect(week.state.content?.isRaceDay == true && week.raceClock?.phase == .running)
        #expect(week.raceClock?.elapsedText == "5:00", "from the same start")
    }

    @Test("An answer that is not saved says so and changes nothing")
    func notSaved() async throws {
        struct Full: Error {}
        let page = try RaceFixture.after("after the race, not asked yet")
        let content = RaceContent(page: try RaceFixture.page("after the race, not asked yet"), after: page)
        let model = RacePageModel(source: { content }, saving: { _, _ in throw Full() })
        await model.load()
        await model.save(.outcome(.finished))
        #expect(model.saveFailed && model.failures == 1 && model.saves == 0 && model.state == .loaded(content))
    }

    // MARK: The gentle days

    @Test("The gentle days can be left and asked for again")
    func leaving() async throws {
        let fixture = try Self.finished()
        defer { fixture.cleanUp() }
        let context = SessionFixture.context(fixture, days: TodayFixture.daysToRace + 2)
        let model = RacePageModel(context: context)
        await model.load()
        let block = try #require(model.state.after?.block)
        #expect(block.dayNumber == 2 && block.days.count > 7 && block.days.count { $0.place == .today } == 1)
        await model.save(.recovery(wanted: false))
        #expect(model.state.after?.recoveryCard == .offer && model.state.after?.block == nil)
        await model.save(.recovery(wanted: true))
        #expect(model.state.after?.block == block)
        let before = model.state.after?.nextGoal?.hardFrom
        #expect(before != nil, "hard training waits for the end of the block")
    }

    @Test("No hard session is offered while the block lasts, and the day is the one Today has")
    func nothingHard() throws {
        let fixture = try Self.finished()
        defer { fixture.cleanUp() }
        let days = try #require(try Self.read(fixture, days: 1).content.after?.block).days.count
        for day in 1...days {
            let (content, today) = try Self.read(fixture, days: day)
            let advice = try #require(content.after?.block?.today, "day \(day)")
            let runs = ([today.answer.session] + today.answer.others).compactMap { $0 }
            #expect(!runs.contains { $0.isHard }, "day \(day)")
            if advice.kind != .easy { #expect(runs.isEmpty, "day \(day)") }
            #expect(content.after?.nextGoal?.hardFrom != nil, "day \(day)")
        }
        let after = try #require(try Self.read(fixture, days: days + 1).content.after)
        #expect(after.block?.done == true && after.block?.today == nil)
        let next = try #require(after.nextGoal, "the next goal can be picked once the days are over")
        #expect(next.hardFrom == nil)
    }

    @Test("While the gentle days are still to come nothing is said of a next goal")
    func notYet() throws {
        for name in ["a race finished today", "a race finished today, with a fever"] {
            #expect(try RaceFixture.after(name).nextGoal == nil, "\(name)")
        }
        let words = AfterRaceText.nextWait("Mon 15 Mar")
        #expect(words == "You can pick your next goal from Mon 15 Mar. Until then, take it easy.")
    }

    @Test("Illness and pain only make the return slower", arguments: [CheckInSymptom.aboveNeck, .systemic])
    func slower(_ symptom: CheckInSymptom) throws {
        let fixture = try Self.finished()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        try checkIns.answer(symptom, .real, clock: Self.clock(fixture, after: 4))
        for day in 4...8 {
            let well = try #require(try Self.read(fixture, days: day).content.after)
            let ill = try #require(try Self.read(fixture, checkIns, days: day).content.after)
            let free = try #require(well.block)
            let held = try #require(ill.block)
            // A held day moves the days after it back, so by any date there is no more running and no longer run.
            for shown in held.days {
                let left = Self.minutes(held, until: shown.date)
                let all = Self.minutes(free, until: shown.date)
                #expect(left.reduce(0, +) <= all.reduce(0, +), "\(shown.date) on day \(day)")
                #expect(left.max() ?? 0 <= all.max() ?? 0, "\(shown.date) on day \(day)")
            }
            let before = try #require(well.nextGoal?.hardFrom)
            let now = try #require(ill.nextGoal?.hardFrom)
            #expect(now >= before, "day \(day)")
        }
    }

    private static func minutes(_ block: AfterRacePage.Block, until date: String) -> [Int] {
        block.days.filter { $0.date <= date }.map { $0.maxMinutes ?? 0 }
    }

    @Test("Before the answers are deleted the runner reads that the easier days are counted again")
    func deleting() throws {
        let fixture = try Self.finished()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        try checkIns.answer(.aboveNeck, .real, clock: Self.clock(fixture, after: 2))
        // The answer holds nothing any more, but the block is still longer for it.
        let changes = try (3...13).compactMap { day in
            try Self.read(fixture, checkIns, days: day).today.checkIn.deleting
        }
        let deleting = try #require(changes.first { $0.today == .recoveryChanges })
        let words = CheckInText.deleteAllMessage(deleting, planUnreadable: false)
        #expect(words.contains("Easier days after a race are then counted again"))
    }

    @Test("Each kind of day has its words, and none says what was logged")
    func words() throws {
        let kinds: [(AfterRacePage.Advice.Kind, String)] = [
            (.held, AfterRaceText.held), (.rest, AfterRaceText.rest), (.easy, AfterRaceText.easy(minutes: 20)),
        ]
        for (kind, text) in kinds {
            let json = Data(#"{"kind": "\#(kind.rawValue)", "maxMinutes": 20}"#.utf8)
            #expect(RecoveryBlockCard.advice(try JSONDecoder().decode(AfterRacePage.Advice.self, from: json)) == text)
        }
        #expect(AfterRaceText.easy(minutes: 1).hasSuffix("1 minute"))
        #expect(AfterRaceText.extended(days: 1) == "One day longer, because you logged a rough day.")
        #expect(AfterRaceText.spoken(day: 2, of: 14, restDays: 9) == "Day 2 of 14. 9 rest days in all.")
        for text in [AfterRaceText.held, AfterRaceText.extended(days: 2), AfterRaceText.professional] {
            for word in ["pain", "ill", "fever", "heart"] { #expect(!text.contains(word), "\(text)") }
        }
    }

    // MARK: A stop

    @Test("Under a stop the result is a record: the next day, after a restart, with a new plan and after an undo")
    func stopped() throws {
        let fixture = try Self.finished()
        defer { fixture.cleanUp() }
        let folder = try TemporaryDirectory()
        try CheckInStore(directory: folder.url).answer(.cardiac, .real, clock: Self.clock(fixture, after: 1))
        for days in [1, 2, 20] {
            try Self.expectOnlyTheResult(fixture, CheckInStore(directory: folder.url), days: days)
        }
        try RaceFixture.savePlan(fixture, id: "another")
        try Self.expectOnlyTheResult(fixture, CheckInStore(directory: folder.url), days: 2)
        _ = try fixture.store.restorePreviousPlan()
        try Self.expectOnlyTheResult(fixture, CheckInStore(directory: folder.url), days: 2)

        // Only the word of a clinician brings the days back.
        let checkIns = CheckInStore(directory: folder.url)
        try checkIns.deleteAnswers(in: fixture.store, clock: Self.clock(fixture, after: 2))
        try Self.expectOnlyTheResult(fixture, checkIns, days: 2)
        try checkIns.clinicianCleared(.real, clock: Self.clock(fixture, after: 2))
        #expect(try !Self.read(fixture, checkIns, days: 2).content.isStopped)
    }

    private static func expectOnlyTheResult(
        _ fixture: TodayFixture.Synced, _ checkIns: CheckInStore, days: Int
    ) throws {
        let (content, today) = try read(fixture, checkIns, days: days)
        let after = try #require(content.after, "day \(days)")
        #expect(content.isStopped && content.stop != nil && after.stopped, "day \(days)")
        #expect(after.block == nil && after.nextGoal == nil && after.correction == nil, "day \(days)")
        #expect(today.answer.kind == .halted && today.answer.session == nil, "day \(days)")
        #expect(RaceScreen.result(.loaded(content)) == nil)
        #expect(AfterRaceRecord.lines(after)?.first == AfterRaceText.record(.finished))
        let context = SessionFixture.context(fixture, checkIns, days: TodayFixture.daysToRace + days)
        let day = try RaceLoader.today(context, clock: context.clock.stopped).day
        #expect(day.planPage() == nil, "day \(days)")
    }

    @Test("Without an outcome a stop asks nothing and has no record")
    func stoppedBeforeTheAnswer() throws {
        let page = try RaceFixture.after("not asked yet, with a cardiac sign")
        #expect(page.stopped && page.recoveryCard == .paused && AfterRaceRecord.lines(page) == nil)
    }

    @Test("What the page saves is how the race went, and nothing of a check-in")
    func whatIsSaved() async throws {
        let fixture = try Self.finished()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        let before = try fixture.store.racePlan(raceDate: Self.raceDate)
        try checkIns.answer(.systemic, .real, clock: Self.clock(fixture, after: 2))
        let context = SessionFixture.context(fixture, checkIns, days: TodayFixture.daysToRace + 2)
        let model = RacePageModel(context: context)
        await model.load()
        await model.save(.recovery(wanted: true))
        var row = try #require(try fixture.store.racePlan(raceDate: Self.raceDate))
        #expect(row.recoveryWanted == true)
        row.recoveryWanted = nil
        #expect(row == before)
    }

    @Test("Once the plan is over its hero leads to the days after the race, only when it had one")
    func fromThePlan() throws {
        let json = Data(
            #"""
            {"subject": "over", "calm": false, "rests": false, "weekTitle": "Week 12 of 12", "weeksLeft": 1,
             "phase": "taper", "phaseName": "Taper"}
            """#.utf8)
        let hero = try JSONDecoder().decode(PlanHero.self, from: json)
        #expect(PlanHeroContent(hero, hasRace: true).opensRace && !PlanHeroContent(hero).opensRace)
    }
}

extension RacePageState {
    fileprivate var after: AfterRacePage? {
        guard case .loaded(let content) = self else { return nil }
        return content.after
    }
}
