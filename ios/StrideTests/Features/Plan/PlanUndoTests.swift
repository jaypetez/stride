import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// Taking back the last change to the plan (IOS-126), also while a check-in holds days (#1277).
@MainActor
@Suite("Undo of a plan change", .appCheckInsStayEmpty)
struct PlanUndoTests {
    @Test("One undo brings the plan back as it was")
    func undo() async throws {
        let fixture = try await PlanEditTests.fixture("undo")
        let before = try fixture.plan().json
        await fixture.model.move(from: fixture.from, to: fixture.target)
        await fixture.model.apply()
        #expect(try fixture.plan().json != before)
        await fixture.model.undo()
        #expect(try fixture.plan().json == before)
        #expect(fixture.model.change.notice == .undone(message: PlanAdaptText.undone))
        // There is nothing more to take back.
        #expect(await fixture.model.change.undo() == false)
        #expect(try fixture.plan().json == before)
    }

    @Test("After a fever an undo of new days makes no held day longer")
    func undoDaysUnderAFever() async throws {
        let fixture = try await PlanEditTests.fixture("undo-days-fever")
        let before = try fixture.plan().json
        fixture.model.edit { $0.runDays = 4 }
        await fixture.model.preview(.days)
        await fixture.model.apply()
        #expect(fixture.model.change.successes == 1)
        // Today and tomorrow rest for a fever.
        let held = [PlanFixture.adaptToday, "2027-01-14"]
        let changed = try held.map(fixture.seconds)
        try fixture.context.checkIns.answer(.systemic, fixture.store.mode, clock: fixture.context.clock)
        await fixture.model.undo()
        #expect(fixture.model.change.notice == .undone(message: PlanAdaptText.undoneHeld))
        #expect(try fixture.plan().json != before, "the plan before asks more of a held day")
        for (day, most) in zip(held, changed) { #expect(try fixture.seconds(on: day) <= most + 0.5, "\(day)") }
    }

    @Test("After a fever a run is not put back on a day it holds, the page says why, and the Plan tab undoes it later")
    func undoMoveUnderAFever() async throws {
        let fixture = try await PlanEditTests.fixture("undo-move-fever", until: "2027-01-15")
        let before = try fixture.plan().json
        await fixture.model.move(from: fixture.from, to: fixture.target)
        await fixture.model.apply()
        let moved = try fixture.plan().json
        let checkIns = fixture.context.checkIns
        try checkIns.answer(.systemic, fixture.store.mode, clock: fixture.context.clock)
        await fixture.model.undo()
        #expect(try fixture.plan().json == moved)
        guard case .undoStays(let message) = fixture.model.change.notice else {
            Issue.record("the page does not say why the run stays")
            return
        }
        #expect(!message.isEmpty && message != PlanAdaptText.undone && fixture.model.change.failures == 1)

        try checkIns.takeBack(fixture.store.mode, clock: fixture.context.clock)
        let later = try PlanAdaptLoader.undo(
            fixture.store, preferences: fixture.context.preferences, clock: fixture.context.clock, checkIns: checkIns)
        #expect(later == .restored(message: PlanAdaptText.undone))
        #expect(try fixture.plan().json == before)
    }

    @Test("A moved run that is done is not planned again, and undo is not offered any more (#1330)")
    func undoAfterTheRun() async throws {
        let fixture = try await PlanEditTests.fixture("undo-ran")
        await fixture.model.move(from: fixture.from, to: fixture.target)
        await fixture.model.apply()
        let moved = try fixture.plan().json
        let noon = try #require(ISO8601DateFormatter().date(from: "\(fixture.target)T12:00:00Z"))
        var later = PlanFixture.context(fixture.store, at: noon.addingTimeInterval(86_400))
        later.preferences = fixture.context.preferences
        #expect(try PlanLoader.load(context: later).saved?.adapt.canUndo == true)

        try PlanAdaptLoader.mark(
            "\(fixture.target).0", action: .done, store: fixture.store, preferences: later.preferences,
            clock: later.clock)
        #expect(try PlanLoader.load(context: later).saved?.adapt.canUndo == false)
        guard
            case .stays(let message) = try PlanAdaptLoader.undo(
                fixture.store, preferences: later.preferences, clock: later.clock)
        else {
            Issue.record("the undo was not refused")
            return
        }
        #expect(message.hasPrefix("Nothing was undone. You already ran on "))
        #expect(try fixture.plan().json == moved)
    }

    @Test("While training is stopped the change stays, and the card says why")
    func undoWhileStopped() async throws {
        let fixture = try await PlanEditTests.fixture("undo-stopped")
        await fixture.model.move(from: fixture.from, to: fixture.target)
        await fixture.model.apply()
        let moved = try fixture.plan().json
        try fixture.context.checkIns.answer(.cardiac, fixture.store.mode, clock: fixture.context.clock)
        #expect(await fixture.model.change.undo() == false)
        #expect(try fixture.plan().json == moved)
        #expect(
            fixture.model.change.notice == .undoStays(message: "Nothing was undone. Training is paused."))
    }

