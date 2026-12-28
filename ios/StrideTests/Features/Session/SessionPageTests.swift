import Foundation
import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// The session page (IOS-122; Android `SessionScreenTest` and `SessionViewModelTest`): what the hero says and offers, that
/// a stop shows nothing else, that the watch gets the steps on the page, and that a mark is stored.
@MainActor
@Suite("Session page")
struct SessionPageTests {
    @Test("Today's session: its number, time, steps, and the marks")
    func today() throws {
        let model = try SessionFixture.model()
        let hero = SessionHeroContent(model)
        #expect(hero.tone == .go && hero.tag == SessionText.tagToday && hero.title == "Interval run")
        #expect(hero.number == "7.5" && hero.unit == "km")
        #expect(hero.supporting == "About 39m, with 10 min at 4:16 /km")
        #expect(hero.steps == model.session.steps && hero.details == model.session.description)
        #expect(hero.marks && hero.run == nil && hero.change == nil)
        #expect(!model.skipsAhead && !model.canClear && model.reason == nil)
        #expect(!model.detail.steps.isEmpty)
    }

    @Test("Every state has its word, and only what it allows")
    func states() throws {
        let done = SessionHeroContent(try SessionFixture.marked("completed"))
        #expect(done.tag == SessionText.tagDone && done.run == 7 && !done.marks)
        #expect(done.supporting == "39m, 4:16 /km")
        #expect(try SessionFixture.marked("completed").canClear)

        let skipped = SessionHeroContent(try SessionFixture.marked("skipped"))
        #expect(skipped.tag == SessionText.tagSkipped && skipped.tone == .calm && !skipped.marks)
        #expect(try SessionFixture.marked("skipped").canClear)

        let missed = SessionHeroContent(try SessionFixture.marked("missed"))
        #expect(missed.tag == SessionText.tagMissed && missed.tone == .calm && missed.marks)
        #expect(try !SessionFixture.marked("missed").canClear)

        #expect(SessionHeroContent(try SessionFixture.marked("partial")).tag == SessionText.tagPartial)

        let ahead = try SessionFixture.model { $0["isToday"] = false }
        #expect(SessionHeroContent(ahead).tag == SessionText.tagPlanned)
        #expect(!SessionHeroContent(ahead).marks && ahead.skipsAhead)

        let suggested = try SessionFixture.model("no plan")
        #expect(SessionHeroContent(suggested).tag == SessionText.tagSuggested && !SessionHeroContent(suggested).marks)
        #expect(suggested.reason != nil && suggested.key == nil && !suggested.skipsAhead)
    }

    @Test("A changed session says what was planned, what changed it, and each only once")
    func changed() throws {
        let eased = try SessionFixture.model("a hard day eased by the readings")
        let hero = SessionHeroContent(eased)
        #expect(hero.tone == .caution && hero.tag == SessionText.tagChanged)
        #expect(hero.change == eased.change?.sentence)
        // The sentence names the planned session.
        #expect(hero.struck == nil)

        let pain = try SessionFixture.model("mild pain")
        #expect(SessionHeroContent(pain).struck == "Interval run")
        // The hero has said why.
        #expect(pain.reason == nil)
    }

    @Test("A race a check-in rules out has no target, no steps, no workout, and nothing about how to race")
    func heldRace() throws {
        let model = try SessionFixture.model("race day with a head cold")
        let hero = SessionHeroContent(model)
        #expect(model.isHeldRace && model.detail.steps.isEmpty)
        #expect(hero.words.allSatisfy { $0.range(of: #"\d:\d\d"#, options: .regularExpression) == nil })
        #expect(hero.change == "Do not race while you are recovering.")
    }

    nonisolated private static let stops = [
        "a cardiac sign", "the day after a cardiac sign", "a warning sign in a pain note",
        "an answer that cannot be read", "a plan state that cannot be read",
    ]

    @Test("While training is stopped there is no session to show", arguments: stops)
    func goldenStops(_ name: String) throws {
        let page = try SessionFixture.page(name)
        #expect(page.kind == .halted && page.model == nil && !page.messages.isEmpty)
    }

    @Test("A stop hides every day's session, ahead, past and today, and sends nothing to the watch")
    func stopped() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let planned = try SessionFixture.planned("easy", in: fixture)
        #expect(planned.content.page.kind == .session)

