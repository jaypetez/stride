import Foundation
import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// What a check-in leaves of the pacing page (IOS-142), and what another plan leaves of the race it was set up for.
@MainActor
@Suite("Race pacing: stops, holds and another race", .appCheckInsStayEmpty)
struct PacingStopTests {
    /// A target, a course and a forecast, so that there is something a stop must not show.
    private static func setUp(_ fixture: TodayFixture.Synced) throws {
        try fixture.store.updateRacePlan(raceDate: PacingFixture.raceDate) { row in
            row.targetSec = 6_000
            row.startTime = "09:30"
            row.tempC = 12
            row.dewPointC = 7
            row.course = "0.0,10.0 21097.0,42.5"
            row.courseName = "city.gpx"
            row.splitsReady = true
        }
    }

    private static func expectStopped(_ content: PacingContent, _ when: Comment) throws {
        #expect(content.isStopped && content.ahead == nil && content.page.ahead == nil, when)
        let hero = TodayHeroContent(try #require(content.stop, when))
        #expect(hero.tone == .stop && !hero.lines.isEmpty, when)
    }

    @Test("A stop leaves no target, split or band: the next day, with a new plan, and without one")
    func stopped() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try Self.setUp(fixture)
        let checkIns = CheckInStore()
        #expect(try PacingFixture.content(fixture, checkIns).ahead?.band != nil)
        try checkIns.answer(.cardiac, .real, clock: fixture.clock)
        for days in [0, 1, TodayFixture.daysToRace, TodayFixture.daysToRace + 1] {
            try Self.expectStopped(try PacingFixture.content(fixture, checkIns, days: days), "day \(days)")
        }
        try RaceFixture.savePlan(fixture, id: "another")
        let another = try PacingFixture.content(fixture, checkIns, days: 1)
        try Self.expectStopped(another, "with a new plan")
        try RaceFixture.savePlan(fixture, withoutRace: true)
        let fitness = try PacingFixture.content(fixture, checkIns, days: 1)
        try Self.expectStopped(fitness, "with a plan to build fitness")
        try fixture.store.deletePlan()
        let none = try PacingFixture.content(fixture, checkIns, days: 1)
        try Self.expectStopped(none, "without a plan")
        #expect(another.hasRace && !fitness.hasRace && !none.hasRace)
    }

    @Test("Answers that cannot be read stop the page too")
    func unreadable() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try Self.setUp(fixture)
        let folder = FileManager.default.temporaryDirectory.appending(
            component: "pacing-\(UUID().uuidString)", directoryHint: .isDirectory)
        defer { try? FileManager.default.removeItem(at: folder) }
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try Data("not a check-in".utf8).write(to: folder.appending(component: CheckInStore.fileName))
        try Self.expectStopped(try PacingFixture.content(fixture, CheckInStore(directory: folder)), "unreadable")
    }

    @Test("A race a check-in holds has nothing to pace, and what was set up is there again afterwards")
    func held() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try Self.setUp(fixture)
        let checkIns = CheckInStore()
        let eve = SessionFixture.clock(fixture, days: TodayFixture.daysToRace - 1)
        try checkIns.answer(.systemic, .real, clock: eve)
        let content = try PacingFixture.content(fixture, checkIns, days: TodayFixture.daysToRace - 1)
        #expect(content.page.state.kind == .held && content.ahead == nil && content.page.ahead == nil)
        #expect(!String(describing: content.page).contains("1:40:00"))
        try checkIns.takeBack(.real, clock: eve)
        let after = try PacingFixture.content(fixture, checkIns, days: TodayFixture.daysToRace - 1)
        #expect(after.ahead?.splits?.goalSec == 6_000 && after.ahead?.courseName == "city.gpx")
    }

    @Test("A stop that comes while the page is open takes its place: nothing is saved or read for it")
    func whileOpen() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        let model = PacingPageModel(context: SessionFixture.context(fixture, checkIns))
        await model.load()
        #expect(PacingScreen.warning(model.state) == nil)
        try checkIns.answer(.cardiac, .real, clock: fixture.clock)
        await model.load()
        #expect(PacingScreen.warning(model.state) == PlanAdaptText.checkInStopTitle)
        #expect(await !model.save(.target(6_000)))
        await model.importCourse(URL(fileURLWithPath: "/nowhere.gpx"))
        #expect(model.courseProblem == nil && !model.saveFailed)
        #expect(try fixture.store.racePlan(raceDate: PacingFixture.raceDate) == nil)
    }

    @Test("A slow older load cannot bring back a target a stop has taken away")
    func newestLoadWins() async throws {
        let before = PacingContent(page: try PacingFixture.page("weeks before the race"))
        let stop = PacingContent(page: try PacingFixture.page("a cardiac sign"))
        let gate = DispatchSemaphore(value: 0)
        let calls = Mutex(0)
        let model = PacingPageModel(source: {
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

    // MARK: Another plan

    /// Saves the demo plan again for a race of `distance` on `date`.
    private static func savePlan(
        _ store: StrideStore, _ distance: String, on date: String? = nil, profile: RunnerProfile? = nil
    ) throws {
        var plan = try #require(
            try JSONSerialization.jsonObject(with: Data(SyncGolden.planJSON().utf8)) as? [String: Any])
        var goal = try #require(plan["goal"] as? [String: Any])
        goal["distance"] = distance
        if let date { goal["date"] = date }
        plan["goal"] = goal
        let json = try #require(String(bytes: JSONSerialization.data(withJSONObject: plan), encoding: .utf8))
        let next = try TrainingPlan(json: json)
        try store.savePlan(id: next.id, json: next.json, keepingPrevious: true, profile: profile)
    }

    @Test("Another distance on the same day forgets the target, the course and the saved splits, and nothing else")
    func anotherDistance() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let store = fixture.store
        func entered() throws -> RacePlanRecord? { try store.racePlan(raceDate: PacingFixture.raceDate) }
        try Self.savePlan(store, "half")
        try Self.setUp(fixture)
        let half = try #require(try entered())
        try Self.savePlan(store, "half")
        #expect(try entered() == half, "the same race")
        try Self.savePlan(store, "10k", on: "2027-02-28")
        #expect(try entered() == half, "a race on another day")

        var forgotten = half
        forgotten.targetSec = nil
        forgotten.course = nil
        forgotten.courseName = nil
        forgotten.splitsReady = false
        try Self.savePlan(store, "half")
        try Self.savePlan(store, "10k")
        #expect(try entered() == forgotten, "the plan was replaced")

        try Self.setUp(fixture)
        _ = try store.restorePreviousPlan()
        #expect(try entered() == forgotten, "the change was undone")

        try Self.setUp(fixture)
        try store.deletePlanForUndo()
        #expect(try entered() == half)
        try Self.savePlan(store, "10k")
        #expect(try entered() == forgotten, "the plan was deleted before")
    }

    @Test("Without a plan the runner's own race counts, and its half is the plan's half")
    func ownRace() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let store = fixture.store
        var profile = RunnerProfile()
        profile.raceGoal = try JSONDecoder().decode(
            ProfileRaceGoal.self, from: Data(#"{"distanceM": 21097.5, "date": "\#(PacingFixture.raceDate)"}"#.utf8))
        try store.deletePlan()
        try Self.setUp(fixture)
        try Self.savePlan(store, "half", profile: profile)
        #expect(try store.racePlan(raceDate: PacingFixture.raceDate)?.targetSec == 6_000)
        try store.deletePlan()
        try Self.savePlan(store, "10k", profile: profile)
        #expect(try store.racePlan(raceDate: PacingFixture.raceDate)?.targetSec == nil)
    }
}