    @Test("A change to the plan keeps how the past days went")
    func changeKeepsPastDays() async throws {
        let fixture = try await PlanEditTests.fixture("past-days")
        let checkIns = fixture.context.checkIns
        checkIns.changeDays(fixture.store.mode) { _ in PlanDayLog(stored: nil) }
        await fixture.model.move(from: fixture.from, to: fixture.target)
        await fixture.model.apply()
        #expect(checkIns.days(fixture.store.mode).stored?.contains(#""date""#) == true)
    }

    @Test("A change is not undone once the plan changed again, and it says so")
    func undoRefused() async throws {
        let fixture = try await PlanEditTests.fixture("undo-refused")
        await fixture.model.move(from: fixture.from, to: fixture.target)
        await fixture.model.apply()
        _ = try PlanAdaptLoader.replanNow(
            fixture.store, preferences: fixture.context.preferences, clock: fixture.context.clock)
        let now = try fixture.plan().json
        await fixture.model.undo()
        #expect(try fixture.plan().json == now)
        #expect(fixture.model.change.notice == .undoRefused && fixture.model.change.failures == 1)
    }

    @Test("An undo that cannot read what is stored does not say that the plan changed (#1277)")
    func undoFailed() async throws {
        let fixture = try await PlanEditTests.fixture("undo-failed")
        await fixture.model.move(from: fixture.from, to: fixture.target)
        await fixture.model.apply()
        let moved = try fixture.plan().json
        try fixture.store.write { db in
            try db.execute(sql: "UPDATE saved_plan SET plan_json = 'x' WHERE slot = 'previous'")
        }
        await fixture.model.undo()
        #expect(try fixture.plan().json == moved)
        #expect(fixture.model.change.notice == .undoFailed && fixture.model.change.failures == 1)
    }

    /// An undo gives the old revision number back, and the next change gets the same one.
    @Test("An old card never undoes a later change with the same number")
    func undoKnowsItsChange() async throws {
        let fixture = try await PlanEditTests.fixture("undo-later")
        await fixture.model.move(from: fixture.from, to: fixture.target)
        await fixture.model.apply()
        let revision = try fixture.plan().revision
        guard
            case .restored = try PlanAdaptLoader.undo(
                fixture.store, preferences: fixture.context.preferences, clock: fixture.context.clock,
                checkIns: fixture.context.checkIns)
        else {
            Issue.record("the plan's own undo did nothing")
            return
        }
        let later = PlanChangeModel(store: PlanChangeStore(context: fixture.context))
        await later.preview(.skip(date: fixture.from))
        await later.apply()
        #expect(later.successes == 1)
        let now = try fixture.plan()
        #expect(now.revision == revision, "the same number")
        await fixture.model.undo()
        #expect(try fixture.plan().json == now.json && fixture.model.change.notice == .undoRefused)
        #expect(await later.undo(), "its own card still does")
    }
}
