import Foundation
import StrideEngine
import Testing

@testable import Stride

/// Race week and race day (IOS-143; Android `RaceDayScreenTest`): the checklist, the stops and a held race, on race
/// morning too, and what is saved.
@MainActor
@Suite("Race week", .appCheckInsStayEmpty)
struct RaceWeekTests {
    private static let morning = "\(RaceWeekFixture.raceDate)T07:00:00Z"

    // MARK: The checklist

    @Test("Items are added, changed, moved, ticked and removed, and all of it survives a restart")
    func checklist() throws {
        let folder = try TemporaryDirectory()
        defer { folder.remove() }
        let demo = try TodayFixture.demoAfterSync()
        defer { demo.cleanUp() }
        let plan = try TrainingPlan(json: SyncGolden.planJSON())
        try Self.reopened(folder, demo) { context in
            let store = try #require(context.store())
            try store.savePlan(id: plan.id, json: plan.json, keepingPrevious: false)
            for edit: RaceWeekEdit in [
                .add(text: "  Ask Sam for a lift ", daysBefore: 3), .add(text: "Old idea", daysBefore: 1),
                .add(text: "  ", daysBefore: 1), .tick(item: "bib", done: true), .tick(item: "alarm", done: true),
                .tick(item: "alarm", done: false), .reword(item: "travel", text: "Book the train", daysBefore: 6),
                .reword(item: "sleep", text: nil, daysBefore: 1), .remove(item: "pack_fuel"),
            ] {
                try edit.save(raceDate: RaceWeekFixture.raceDate, context: context)
            }
            let old = try #require(try Self.items(context).first { $0.text == "Old idea" })
            try RaceWeekEdit.remove(item: old.id).save(raceDate: RaceWeekFixture.raceDate, context: context)
        }
        try Self.reopened(folder, demo) { context in
            let items = try Self.items(context)
            func item(_ id: String) -> RaceChecklistItem? { items.first { $0.id == id } }
            let own = items.filter { $0.category == "own" }
            #expect(own.map(\.text) == ["Ask Sam for a lift"] && own.first?.daysBefore == 3)
            #expect(item("bib")?.done == true && item("alarm")?.done == false)
            #expect(item("travel")?.text == "Book the train" && item("travel")?.daysBefore == 6)
            #expect(item("sleep")?.text == nil && item("sleep")?.daysBefore == 1)
            #expect(item("pack_fuel") == nil, "hidden")
            for item in items where item.text == nil {
                #expect(RaceWeekText.wording(id: item.id) != nil, "\(item.id)")
            }
        }
    }

    /// `body` over the database in `folder`, opened as after a start of the app, on the eve of the race.
    private static func reopened(
        _ folder: TemporaryDirectory, _ demo: TodayFixture.Synced, _ body: (PlanContext) throws -> Void
    ) throws {
        let store = try StrideStore.open(.real, in: folder.url)
        try body(
            PlanContext(
                store: { store }, clock: SessionFixture.clock(demo, days: TodayFixture.daysToRace - 1),
                units: { .metric }, preferences: demo.preferences, checkIns: CheckInStore()))
    }

    private static func items(_ context: PlanContext) throws -> [RaceChecklistItem] {
        let ahead = try #require(try RaceWeekLoader.load(context).content.ahead)
        return ahead.week.week.days.flatMap(\.items)
    }

    @Test("Every item of the engine's list has its words here")
    func wording() throws {
        let page = try RaceWeekFixture.page("two days before, with the runner's own list")
        let items = try #require(page.ahead).week.week.days.flatMap(\.items)
        #expect(items.count > 10)
        for item in items where item.text == nil {
            let words = RaceWeekText.wording(id: item.id)
            #expect(words?.isEmpty == false && RaceWeekText.wording(item) == words, "\(item.id)")
        }
    }

