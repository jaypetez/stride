import StrideEngine
import Testing

@testable import Stride

/// What changes the saved plan or a time trial tells every window (`reloadsOnDataChange`): Today in a second one never keeps
/// a session of a plan that is gone.
@MainActor
@Suite("Plan change signal", .serialized, .appCheckInsStayEmpty)
struct PlanSignalTests {
    /// Runs `act` and expects the signal, or none.
    private static func expect(
        _ sends: Bool, _ what: Comment, of model: PlanModel, _ act: () async -> Void
    ) async {
        let before = model.context.checkIns.writes
        await act()
        #expect((model.context.checkIns.writes > before) == sends, what)
    }

    @Test("A mark, a rebuild, its undo, a delete and a restore are announced")
    func planChanges() async throws {
        let (_, context) = try PlanFixture.adaptStore("signal")
        let model = PlanModel(context: context)
        await model.load()
        let view = try #require(model.snapshot?.saved).view
        let week = try #require(view.currentWeekIndex.map { view.weeks[$0] })
        let key = try #require(week.days.flatMap(\.sessions).compactMap(\.progressKey).first)
        await Self.expect(true, "a mark", of: model) { await model.mark(key, action: .skipped) }
        await Self.expect(true, "a rebuild", of: model) { await model.replanNow() }
        await Self.expect(true, "its undo", of: model) { await model.undo() }
        await Self.expect(true, "a delete", of: model) { await model.delete() }
        await Self.expect(true, "a restore", of: model) { await model.restore() }
        #expect(model.snapshot?.saved != nil)
        await Self.expect(false, "only a read", of: model) { await model.load() }
    }

    @Test("A new plan is announced")
    func newPlan() async throws {
        let model = PlanModel(context: PlanFixture.context(try PlanFixture.store()))
        await model.load()
        model.setKind(.build)
        await Self.expect(true, "a new plan", of: model) { await model.create() }
        #expect(model.snapshot?.saved != nil)
    }

    @Test("A time trial is announced when it is saved, removed and brought back, not when it is refused")
    func timeTrials() async throws {
        let model = PlanModel(context: PlanFixture.context(try PlanFixture.storeWithPlan()))
        await model.load()
        model.openTrial()
        model.editTrial { $0.time = "fast" }
        await Self.expect(false, "a refused one", of: model) { await model.saveTrial() }
        model.editTrial { $0.time = "18:00" }
        await Self.expect(true, "a saved one", of: model) { await model.saveTrial() }
        let trial = try #require(model.snapshot?.trials.first)
        await Self.expect(true, "a removed one", of: model) { await model.removeTrial(trial.trial) }
        await Self.expect(true, "its undo", of: model) { await model.undoTrial() }
    }

    @Test("A mark on the session page is announced")
    func sessionPage() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let context = SessionFixture.context(fixture, CheckInStore())
        let page = SessionPageModel(date: fixture.clock.today, index: 0, context: context)
        await page.load()
        let before = context.checkIns.writes
        await page.mark(.skipped)
        #expect(page.marks == 1 && context.checkIns.writes > before)
    }
}
