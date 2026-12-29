import Foundation
import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// A stop takes the place of the whole race page (IOS-141): with a race, without one, without a plan, and while the page
/// is open.
@MainActor
@Suite("Race page stop", .appCheckInsStayEmpty)
struct RaceStopTests {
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

        try Self.expectStoppedWithoutRace(fixture, checkIns)

        try checkIns.clinicianCleared(.real, clock: fixture.clock)
        #expect(try RaceFixture.content(fixture, checkIns, days: 1).page.kind == .none)
        try RaceFixture.savePlan(fixture)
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
        try Self.expectStoppedWithoutRace(fixture, checkIns)
    }

    /// Without a race to come the stop still takes the place of "No race yet" and the way to make a plan.
    private static func expectStoppedWithoutRace(_ fixture: TodayFixture.Synced, _ checkIns: CheckInStore) throws {
        #expect(try RaceFixture.content(fixture, checkIns, days: 1).hasRace)
        try RaceFixture.savePlan(fixture, withoutRace: true)
        let fitness = try RaceFixture.content(fixture, checkIns, days: 1)
        try expectStopped(fitness, "with a plan to build fitness")
        try fixture.store.deletePlan()
        let none = try RaceFixture.content(fixture, checkIns, days: 1)
        try expectStopped(none, "without a plan")
        // Nothing was set up for a race, so the page does not say that it is kept.
        #expect(!fitness.hasRace && !none.hasRace)
    }

    @Test("A stop that comes while the page is open takes its place, and VoiceOver says so")
    func stoppedWhileOpen() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try fixture.store.deletePlan()
        let checkIns = CheckInStore()
        let model = RacePageModel(context: SessionFixture.context(fixture, checkIns))
        await model.load()
        guard case .loaded(let before) = model.state else {
            Issue.record("not loaded")
            return
        }
        #expect(before.page.kind == .none && !before.isStopped && RaceScreen.warning(model.state) == nil)
        try checkIns.answer(.cardiac, .real, clock: fixture.clock)
        await model.load()
        guard case .loaded(let after) = model.state else {
            Issue.record("not loaded after the answer")
            return
        }
        try Self.expectStopped(after, "while open")
        #expect(RaceScreen.warning(model.state) == PlanAdaptText.checkInStopTitle)
    }

    @Test("When only the race cannot be worked out, today's session does not stand under the stop")
    func stoppedOverANormalDay() throws {
        let page = try RaceFixture.page("an answer that cannot be read")
        let content = RaceContent(page: page, today: try TodayFixture.page("a normal day"))
        #expect(content.isStopped && content.stop == nil && !content.page.messages.isEmpty)
        let stop = RaceContent(page: page, today: try TodayFixture.page("an answer that cannot be read"))
        #expect(stop.stop != nil)
    }

    private static func expectStopped(_ content: RaceContent, _ when: Comment) throws {
        #expect(content.isStopped && content.page.kind == .halted, when)
        #expect(content.page.ahead == nil && content.page.passed == nil && content.page.hold == nil, when)
        // The page says what Today says.
        let hero = TodayHeroContent(try #require(content.stop, when))
        #expect(hero.tone == .stop && !hero.lines.isEmpty, when)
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