    @Test("The form saves only what was changed, and keeps what was typed when that fails")
    func form() async throws {
        let demo = try TodayFixture.demoAfterSync()
        defer { demo.cleanUp() }
        let page = try RaceWeekFixture.page("two days before, with the runner's own list")
        let week = try #require(page.ahead).week.week
        let bib = try #require(week.days.flatMap(\.items).first { $0.id == "bib" })
        let sheets = RaceWeekSheets(context: SessionFixture.context(demo))
        sheets.edit(bib, of: week)
        #expect(sheets.text == RaceWeekText.wording(bib) && sheets.firstDay == 7)
        sheets.daysBefore = 2
        #expect(sheets.edit == .reword(item: "bib", text: nil, daysBefore: 2), "still the app's own words")
        sheets.text = "Fetch the number"
        #expect(sheets.edit == .reword(item: "bib", text: "Fetch the number", daysBefore: 2))
        sheets.text = " "
        #expect(sheets.edit == nil)
        sheets.text = "Fetch the number"
        await sheets.save(sheets.edit)
        #expect(sheets.form == nil && !sheets.failed)
        let stored = try demo.store.raceChecklist(raceDate: week.raceDate)
        #expect(stored.map(\.text) == ["Fetch the number"] && stored.first?.daysBefore == 2)

        var broken = SessionFixture.context(demo)
        broken.store = { nil }
        let failing = RaceWeekSheets(context: broken)
        failing.edit(nil, of: week)
        failing.text = "Ask Sam"
        await failing.save(failing.edit)
        #expect(failing.failed && failing.form == .item(nil) && failing.text == "Ask Sam")
    }

    // MARK: A stop and a hold

