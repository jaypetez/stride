import Foundation
import StrideEngine
import Testing

@testable import Stride

/// Today, the widget, the Siri answer and the morning report after the "How do you feel?" check-in (#1129, #1130): the
/// answer given on the plan screen changes today's session, a sync never brings the session back, none of them suggests
/// a workout the illness rules forbid, and what leaves the app never says why (ADR 0011).
@MainActor
@Suite("Today after a check-in", .appCheckInsStayEmpty)
struct TodayCheckInTests {
    /// Answers `symptom` on the plan screen, keeping it in `checkIns`.
    private static func answer(
        _ symptom: CheckInSymptom, _ fixture: TodayFixture.Synced, _ checkIns: CheckInStore
    ) async {
        await PlanModel(context: context(fixture, checkIns, fixture.clock)).runCheckIn(symptom)
    }

    static func context(
        _ fixture: TodayFixture.Synced, _ checkIns: CheckInStore, _ clock: StrideClock
    ) -> PlanContext {
        PlanContext(
            store: { fixture.store }, clock: clock, units: { .metric }, preferences: fixture.preferences,
            checkIns: checkIns)
    }

    /// What a sync runs on the plan once its runs are stored.
    private static func sync(_ fixture: TodayFixture.Synced) throws {
        try PlanProgressRefresher(store: fixture.store, preferences: fixture.preferences, clock: fixture.clock)
            .refresh()
        try PlanAdaptationRunner(preferences: fixture.preferences, clock: fixture.clock)
            .afterSync(store: fixture.store)
    }

    /// Nothing to train by, on the screen or outside the app, and no word outside it of what was answered.
    private static func expectStopped(_ loader: TodayLoader, _ why: Comment) throws {
        let page = try loader.load()
        #expect(page.report.answer.kind == .halted, why)
        #expect(page.report.answer.session == nil && page.report.answer.others.isEmpty, why)
        let hero = TodayHeroContent(page)
        #expect(hero.tone == .stop, why)
        #expect(hero.number == nil && hero.steps.isEmpty && hero.details == nil, why)
        let widget = try loader.widget()
        #expect(widget.kind == "halted" && widget.sessions.isEmpty && widget.note == nil, why)
        let morning = try loader.morningReport()
        #expect(morning.halted && !morning.planSession, why)
        #expect(morning.body.hasSuffix("Coaching is paused today. Open Stride to see why."), why)
        for text in [widget.answer, morning.title, morning.body] {
            expectNoReason(text, why)
        }
    }

