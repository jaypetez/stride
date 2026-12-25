import Foundation
import StrideEngine
import Testing

@testable import Stride

/// Today, the widget, the Siri answer and the morning report after the "How do you feel?" check-in (#1129, #1130): the
/// answer given on the plan screen changes today's session, a sync never brings the session back, and none of them
/// suggests a workout the illness rules forbid.
@MainActor
@Suite("Today after a check-in")
struct TodayCheckInTests {
    /// Answers `symptom` on the plan screen, keeping it in `checkIns`.
    private static func answer(
        _ symptom: CheckInSymptom, _ fixture: TodayFixture.Synced, _ checkIns: CheckInMemory
    ) async {
        let context = PlanContext(
            store: { fixture.store }, clock: fixture.clock, units: { .metric }, preferences: fixture.preferences,
            checkIns: checkIns)
        await PlanModel(context: context).runCheckIn(symptom)
    }

    private static func loader(_ fixture: TodayFixture.Synced, _ checkIns: CheckInMemory) -> TodayLoader {
        TodayLoader(
            store: fixture.store, preferences: fixture.preferences, clock: fixture.clock, checkIns: checkIns)
    }

    private static func report(_ fixture: TodayFixture.Synced, _ checkIns: CheckInMemory) throws -> TodayReport {
        try loader(fixture, checkIns).load()
    }

    /// What a sync runs on the plan once its runs are stored.
    private static func sync(_ fixture: TodayFixture.Synced) throws {
        try PlanProgressRefresher(store: fixture.store, preferences: fixture.preferences, clock: fixture.clock)
            .refresh()
        try PlanAdaptationRunner(preferences: fixture.preferences, clock: fixture.clock)
            .afterSync(store: fixture.store)
    }

    @Test("A cardiac answer stops Today, suggests no workout, and still does after a sync")
    func cardiacStopSurvivesASync() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInMemory()
        let before = try Self.report(fixture, checkIns)
        #expect(before.plan?.halted == false)
        #expect(before.nextWorkout != nil)

        await Self.answer(.cardiac, fixture, checkIns)
        for synced in [false, true] {
            if synced { try Self.sync(fixture) }
            let report = try Self.report(fixture, checkIns)
            let plan = try #require(report.plan)
            #expect(plan.halted)
            #expect(plan.sessions.isEmpty)
            #expect(plan.planned.isEmpty)
            #expect(plan.reasons.contains { $0.contains("clinician") })
            #expect(report.nextWorkout == nil)
        }
    }

    @Test("A cardiac answer pauses the widget, the Siri answer and the morning report too")
    func cardiacStopReachesEverySurface() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInMemory()
        let loader = Self.loader(fixture, checkIns)
        #expect(try loader.widget().kind == "session")

        await Self.answer(.cardiac, fixture, checkIns)
        let widget = try loader.widget()
        #expect(widget.kind == "halted")
        #expect(widget.sessions.isEmpty)
        // The widget and its file are visible outside the app: no symptoms there.
        #expect(widget.note == nil)
        #expect(widget.answer.contains("Coaching is paused today"))
        #expect(try loader.morningReport().body.contains("Coaching is paused today"))
    }

    @Test("The next answer replaces it: a fever rests, feeling fine brings the plan back")
    func nextAnswerReplacesIt() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        // The demo runner has already run today, and the illness rules leave a session already run alone.
        try PlanAdaptLoader.mark(
            "\(fixture.clock.today).0", action: .unlink, store: fixture.store, preferences: fixture.preferences,
            clock: fixture.clock)
        let checkIns = CheckInMemory()
        let before = try Self.report(fixture, checkIns)

        await Self.answer(.cardiac, fixture, checkIns)
        await Self.answer(.systemic, fixture, checkIns)
        let fever = try #require(try Self.report(fixture, checkIns).plan)
        #expect(!fever.halted)
        #expect(fever.sessions.isEmpty)
        #expect(try Self.report(fixture, checkIns).nextWorkout == nil)

        await Self.answer(.none, fixture, checkIns)
        #expect(try Self.report(fixture, checkIns) == before)
    }

    @Test("An answer is for its day only")
    func holdsForItsDay() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInMemory()
        await Self.answer(.cardiac, fixture, checkIns)
        #expect(try Self.report(fixture, checkIns).plan?.halted == true)

        let tomorrow = TodayLoader(
            store: fixture.store, preferences: fixture.preferences,
            clock: .pinned(at: fixture.clock.now.addingTimeInterval(86_400), zone: .gmt), checkIns: checkIns)
        #expect(try tomorrow.load().plan?.halted == false)
    }
}
