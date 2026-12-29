import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The plan's three pages (IOS-124; Android `PlanWeekPageTest` and `PlanViewModelTest`): which week opens, what the hero
/// says, that a held day keeps its words, that a stop leaves nothing of the plan, and that a delete can be undone.
@MainActor
@Suite("Plan pages", .serialized, .appCheckInsStayEmpty)
struct PlanPageTests {
    /// A model over the demo season's plan `days` after the demo day.
    private static func model(
        _ fixture: TodayFixture.Synced, _ checkIns: CheckInStore = CheckInStore(), days: Int = 0
    ) async -> PlanModel {
        let model = PlanModel(context: SessionFixture.context(fixture, checkIns, days: days))
        await model.load()
        return model
    }

    /// A hero as the engine sends it.
    private static func hero(_ subject: PlanHeroSubject, _ values: [String: Any] = [:]) throws -> PlanHeroContent {
        var json: [String: Any] = [
            "subject": subject.rawValue, "calm": false, "rests": false, "weekTitle": "Week 3 of 12", "weeksLeft": 10,
            "phase": "build", "phaseName": "Build",
        ]
        json.merge(values) { $1 }
        return PlanHeroContent(
            try JSONDecoder().decode(PlanHero.self, from: JSONSerialization.data(withJSONObject: json)))
    }

    // MARK: - Hero

    @Test("The hero counts down to the race, or the weeks of a plan without one")
    func countdown() throws {
        let race = try Self.hero(.phase, ["daysToGo": 40])
        #expect(race.words == ["Week 3 of 12", "Build", PlanPageText.purpose("build") ?? "", "40", "days to go"])
        #expect(race.tone == .go)
        let last = try Self.hero(.phase, ["daysToGo": 1, "phase": "taper"])
        #expect(last.number == "1" && last.unit == "day to go")
        let build = try Self.hero(.phase, ["weeksLeft": 1])
        #expect(build.number == "1" && build.unit == "week to go")
        let ahead = try Self.hero(.phase, ["daysToGo": 60, "startsOn": "2026-12-14"])
        #expect(ahead.tag.hasPrefix("Starts ") && ahead.tag.contains("14"))
        let today = try Self.hero(.raceDay, ["daysToGo": 0])
        #expect(today.title == "Good luck" && today.number == "Race day" && today.unit == nil)
    }

    @Test("A race a check-in holds has the plan's own words, and race day no number")
    func heldRace() throws {
        let held = "Do not race while you are recovering."
        let ahead = try Self.hero(.heldRace, ["daysToGo": 5, "calm": true])
        #expect(ahead.title == "No racing for now" && ahead.supporting == held && ahead.tone == .calm)
        let today = try Self.hero(.heldRace, ["daysToGo": 0, "calm": true, "heldRace": "Rest on race day."])
        #expect(today.title == "No racing today" && today.supporting == "Rest on race day.")
        #expect(today.number == nil && today.unit == nil)
    }

    @Test("A plan that is over tells nobody to run on a day that rests")
    func over() throws {
        let over = try Self.hero(.over)
        #expect(over.tag == "Finished" && over.number == nil && over.supporting == PlanPageText.overText)
        let rests = try Self.hero(.over, ["rests": true, "calm": true])
        #expect(rests.supporting == PlanPageText.overRest && rests.tone == .calm)
        #expect(try Self.hero(.raceRun).title == "You ran your race")
    }

    // MARK: - Weeks

    @Test("The page opens on the week of today, or the nearest before the start and after the race")
    func openWeek() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let saved = try #require(await Self.model(fixture).snapshot?.saved)
        let page = try #require(saved.page)
        let open = try #require(page.weeks.first { $0.week.weekNumber == page.openWeek })
        #expect(open.week.isCurrent && open.week.days.contains { $0.date == fixture.clock.today })

        let after = try #require(await Self.model(fixture, days: 400).snapshot?.saved)
        #expect(after.page?.openWeek == after.weekRange.upperBound)