    @Test("A stop leaves only the stop, on race morning too, the next day and with a new plan")
    func stopped() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try fixture.store.updateRacePlan(raceDate: RaceWeekFixture.raceDate) { $0.startTime = "09:30" }
        let checkIns = CheckInStore()
        try checkIns.answer(.cardiac, .real, clock: fixture.clock)
        for days in [0, 1, TodayFixture.daysToRace, TodayFixture.daysToRace + 1] {
            try Self.expectStopped(fixture, checkIns, days: days)
        }
        try RaceFixture.savePlan(fixture, id: "another")
        try Self.expectStopped(fixture, checkIns, days: TodayFixture.daysToRace)
        _ = try fixture.store.restorePreviousPlan()
        try Self.expectStopped(fixture, checkIns, days: TodayFixture.daysToRace)
        try checkIns.clinicianCleared(.real, clock: SessionFixture.clock(fixture, days: 1))
        let after = try Self.read(fixture, checkIns, days: TodayFixture.daysToRace)
        #expect(after.content.isRaceDay)
        try fixture.store.deletePlan()
        try checkIns.answer(.cardiac, .real, clock: fixture.clock)
        try Self.expectStopped(fixture, checkIns, days: 1)
        // Nothing is set up for a race any more, so the page does not say that it is kept.
        let without = try Self.read(fixture, checkIns, days: 1)
        #expect(after.content.hasRace && !without.content.hasRace)
    }

    @Test("Answers that cannot be read stop race day too, and deleting them does not help")
    func unreadable() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let folder = try TemporaryDirectory()
        defer { folder.remove() }
        try Data("not a check-in".utf8).write(to: folder.url.appending(component: CheckInStore.fileName))
        let checkIns = CheckInStore(directory: folder.url)
        for days in [0, TodayFixture.daysToRace] {
            try checkIns.deleteAnswers(in: fixture.store, clock: SessionFixture.clock(fixture, days: days))
            try Self.expectStopped(fixture, checkIns, days: days)
        }
    }

    @Test("A hold that reaches race day leaves no start clock, target or fuel, on the eve and on the day")
    func held() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try fixture.store.updateRacePlan(raceDate: RaceWeekFixture.raceDate) { row in
            row.startTime = "09:30"
            row.startedAt = "\(RaceWeekFixture.raceDate)T09:30:00Z"
        }
        let checkIns = CheckInStore()
        let eve = TodayFixture.daysToRace - 1
        try checkIns.answer(.systemic, .real, clock: SessionFixture.clock(fixture, days: eve))
        for days in [eve, eve + 1] {
            let reading = try Self.read(fixture, checkIns, days: days)
            #expect(reading.content.page.state.kind == .held && reading.content.page.ahead == nil, "day \(days)")
            #expect(!reading.content.isRaceDay && !reading.content.isStopped, "day \(days)")
            #expect(RaceWeekScreen.warning(.loaded(reading.content)) == RaceText.holdStopTitle)
            Self.expectNoClock(reading)
        }
    }

    @Test("A hold that ends before the race is said on top of the page")
    func holdBefore() throws {
        let content = RaceWeekFixture.content(try RaceWeekFixture.page("a fever that ends before the race"))
        #expect(content.page.state.hold != nil && content.ahead != nil && !content.isStopped)
    }

    @Test("When only the race cannot be worked out, today's session does not stand under the stop")
    func stoppedOverANormalDay() throws {
        let page = try RaceWeekFixture.page("a cardiac sign")
        let content = RaceWeekFixture.content(page, today: try TodayFixture.page("a normal day"))
        #expect(content.isStopped && content.stop == nil && content.ahead == nil)
    }

    private static func read(
        _ fixture: TodayFixture.Synced, _ checkIns: CheckInStore, days: Int
    ) throws -> RaceWeekReading {
        try RaceWeekLoader.load(SessionFixture.context(fixture, checkIns, days: days))
    }

    private static func expectStopped(_ fixture: TodayFixture.Synced, _ checkIns: CheckInStore, days: Int) throws {
        let reading = try read(fixture, checkIns, days: days)
        let content = reading.content
        #expect(content.isStopped && content.ahead == nil && content.page.ahead == nil, "day \(days)")
        #expect(!content.isRaceDay && content.page.state.hold == nil, "day \(days)")
        // The page says what Today says.
        #expect(TodayHeroContent(try #require(content.stop, "day \(days)")).tone == .stop)
        #expect(RaceWeekScreen.warning(.loaded(content)) == PlanAdaptText.checkInStopTitle)
        expectNoClock(reading)
    }

    private static func expectNoClock(_ reading: RaceWeekReading) {
        for hour in [7, 10, 23] {
            let clock = reading.clock(1_801_353_600 + Int64(hour) * 3_600)
            #expect(clock.phase == .unset && clock.toStartText == nil && clock.elapsedText == nil)
            #expect(clock.nextFuel == nil && clock.nextSplit == nil)
        }
    }

    @Test("Nothing is saved for a race that is stopped while its page is open")
    func noEditAfterAStop() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let clock = try TurnableClock(Self.morning)
        let checkIns = CheckInStore()
        let model = RaceWeekFixture.model(fixture, clock, checkIns)
        await model.load()
        #expect(model.state.content?.isRaceDay == true && RaceWeekScreen.warning(model.state) == nil)
        try checkIns.answer(.cardiac, .real, clock: clock.now)
        await model.load()
        #expect(model.state.content?.isStopped == true && model.raceClock?.phase == .unset)
        #expect(await model.save(.start) == false)
        #expect(try fixture.store.racePlan(raceDate: RaceWeekFixture.raceDate)?.startedAt == nil)
    }

    // MARK: Words

    @Test("The days say which is today and which is the race, and an early week says when it starts")
    func days() throws {
        let ahead = try #require(try RaceWeekFixture.page("two days before, with the runner's own list").ahead)
        let titles = ahead.week.week.days.map(RaceDayCard.title)
        #expect(titles.count { $0.hasPrefix("Today, ") } == 1 && titles.last?.hasPrefix("Race day, ") == true)
        #expect(RaceWeekHero(ahead: ahead).supporting == PlanDates.dayWithYear(ahead.raceDate))
        let early = try #require(try RaceWeekFixture.page("weeks before the race").ahead)
        #expect(RaceWeekHero(ahead: early).supporting.hasPrefix("Race week starts "))
    }

    @Test("Race day names what to stop for: the check-in's signs, the heat, a collapse and pain")
    func signs() throws {
        let signs = try #require(try RaceWeekFixture.page("race day with a start").ahead).stopSigns
        #expect(signs.contains("Chest pain or tightness") && signs.contains("Trouble breathing"))
        #expect(signs.contains("Fainting") && signs.contains("Dizziness"))
        #expect(signs.contains("Confusion, unsteadiness, or feeling very hot and unwell"))
        #expect(signs.contains("Collapse") && signs.contains("Severe pain, or pain that changes how you run"))
        #expect(RaceWeekText.signsMore.contains("even if it is not listed"), "the list is not complete")
    }

    @Test("A goal that is too fast is never paced for without saying so")
    func source() throws {
        let page = try RaceWeekFixture.page("race day with a start")
        let ahead = try #require(page.ahead)
        let pacing = try #require(ahead.pacing)
        let target = Data(#"{"sec": 6300, "source": "goal", "goalTooFast": true}"#.utf8)
        let tooFast = try JSONDecoder().decode(RaceTarget.self, from: target)
        #expect(RaceWeekText.source(tooFast, pacing: pacing).contains("faster than your prediction"))
        #expect(RaceWeekText.source(nil, pacing: pacing).hasPrefix("The time you set"))
    }
}
