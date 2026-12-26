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
        let plan = try #require(report.plan)
        #expect(!plan.sessions.isEmpty)
        let line = try #require(TodayText.planLines(plan).first)
        #expect(line.hasPrefix("Already run today: "))
        let without = try #require(try Self.report(fixture, CheckInStore()).plan)
        let before = try #require(TodayText.planLines(without).first)
        #expect(before.hasPrefix("Today: "))

        // The widget, Siri and the morning report say it too, with nothing to run by.
        let loader = Self.loader(fixture, checkIns)
        let widget = try loader.widget()
        #expect(widget.kind == "done")
        #expect(widget.sessions.isEmpty)
        #expect(widget.answer.hasPrefix("Already run today: "))
        let morning = try loader.morningReport()
        #expect(morning.body.hasSuffix(widget.answer))
    }

    /// A run on race day that matches the race only in part: too short, or at a low effort.
    private static func partialRun(of metres: Double, on day: String, _ fixture: TodayFixture.Synced) throws {
        let plan = try #require(try fixture.store.savedPlan())
        let stored = try fixture.store.planProgress(planId: plan.planId)
        let row = ProgressRow(
            planId: plan.planId, sessionKey: "\(day).0", date: day, sessionIndex: 0, status: "partial",
            activityId: nil, actualDistanceM: metres, actualDurationSec: 3_600, actualPaceSecPerKm: 379,
            matchedAt: nil, overridden: false)
        let entries = stored.entries.filter { $0.sessionKey != row.sessionKey } + [row]
        try fixture.store.replacePlanProgress(
            planId: plan.planId, with: ProgressRows(entries: entries, overrides: stored.overrides))
    }

    @Test("A race a fever holds is offered by no surface, and is never said to be run")
    func raceDayWithAFever() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        let loader = TodayFixture.raceDayLoader(fixture, checkIns: checkIns)
        let before = try #require(try loader.load().plan)
        #expect(before.sessions.contains { $0.hasPrefix("Race") }, "it is race day")
        #expect(before.noRace == nil)
        // A warm-up jog is not the race.
        try Self.partialRun(of: 9_500, on: loader.clock.today, fixture)

        try checkIns.answer(.systemic, fixture.store.mode, clock: loader.clock)
        let report = try loader.load()
        // Form is fresh on race day, which reads as "a good day for a race" without a hold.
        #expect(report.form.band == "FRESH")
        #expect(TodayText.bandAdvice(report.form.band, held: false) != nil)
        #expect(TodayText.bandAdvice(report.form.band, held: report.checkIn?.phase != nil) == nil)
        let plan = try #require(report.plan)
        let noRace = "Do not race while you are recovering."
        #expect(TodayText.planLines(plan) == [noRace])
        #expect(plan.planned == ["Race"])
        let widget = try loader.widget()
        #expect(widget.kind == "rest")
        #expect(widget.note == noRace)
        #expect(widget.answer == "Today is a rest day. \(noRace)")
        let morning = try loader.morningReport().body
        #expect(morning.hasSuffix("Today: rest day. \(noRace)"))

        // The whole distance is, however easy it was.
        // engine-guard: allow the test race's own distance
        try Self.partialRun(of: 21_097.5, on: loader.clock.today, fixture)
        let finished = try #require(try loader.load().plan)
        #expect(finished.alreadyRun)
        #expect(finished.noRace == nil)
        #expect(try loader.widget().answer == "Already run today: Race.")
    }

    @Test("A held day shows no readiness, and the morning report names none")
    func heldDayHasNoReadiness() throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        let loader = Self.loader(fixture, checkIns)
        #expect(try loader.load().readiness != nil)
        for symptom in [CheckInSymptom.aboveNeck, .systemic, .cardiac] {
            try checkIns.answer(symptom, fixture.store.mode, clock: fixture.clock)
            #expect(try loader.load().readiness == nil)
            let title = try loader.morningReport().title
            #expect(!title.contains("Readiness"))
        }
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
            await model.runCheckIn(symptom)
            #expect(notifier.cancelCount == cancels, "\(symptom)")
            // Clearing a stop leaves nothing held.
            if symptom == .cardiac {
                await model.changeCheckIn { try $0.clinicianCleared($1, clock: $2) }
                #expect(notifier.cancelCount == cancels)
            }
        }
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
