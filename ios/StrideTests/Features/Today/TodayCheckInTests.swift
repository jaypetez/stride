import Foundation
import StrideEngine
import Testing

@testable import Stride

/// Today after the "How do you feel?" check-in (#1129): the answer given on the plan screen changes
/// today's session, a sync never brings the session back, and a stop suggests no workout at all.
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

    private static func report(
        _ fixture: TodayFixture.Synced, _ checkIns: CheckInMemory, clock: StrideClock? = nil
    ) throws -> TodayReport {
        try TodayLoader(
            store: fixture.store, preferences: fixture.preferences, clock: clock ?? fixture.clock, checkIns: checkIns
        ).load()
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
        #expect(before.suggestedWorkout != nil)

        await Self.answer(.cardiac, fixture, checkIns)
        for synced in [false, true] {
            if synced { try Self.sync(fixture) }
            let report = try Self.report(fixture, checkIns)
            let plan = try #require(report.plan)
            #expect(plan.halted)
            #expect(plan.sessions.isEmpty)
            #expect(plan.planned.isEmpty)
            #expect(plan.reasons.contains { $0.contains("clinician") })
            #expect(report.suggestedWorkout == nil)
        }
    }

    @Test("The next answer replaces it: a fever rests, feeling fine brings the plan back")
    func nextAnswerReplacesIt() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInMemory()
        let before = try Self.report(fixture, checkIns)

        await Self.answer(.cardiac, fixture, checkIns)
        await Self.answer(.systemic, fixture, checkIns)
        let fever = try #require(try Self.report(fixture, checkIns).plan)
        #expect(!fever.halted)
        #expect(fever.sessions.isEmpty)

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

        let tomorrow = StrideClock.pinned(at: fixture.clock.now.addingTimeInterval(86_400), zone: .gmt)
        #expect(try Self.report(fixture, checkIns, clock: tomorrow).plan?.halted == false)
    }
}
