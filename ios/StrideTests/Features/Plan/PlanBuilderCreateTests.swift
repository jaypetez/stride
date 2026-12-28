import Foundation
import GRDB
import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// "Build my plan" (IOS-128) while the store is read again, and for a plan that could not be worked out first.
@MainActor
@Suite("Plan builder: making the plan")
struct PlanBuilderCreateTests {
    /// Holds back the read of `turn` until it is let go; the reads before and after it go on.
    private final class HeldRead: Sendable {
        private let count = Mutex(0)
        private let turn: Int
        private let gate = AsyncStream.makeStream(of: Void.self)
        private let started = AsyncStream.makeStream(of: Void.self)

        init(turn: Int) { self.turn = turn }

        var reader: PlanModel.Reader {
            { context, engine in
                let snapshot = await PlanModel.readStore(context, engine)
                let number = self.count.withLock { count in
                    count += 1
                    return count
                }
                if number == self.turn {
                    self.started.continuation.finish()
                    for await _ in self.gate.stream {}
                }
                return snapshot
            }
        }

        func isHeld() async { for await _ in started.stream {} }
        func letGo() { gate.continuation.finish() }
    }

    @Test("The safety message comes from the plan that was saved, also when a second read takes over")
    func changedDuringASecondRead() async throws {
        let read = HeldRead(turn: 1)
        let model = PlanModel(context: PlanFixture.context(try PlanFixture.storeWithPlan()), read: read.reader)
        let shown = Task { await model.finish(.created(repairs: [], isChanged: true), asksForLongRuns: false) }
        await read.isHeld()
        await model.load()
        read.letGo()
        await shown.value
        #expect(model.snapshot?.saved != nil)
        #expect(model.adaptMessage == PlanSeasonText.createdChanged)
        await model.finish(.created(repairs: []), asksForLongRuns: false)
        #expect(model.adaptMessage == nil)
    }

    @Test("What the loader says of the changes is what the Season view lists")
    func changedIsTheList() throws {
        let store = try PlanFixture.store()
        let context = PlanFixture.context(store)
        let soon = PlanFormRequest(
            kind: .race, distance: .marathon, raceDate: "2027-02-07",
            preferences: PlanPreferences(runDaysPerWeek: 3, longRunDay: 7))
        for request in [PlanFixture.tenK, soon] {
            guard case .created(_, _, let isChanged) = try PlanLoader.create(request, context: context) else {
                continue
            }
            let season = try #require(try PlanLoader.load(context: context).saved?.season)
            #expect(isChanged == !season.safety.isEmpty)
        }
    }

    @Test("The button is busy until the saved plan is on the screen: a second tap makes no second plan")
    func secondTap() async throws {
        let store = try PlanFixture.store()
        // The first read opens the form; the second one shows the plan.
        let read = HeldRead(turn: 2)
        let model = PlanModel(context: PlanFixture.context(store), read: read.reader)
        await model.load()
        await model.refreshPreview(after: .zero)
        #expect(model.canCreate)
        let first = Task { await model.create() }
        await read.isHeld()
        let saved = try #require(try store.savedPlan())
        #expect(model.creating && !model.canCreate && model.snapshot?.saved == nil)
        model.form.raceDate = "2027-04-11"
        await model.create()
        #expect(try store.savedPlan()?.planJson == saved.planJson)
        read.letGo()
        await first.value
        #expect(!model.creating && model.snapshot?.saved?.planId == saved.planId)
    }

    @Test("A plan that could not be worked out says so and is not made, until trying again works")
    func failedPreview() async throws {
        let store = try PlanFixture.store()
        let model = try PlanFixture.formModel(PlanFixture.context(store))
        try store.write { try $0.execute(sql: "ALTER TABLE daily_load RENAME TO daily_load_away") }
        model.edit(\.raceDate, "2027-03-07")
        await model.refreshPreview(after: .zero)
        #expect(model.previewFailed && !model.canCreate && model.preview == nil)
        await model.retryPreview()
        #expect(model.previewFailed)
        try store.write { try $0.execute(sql: "ALTER TABLE daily_load_away RENAME TO daily_load") }
        // Nothing is made that was not shown first.
        await model.create()
        #expect(try store.savedPlan() == nil)
        await model.retryPreview()
        #expect(!model.previewFailed && model.canCreate && model.preview?.fits == true)
        await model.create()
        #expect(try store.savedPlan() != nil)
    }
}