    /// ADR 0011: what leaves the app says "rest" or "easy" and never why.
    private static func expectNoReason(_ text: String, _ why: Comment) {
        let words = [
            "chest", "dizz", "faint", "heart", "fever", "ill", "sick", "cold", "symptom", "clinician", "doctor", "pain",
            "readiness",
        ]
        for word in words {
            #expect(
                text.range(of: "\\b\(word)", options: [.regularExpression, .caseInsensitive]) == nil, why)
        }
    }

    @Test("A cardiac answer stops Today and every other surface, also after a sync")
    func cardiacStopSurvivesASync() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        let loader = TodayFixture.loader(fixture, checkIns)
        #expect(try loader.load().report.answer.session != nil)
        #expect(try loader.widget().kind == "session")

        await Self.answer(.cardiac, fixture, checkIns)
        try Self.expectStopped(loader, "answered")
        #expect(try loader.widget().answer.contains("Coaching is paused today"))
        try Self.sync(fixture)
        try Self.expectStopped(loader, "after a sync")
    }

    @Test("A cardiac stop holds the next day, after a restart, whichever plan is saved, with none and after an undo")
    func stopHoldsWithEveryPlan() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let folder = FileManager.default.temporaryDirectory.appending(
            component: "today-\(UUID().uuidString)", directoryHint: .isDirectory)
        defer { try? FileManager.default.removeItem(at: folder) }
        let first = CheckInStore(directory: folder)
        await Self.answer(.cardiac, fixture, first)
        // A milder answer never lifts it, and it cannot be deleted.
        await Self.answer(.none, fixture, first)
        try first.deleteIllness(in: fixture.store, clock: fixture.clock)

        // A new store reads the file, as the app does when it starts again.
        let checkIns = CheckInStore(directory: folder)
        let tomorrow = TodayFixture.loader(fixture, checkIns, days: 1)
        try Self.expectStopped(tomorrow, "the next day")
        try fixture.store.deletePlan()
        try Self.expectStopped(tomorrow, "without a plan")
        // Made as if nobody had answered: the stop does not live in the plan.
        let unaware = Self.context(fixture, CheckInStore(), tomorrow.clock)
        guard case .created = try PlanLoader.create(PlanFixture.tenK, context: unaware) else {
            Issue.record("the plan was not created")
            return
        }
        try Self.expectStopped(tomorrow, "with a new plan")
        await PlanModel(context: Self.context(fixture, checkIns, tomorrow.clock)).undo()
        try Self.expectStopped(tomorrow, "after an undo")
        try Self.expectStopped(TodayFixture.loader(fixture, checkIns, days: 200), "much later")

        try checkIns.clinicianCleared(fixture.store.mode, clock: tomorrow.clock)
        #expect(try tomorrow.load().report.answer.kind != .halted)
    }

    @Test("An answer that cannot be read stops Today until the runner answers again, and cannot be deleted")
    func unreadableAnswer() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let folder = FileManager.default.temporaryDirectory.appending(
            component: "today-\(UUID().uuidString)", directoryHint: .isDirectory)
        defer { try? FileManager.default.removeItem(at: folder) }
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try Data("not a check-in".utf8).write(to: folder.appending(component: CheckInStore.fileName))
        let checkIns = CheckInStore(directory: folder)
        for days in [0, 1, 200] {
            let loader = TodayFixture.loader(fixture, checkIns, days: days)
            try checkIns.deleteAnswers(in: fixture.store, clock: loader.clock)
            try Self.expectStopped(loader, "day \(days)")
            #expect(TodayHeroContent(try loader.load()).actions == [.checkInAgain(.illness)])
        }
        // The lost file may have held a pain answer too: that one is asked for next, and only then training goes on.
        await Self.answer(.none, fixture, checkIns)
        let half = try TodayFixture.loader(fixture, checkIns).load()
        #expect(half.report.answer.kind == .halted && !half.report.checkIn.unreadable)
        #expect(TodayHeroContent(half).actions == [.checkInAgain(.pain)])
        let fine = PainReport(area: .knee, severity: .none, changesStride: false, since: fixture.clock.today, note: nil)
        try checkIns.answer(fine, in: fixture.store, clock: fixture.clock)
        #expect(try TodayFixture.loader(fixture, checkIns).load().report.answer.kind != .halted)
    }

    @Test("A plan that cannot be read shows no training, not a suggestion in its place")
    func unreadablePlan() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try fixture.store.savePlan(id: "broken", json: "{", keepingPrevious: false)
        let loader = TodayFixture.loader(fixture, CheckInStore())
        try Self.expectStopped(loader, "unreadable plan")
        let page = try loader.load()
        #expect(page.planUnreadable)
        let hero = TodayHeroContent(page)
        #expect(hero.title == TodayText.planUnreadableTitle && hero.emergency == nil)
    }

    @Test("A fever rests, feeling fine does not end it, and deleting the answer brings the plan back")
    func feverUntilDeleted() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        // The demo runner has already run today, and the illness rules leave a session already run alone.
        try TodayFixture.unlinkToday(fixture)
        let checkIns = CheckInStore()
        let loader = TodayFixture.loader(fixture, checkIns)
        let before = try loader.load()

        for answer in [CheckInSymptom.systemic, .none] {
            await Self.answer(answer, fixture, checkIns)
            let page = try loader.load()
            #expect(page.report.answer.kind == .rest)
            #expect(page.report.answer.session == nil)
            #expect(!page.report.askIfDone)
            #expect(page.report.checkIn.phase == .rest)
            let widget = try loader.widget()
            #expect(widget.kind == "rest" && widget.sessions.isEmpty)
            Self.expectNoReason(widget.answer, "the widget")
            let morning = try loader.morningReport()
            Self.expectNoReason(morning.title + " " + morning.body, "the notification")
        }

        try checkIns.deleteIllness(in: fixture.store, clock: fixture.clock)
        let after = try loader.load()
        #expect(after.report == before.report && after.report.checkIn.phase == nil)
    }

    @Test("A head cold eases the day, and what leaves the app says only easy")
    func headCold() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try TodayFixture.unlinkToday(fixture)
        let checkIns = CheckInStore()
        let loader = TodayFixture.loader(fixture, checkIns)
        await Self.answer(.aboveNeck, fixture, checkIns)
        let answer = try loader.load().report.answer
        #expect(answer.change?.kind == .eased)
        #expect(answer.session?.isHard == false)
        let morning = try loader.morningReport()
        for text in [try loader.widget().answer, morning.title, morning.body] {
            Self.expectNoReason(text, "a head cold")
        }
    }

    @Test("A session run before a fever was reported is shown as run, not as something to do")
    func sessionAlreadyRun() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        await Self.answer(.systemic, fixture, checkIns)
        let loader = TodayFixture.loader(fixture, checkIns)
        let answer = try loader.load().report.answer
        #expect(answer.kind == .done)
        #expect(answer.session?.done == true)

        // The widget, Siri and the morning report say it too, with nothing to run by.
        let widget = try loader.widget()
        #expect(widget.kind == "done")
        #expect(widget.sessions.isEmpty)
        #expect(widget.answer.hasPrefix("Already run today: "))
        #expect(try loader.morningReport().body.hasSuffix(widget.answer))
    }

    @Test("An answer that holds or stops today takes the morning notification back; feeling fine does not")
    func withdrawsTheMorningReport() async throws {
        let cases: [(CheckInSymptom, Int)] = [(.none, 0), (.aboveNeck, 1), (.systemic, 1), (.cardiac, 1)]
        for (symptom, cancels) in cases {
            let fixture = try TodayFixture.demoAfterSync()
            defer { fixture.cleanUp() }
            let notifier = FakeMorningNotifier()
            let context = PlanContext(
                store: { fixture.store }, clock: fixture.clock, units: { .metric }, preferences: fixture.preferences,
                checkIns: CheckInStore(), notifier: notifier)
            let model = PlanModel(context: context)
            let follower = CheckInFollower(
                context: context, scheduler: FakeWatchScheduler(.notDetermined), memory: try emptyMemory())
            follower.start()
            await model.runCheckIn(symptom)
            try await follower.settle(runs: 1)
            #expect(notifier.cancelCount == cancels, "\(symptom)")
            // Clearing a stop leaves nothing held.
            if symptom == .cardiac {
                await model.changeCheckIn { try $0.clinicianCleared($1.mode, clock: $2) }
                try await follower.settle(runs: 2)
                #expect(notifier.cancelCount == cancels)
            }
        }
    }

    private func emptyMemory() throws -> WatchSendMemory {
        let defaults = try #require(UserDefaults(suiteName: "today-check-in-watch"))
        defaults.removePersistentDomain(forName: "today-check-in-watch")
        return WatchSendMemory(defaults: defaults)
    }

    @Test("The check-in works without a plan")
    func withoutAPlan() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try fixture.store.deletePlan()
        let checkIns = CheckInStore()
        let model = PlanModel(
            context: PlanContext(
                store: { fixture.store }, clock: fixture.clock, units: { .metric }, preferences: fixture.preferences,
                checkIns: checkIns))
        model.setCheckInOpen(true)
        await model.runCheckIn(.cardiac)
        #expect(model.checkIn.result?.halted == true)
        #expect(model.checkIn.kept?.stopped == true)
        await model.changeCheckIn { try $0.clinicianCleared($1.mode, clock: $2) }
        // Nothing of the ended answer stays on the sheet, which closes.
        #expect(model.checkIn == PlanCheckInState())
        // Today and every other screen listen to these.
        #expect(checkIns.writes == 2)
    }
}
