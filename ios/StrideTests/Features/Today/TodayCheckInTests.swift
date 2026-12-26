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
        _ symptom: CheckInSymptom, _ fixture: TodayFixture.Synced, _ checkIns: CheckInStore
    ) async {
        let context = PlanContext(
            store: { fixture.store }, clock: fixture.clock, units: { .metric }, preferences: fixture.preferences,
            checkIns: checkIns)
        await PlanModel(context: context).runCheckIn(symptom)
    }

    private static func loader(_ fixture: TodayFixture.Synced, _ checkIns: CheckInStore) -> TodayLoader {
        TodayLoader(
            store: fixture.store, preferences: fixture.preferences, clock: fixture.clock, checkIns: checkIns)
    }

    private static func report(_ fixture: TodayFixture.Synced, _ checkIns: CheckInStore) throws -> TodayReport {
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
        let checkIns = CheckInStore()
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
        let checkIns = CheckInStore()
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

    @Test("A fever rests, feeling fine does not end it, and deleting the answer brings the plan back")
    func feverUntilDeleted() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        // The demo runner has already run today, and the illness rules leave a session already run alone.
        try PlanAdaptLoader.mark(
            "\(fixture.clock.today).0", action: .unlink, store: fixture.store, preferences: fixture.preferences,
            clock: fixture.clock)
        let checkIns = CheckInStore()
        let before = try Self.report(fixture, checkIns)

        for answer in [CheckInSymptom.systemic, .none] {
            await Self.answer(answer, fixture, checkIns)
            let report = try Self.report(fixture, checkIns)
            #expect(report.plan?.halted == false)
            #expect(report.plan?.sessions.isEmpty == true)
            #expect(report.nextWorkout == nil)
            #expect(report.checkIn?.phase == .rest)
        }

        try checkIns.delete(fixture.store.mode, clock: fixture.clock)
        #expect(try Self.report(fixture, checkIns) == before)
    }

    @Test("A cardiac stop holds the next day, whichever plan is saved and with none")
    func stopHoldsWithEveryPlan() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        await Self.answer(.cardiac, fixture, checkIns)
        // A milder answer never lifts it.
        await Self.answer(.none, fixture, checkIns)
        let tomorrow = TodayLoader(
            store: fixture.store, preferences: fixture.preferences,
            clock: .pinned(at: fixture.clock.now.addingTimeInterval(86_400), zone: .gmt), checkIns: checkIns)
        #expect(try tomorrow.load().plan?.halted == true)

        try fixture.store.deletePlan()
        let without = try tomorrow.load()
        #expect(!without.hasPlan)
        #expect(without.plan?.halted == true)
        #expect(without.nextWorkout == nil)
        #expect(try tomorrow.widget().kind == "halted")

        let context = PlanContext(
            store: { fixture.store }, clock: tomorrow.clock, units: { .metric }, preferences: fixture.preferences,
            checkIns: checkIns)
        guard case .created = try PlanLoader.create(PlanFixture.tenK, context: context) else {
            Issue.record("the plan was not created")
            return
        }
        #expect(try tomorrow.load().plan?.halted == true)
        try checkIns.clinicianCleared(fixture.store.mode, clock: tomorrow.clock)
        #expect(try tomorrow.load().plan?.halted == false)
    }

    @Test("A session run before a fever was reported is shown as run, not as something to do")
    func sessionAlreadyRun() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        await Self.answer(.systemic, fixture, checkIns)
        let report = try Self.report(fixture, checkIns)
        let sessions = try #require(report.plan?.sessions)
        #expect(!sessions.isEmpty)
        let line = TodayText.planLine(sessions, phase: report.checkIn?.phase)
        #expect(line.hasPrefix("Already run today: "))
        #expect(TodayText.planLine(sessions, phase: nil).hasPrefix("Today: "))
        #expect(TodayText.planLine([], phase: .rest) == "Today: rest")
    }

    @Test("The check-in works without a plan")
    func withoutAPlan() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        try fixture.store.deletePlan()
        let model = PlanModel(
            context: PlanContext(
                store: { fixture.store }, clock: fixture.clock, units: { .metric }, preferences: fixture.preferences))
        await model.runCheckIn(.cardiac)
        #expect(model.checkIn.result?.halted == true)
        #expect(model.checkIn.hold?.stopped == true)
        await model.changeCheckIn { try $0.clinicianCleared($1, clock: $2) }
        #expect(model.checkIn.hold?.phase == nil)
        #expect(model.checkInRevision == 2)
    }
}