        let checkIns = CheckInStore()
        try checkIns.answer(.cardiac, .real, clock: fixture.clock)
        let context = SessionFixture.context(fixture, checkIns)
        for date in [planned.date, fixture.clock.today, "2026-12-08"] {
            let content = try SessionLoader.load(date: date, index: 0, context: context)
            #expect(content.page.kind == .halted && content.page.model == nil && content.watch == nil, "\(date)")
            // The page says what Today says.
            let stop = try #require(content.stop)
            let hero = TodayHeroContent(stop)
            #expect(hero.tone == .stop && hero.emergency == PlanAdaptText.emergency && !hero.lines.isEmpty)
        }
        #expect(try WatchWeekLoader.sessions(context: context).isEmpty)
    }

    @Test("Send to Apple Watch sends the steps on the page, also on a day the readings eased")
    func watchSendsWhatThePageShows() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try TodayFixture.unlinkToday(fixture)
        let before = try Self.sent(fixture)
        // A bad night: the engine makes today's hard session an easy one.
        try fixture.store.write { db in
            try db.execute(
                sql: "UPDATE daily_wellness SET resting_hr = 66, hrv_last_night_ms = 25, sleep_sec = 14400 WHERE date = ?",
                arguments: [fixture.clock.today])
        }
        let after = try Self.sent(fixture)
        #expect(after.page.change != nil && after.page.session.title != before.page.session.title)
        #expect(before.workout != after.workout)
        for sent in [before, after] {
            #expect(sent.shown == sent.steps, "\(sent.page.session.title)")
        }
    }

    /// Today's session on its page and as the watch gets it.
    private struct Sent {
        let page: SessionPage.Model
        let workout: WatchWorkoutPlan
        /// How many steps the page lists, repeats included, and the watch's.
        let shown: Int
        let steps: Int
    }

    private static func sent(_ fixture: TodayFixture.Synced) throws -> Sent {
        let context = SessionFixture.context(fixture)
        let content = try SessionLoader.load(date: fixture.clock.today, index: 0, context: context)
        #expect(content.watch != nil)
        let model = try #require(content.page.model)
        let session = try #require(try WatchWeekLoader.sessions(context: context).first { $0.key == model.key })
        // The same workout as the engine's day has beside the page.
        let day = try TodayLoader(fixture.store, context: context).day(fixture.clock).day
        #expect(try day.watchWeek().contains(session))
        let workout = session.workout
        return Sent(
            page: model, workout: workout,
            shown: model.detail.steps.reduce(0) { $0 + $1.repeat * $1.parts.count },
            steps: workout.blocks.reduce(0) { $0 + $1.iterations * $1.steps.count }
                + [workout.warmup, workout.cooldown].compactMap { $0 }.count)
    }

    @Test("The race goes to the watch the day before, and not when a check-in holds it")
    func heldRaceIsNotSent() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        // Weeks before, the watch does not take it yet.
        #expect(try SessionFixture.planned("race", in: fixture).content.watch == nil)

        let eve = TodayFixture.daysToRace - 1
        let raceDay = SessionFixture.clock(fixture, days: TodayFixture.daysToRace).today
        let checkIns = CheckInStore()
        let context = SessionFixture.context(fixture, checkIns, days: eve)
        let healthy = try SessionLoader.load(date: raceDay, index: 0, context: context)
        #expect(healthy.watch != nil && healthy.page.model?.isHeldRace == false)

        try checkIns.answer(.aboveNeck, .real, clock: context.clock)
        let held = try SessionLoader.load(date: raceDay, index: 0, context: context)
        #expect(held.watch == nil && held.page.model?.isHeldRace == true)
        #expect(held.page.model?.detail.steps.isEmpty == true)
    }

    @Test("The page follows the units")
    func units() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let planned = try SessionFixture.planned("easy", in: fixture)
        let miles = try SessionLoader.load(
            date: planned.date, index: 0, context: SessionFixture.context(fixture, units: .imperial))
        #expect(planned.content.page.model?.session.unit == "km" && miles.page.model?.session.unit == "mi")
        #expect(miles.page.model?.detail.steps.first?.parts.first?.paceText?.contains("/mi") != false)
    }

    @Test("A mark is stored, shown and can be cleared")
    func marks() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let planned = try SessionFixture.planned("easy", in: fixture)
        let model = SessionPageModel(date: planned.date, index: 0, context: SessionFixture.context(fixture))
        await model.load()
        await model.mark(.skipped)
        #expect(Self.status(model) == .skipped)
        #expect(model.message == "Skipped. No need to catch up." && model.marks == 1 && model.failures == 0)
        await model.mark(.unlink)
        #expect(Self.status(model) == nil && model.message == "Mark cleared")
    }

    private static func status(_ model: SessionPageModel) -> SessionPage.Model.Status? {
        guard case .loaded(let content) = model.state else { return nil }
        return content.page.model?.status
    }

    @Test("A mark that is not saved says so, and one before the page is read does nothing")
    func markFails() async throws {
        struct NotSaved: Error {}
        let page = try SessionFixture.page("a normal day")
        let model = SessionPageModel(source: { SessionContent(page: page) }, marking: { _, _ in throw NotSaved() })
        await model.mark(.done)
        #expect(model.message == nil)
        await model.load()
        await model.mark(.done)
        #expect(model.message == SessionText.markFailed && model.failures == 1 && model.marks == 0)
    }

    @Test("A read error shows the error state, and Try again reads again")
    func retries() async throws {
        let page = try SessionFixture.page("a normal day")
        let calls = Mutex(0)
        let model = SessionPageModel(source: {
            let first = calls.withLock { count in
                count += 1
                return count == 1
            }
            if first { throw TodayLoader.NoDatabase() }
            return SessionContent(page: page)
        })
        await model.load()
        #expect(model.state == .failed)
        await model.retry()
        #expect(model.state == .loaded(SessionContent(page: page)))
    }

    @Test("A slow older load cannot bring back a session a stop has taken away")
    func newestLoadWins() async throws {
        let before = SessionContent(page: try SessionFixture.page("a normal day"))
        let stop = SessionContent(page: try SessionFixture.page("a cardiac sign"))
        let gate = DispatchSemaphore(value: 0)
        let calls = Mutex(0)
        let model = SessionPageModel(source: {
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

    @Test("Only pages that exist are linked")
    func links() {
        #expect(Route.session(date: TodayFixture.day, index: 0).hasScreen)
        #expect(SessionPageContent.coach(TodayFixture.day).hasScreen)
    }
}