        let early = PlanModel(context: PlanFixture.context(try PlanFixture.storeWithPlan()))
        await early.load()
        #expect(early.snapshot?.saved?.page?.openWeek == 1)
    }

    @Test("A week picked by hand stays until the plan or its open week changes")
    func pickedWeek() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let model = await Self.model(fixture)
        let saved = try #require(model.snapshot?.saved)
        let open = try #require(saved.page).openWeek
        #expect(model.shownWeek(of: saved) == open)

        model.segment = .season
        model.openWeek(open + 1, of: saved)
        #expect(model.segment == .week && model.shownWeek(of: saved) == open + 1)
        await model.load()
        #expect(model.shownWeek(of: try #require(model.snapshot?.saved)) == open + 1)

        // There is no week before the first or after the last.
        model.showWeek(saved.weekRange.upperBound + 1, of: saved)
        model.showWeek(saved.weekRange.lowerBound - 1, of: saved)
        #expect(model.shownWeek(of: saved) == open + 1)

        let later = try #require(await Self.model(fixture, days: 7).snapshot?.saved)
        #expect(model.shownWeek(of: later) == later.page?.openWeek)
    }

    @Test("A day without a run matched yet says so once it is over")
    func states() {
        #expect(PlanPageText.state(.planned, isPast: true) == "Not matched yet")
        #expect(PlanPageText.state(.planned, isPast: true, wasRun: true) == nil)
        #expect(PlanPageText.state(.planned, isPast: false) == "Planned")
        #expect(PlanPageText.state(.today, isPast: false) == "Today")
        #expect(PlanPageText.state(.partlyDone, isPast: true) == "Partly done")
    }

    @Test("A run can be unlinked whenever there is one, also when it has no mark, in the week and beside the agenda")
    func unlink() async throws {
        func standing(_ state: String, run: String?) throws -> PlanSessionStanding {
            var session: [String: Any] = [
                "key": "2026-09-01.0", "type": "easy", "title": "Easy run", "state": state, "bars": [Any](),
                "lengthFraction": 1, "isHard": false,
            ]
            session["matchedRunId"] = run
            let data = try JSONSerialization.data(withJSONObject: session)
            return PlanSessionStanding(try JSONDecoder().decode(PlanWeekSession.self, from: data), isPast: true)
        }
        let unmarked = try standing("planned", run: "7")
        #expect(!unmarked.hasMark && unmarked.canUnlink)
        let waiting = try standing("planned", run: nil)
        #expect(waiting.hasMark && !waiting.canUnlink)
        #expect(try standing("partly_done", run: "7") == PlanSessionStanding(wire: "partial"))
        #expect(PlanSessionStanding(wire: "pending").canUnlink == false)

        // The day beside the iPad's agenda goes by the week's page, which leaves out verdicts on held days.
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let page = try #require(await Self.model(fixture).snapshot?.saved?.page)
        for week in page.weeks.map(\.week) {
            let standings = PlanSelectedDay.standings(week)
            for day in week.days {
                for session in day.sessions {
                    #expect(standings[session.key] == PlanSessionStanding(session, isPast: day.isPast))
                }
            }
        }
    }

    // MARK: - Check-ins

    @Test("The days a fever holds say what was planned and never why")
    func heldDays() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        try checkIns.answer(.systemic, fixture.store.mode, clock: fixture.clock)
        let page = try #require(await Self.model(fixture, checkIns).snapshot?.saved?.page)
        let open = try #require(page.weeks.first { $0.week.weekNumber == page.openWeek })
        #expect(open.showsHold && open.caps == nil && !open.held.isEmpty)
        for change in page.weeks.flatMap(\.held.values) {
            let words = PlanPageText.held(change)
            #expect(words.hasPrefix("Planned: ") || words == PlanPageText.heldRace)
            for why in ["fever", "ill", "pain"] {
                #expect(!words.lowercased().split(whereSeparator: { !$0.isLetter }).contains(Substring(why)))
            }
        }
    }

    @Test("A race ahead or held is not marked done, on iPhone and iPad; every other session can be")
    func raceMarks() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let toRace = TodayFixture.daysToRace
        func marks(_ checkIns: CheckInStore = CheckInStore(), days: Int) async throws -> (race: Bool, others: [Bool]) {
            let page = try #require(await Self.model(fixture, checkIns, days: days).snapshot?.saved?.page)
            let sessions = page.weeks.flatMap { $0.week.days }.flatMap(\.sessions).filter { $0.state != .rest }
            let race = try #require(sessions.last { $0.type == "race" })
            return (page.canBeDone(race.key), sessions.filter { $0.type != "race" }.map { page.canBeDone($0.key) })
        }
        let ahead = try await marks(days: toRace - 1)
        #expect(!ahead.race && !ahead.others.isEmpty && ahead.others.allSatisfy { $0 })
        #expect(try await marks(days: toRace).race)
        #expect(try await marks(days: toRace + 1).race)

        let checkIns = CheckInStore()
        let raceDay = SessionFixture.clock(fixture, days: toRace)
        try checkIns.answer(.systemic, fixture.store.mode, clock: raceDay)
        #expect(try await !marks(checkIns, days: toRace).race)
    }

    @Test("A stop leaves no page of the plan, not the next day, after a restart or through a rebuild")
    func stop() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        let model = await Self.model(fixture, checkIns)
        #expect(model.snapshot?.isStopped == false)
        await model.runCheckIn(.cardiac)
        #expect(model.snapshot?.isStopped == true && model.snapshot?.saved?.page == nil)

        // Neither a rebuild nor an undo gets around it, and neither changes the plan.
        let before = try fixture.store.savedPlan()
        await model.replanNow()
        await model.undo()
        #expect(model.snapshot?.isStopped == true && model.snapshot?.saved?.page == nil)
        #expect(try fixture.store.savedPlan()?.planJson == before?.planJson)

        // A new model is the app after a restart; the next day and the next week do not end the stop either.
        for days in [1, 7] {
            let later = await Self.model(fixture, checkIns, days: days)
            #expect(later.snapshot?.isStopped == true && later.snapshot?.saved?.page == nil)
        }

        // Without a plan the form does not come back while it lasts.
        await model.delete()
        #expect(model.snapshot?.saved == nil && model.snapshot?.isStopped == true)
    }

    // MARK: - Delete

    @Test("A deleted plan comes back with its progress and one undo, until another plan is made")
    func deleteAndRestore() async throws {
        let (store, context) = try PlanFixture.adaptStore("delete-undo")
        let model = PlanModel(context: context)
        await model.load()
        await model.replanNow()
        let key = try #require(model.snapshot?.saved?.page?.weeks.flatMap(\.week.days).flatMap(\.sessions).first?.key)
        await model.mark(key, action: .skipped)
        let plan = try #require(try store.savedPlan())
        let marks = try store.planProgress(planId: plan.planId).overrides

        await model.delete()
        #expect(model.snapshot?.saved == nil && model.snapshot?.canRestore == true)
        #expect(try store.savedPlan() == nil && store.previousPlan() == nil)
        #expect(try store.planProgress(planId: plan.planId).entries.isEmpty)

        await model.restore()
        #expect(model.adaptMessage == PlanPageText.restored)
        #expect(try store.savedPlan() == plan)
        #expect(try store.previousPlan() != nil)
        #expect(try store.planProgress(planId: plan.planId).overrides == marks)
        #expect(model.snapshot?.canRestore == false)

        await model.delete()
        model.form.raceDate = "2027-04-11"
        await model.create()
        #expect(model.snapshot?.saved != nil && model.snapshot?.canRestore == false)
        let made = try store.savedPlan()
        await model.restore()
        #expect(model.adaptMessage == PlanPageText.restoreFailed)
        #expect(try store.savedPlan() == made)
    }

    // MARK: - Words

    @Test("The page is named after the race, with its day and goal, but no goal for a race that is held")
    func names() async throws {
        let model = PlanModel(context: PlanFixture.context(try PlanFixture.storeWithPlan()))
        await model.load()
        let saved = try #require(model.snapshot?.saved)
        #expect(saved.name == "10K plan")
        #expect(saved.line?.hasSuffix("Goal 45:00") == true)

        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        let raceDay = SessionFixture.clock(fixture, days: TodayFixture.daysToRace)
        try checkIns.answer(.systemic, fixture.store.mode, clock: raceDay)
        let held = try #require(await Self.model(fixture, checkIns, days: TodayFixture.daysToRace).snapshot?.saved)
        #expect(held.page?.hero.subject == .heldRace)
        #expect(held.line?.contains("Goal") != true)
        #expect(!PlanHeroContent(try #require(held.page?.hero)).words.contains(PlanPageText.raceDay))
    }

    @Test("A reason's dates are written as the phone writes them")
    func reasons() {
        let reason = PlanPageText.reason("Your break ended on 2027-01-13, so 2027-01-14 is easy.")
        #expect(!reason.contains("2027-01") && reason.contains(PlanDates.day("2027-01-13")))
    }
}
