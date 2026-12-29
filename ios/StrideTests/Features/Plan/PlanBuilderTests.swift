import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The plan builder (IOS-128): what it shows before a plan is made, making it, and what a check-in or a health answer
/// changes. The numbers and words are the engine's (`plan-builder.json`).
@MainActor
@Suite("Plan builder", .appCheckInsStayEmpty)
struct PlanBuilderTests {
    /// A marathon far enough away for longer long runs; the demo runner does not run enough for them.
    private static func marathon(_ model: PlanModel) {
        model.setDistance(.marathon)
        model.edit(\.raceDate, "2027-05-30")
    }

    private static func sore(_ severity: PainReport.Severity) -> PainReport {
        PainReport(area: .knee, severity: severity, changesStride: true)
    }

    // MARK: - Before it is made

    @Test("The hero's length and first day follow the form")
    func length() throws {
        let model = try PlanFixture.formModel()
        #expect(model.length == PlanFormLength(weeks: 11, startDate: "2026-12-18"))
        model.edit(\.raceDate, "2027-03-07")
        #expect(model.length == PlanFormLength(weeks: 12, startDate: "2026-12-14"))
        model.setKind(.build)
        #expect(model.length == PlanFormLength(weeks: 8, startDate: "2026-12-14"))
    }

    @Test("What the form shows is the plan that is saved")
    func previewIsThePlan() async throws {
        let model = try PlanFixture.formModel { $0.edit(\.raceDate, "2027-03-07") }
        let season = try #require(model.preview?.season)
        await model.create()
        let saved = try #require(model.snapshot?.saved?.season)
        #expect(saved.bars.map(\.plannedKm) == season.bars.map(\.plannedKm))
        #expect(saved.parts == season.parts)
        #expect(saved.safety == season.safety)
    }

    @Test("The goal time is judged on the form, and only when there is one")
    func goalTime() async throws {
        let model = try PlanFixture.formModel()
        #expect(model.preview != nil && model.preview?.goal == nil)
        model.edit(\.goalTime, "25:00")
        #expect(model.isPreviewing && model.preview == nil)
        await model.refreshPreview(after: .zero)
        let goal = try #require(model.preview?.goal)
        #expect(goal.timeText == "25:00")
        #expect(!goal.ratingText.isEmpty && !goal.summary.isEmpty)
    }

    @Test("A field that does not parse shows no plan, and the reason only once it is asked for")
    func badGoalTime() async throws {
        let model = try PlanFixture.formModel()
        model.edit(\.goalTime, "1:75")
        await model.refreshPreview(after: .zero)
        #expect(!model.isPreviewing && model.preview == nil && model.error == nil)
        await model.create()
        #expect(model.error == PlanBuilderText.goalTimeError)
        #expect(model.snapshot?.saved == nil)
        model.edit(\.goalTime, "")
        #expect(model.error == nil)
    }

    @Test("A new read of the store works the plan out again")
    func newReadAsksAgain() async throws {
        let model = PlanModel(context: PlanFixture.context(try PlanFixture.store()))
        await model.load()
        await model.refreshPreview(after: .zero)
        #expect(!model.isPreviewing && model.preview?.fits == true)
        await model.load()
        #expect(model.isPreviewing)
    }

    @Test("A cancelled look at an older form changes nothing")
    func cancelledPreview() async throws {
        let model = PlanModel(context: PlanFixture.context(try PlanFixture.store()))
        await model.load()
        let old = Task { await model.refreshPreview(after: .seconds(60)) }
        old.cancel()
        await old.value
        #expect(model.isPreviewing && model.answer == nil)
    }

    // MARK: - Longer long runs

    @Test("Longer long runs that do not fit say why, stay off, and the plan is made with normal ones")
    func refusedLongRuns() async throws {
        let model = try PlanFixture.formModel { Self.marathon($0) }
        let refused = try #require(model.longRuns)
        #expect(!refused.available && !refused.on && !refused.detail.isEmpty && !refused.needs.isEmpty)
        #expect(!model.canTurnLongRuns)
        model.setExtraLongRuns(true)
        // The switch stays on the form while the change is worked out.
        #expect(model.longRuns == refused)
        await model.refreshPreview(after: .zero)
        #expect(model.longRuns?.on == false)
        await model.create()
        #expect(model.snapshot?.saved?.view.distance == "marathon")
        #expect(model.adaptMessage == PlanBuilderText.createdNormalLongRuns)
    }

    @Test("Another race, or none, starts without longer long runs")
    func anotherRace() throws {
        let model = try PlanFixture.formModel { Self.marathon($0) }
        model.setExtraLongRuns(true)
        #expect(model.request()?.preferences?.extraLongRuns == true)
        model.setDistance(.marathon)
        #expect(model.form.extraLongRuns)
        model.setDistance(.half)
        #expect(!model.form.extraLongRuns && model.longRuns == nil)
        Self.marathon(model)
        model.setExtraLongRuns(true)
        model.setKind(.build)
        #expect(!model.form.extraLongRuns && model.request()?.preferences?.extraLongRuns == nil)
    }

    // MARK: - Check-ins and health answers

    @Test("The days an answer keeps light can be read before the plan is made")
    func lightDays() async throws {
        for severity in [PainReport.Severity.moderate, .severe] {
            let context = PlanFixture.context(try PlanFixture.store())
            let store = try #require(context.store())
            try context.checkIns.answer(Self.sore(severity), in: store, clock: context.clock)
            let model = try PlanFixture.formModel(context)
            #expect(model.snapshot?.isStopped == false)
            let light = try #require(model.preview?.lightDays)
            #expect(!light.isEmpty && light.allSatisfy { $0.before != $0.after })
        }
    }

    @Test("While training is stopped there is no plan, pace or goal time on the form, and none is made")
    func stopped() async throws {
        let context = PlanFixture.context(try PlanFixture.store())
        let model = try PlanFixture.formModel(context) { $0.edit(\.goalTime, "50:00") }
        #expect(model.preview?.goal != nil)
        let store = try #require(context.store())
        try context.checkIns.answer(.cardiac, store.mode, clock: context.clock)
        #expect(try PlanLoader.preview(PlanFixture.tenK, context: context) == nil)
        // Answered on Today while the form was open.
        await model.create()
        #expect(try store.savedPlan() == nil)
        #expect(model.snapshot?.isStopped == true)
        #expect(model.preview == nil && model.longRuns == nil)
        await model.refreshPreview(after: .zero)
        #expect(model.answer == nil)
    }

    @Test("A stop is still there the next day, after a restart, and for a new plan")
    func stopStays() async throws {
        let store = try PlanFixture.store()
        let context = PlanFixture.context(store)
        try context.checkIns.answer(.cardiac, store.mode, clock: context.clock)
        var later = PlanFixture.context(store, at: PlanFixture.midPlan)
        later.checkIns = context.checkIns
        let model = PlanModel(context: later)
        await model.load()
        #expect(model.snapshot?.isStopped == true)
        #expect(try PlanLoader.create(PlanFixture.tenK, context: later) == .stopped)
        #expect(try store.savedPlan() == nil)
    }

    @Test("A yes to a health question puts the advice to see a professional on the form")
    func doctorFirst() throws {
        var context = PlanFixture.context(try PlanFixture.store())
        #expect(try PlanLoader.load(context: context).doctorFirst == false)
        context.asksForDoctor = { true }
        #expect(try PlanLoader.load(context: context).doctorFirst)
    }

    // MARK: - Replacing a plan

    @Test("The old plan can be brought back until a new one is made")
    func replacing() async throws {
        let store = try PlanFixture.storeWithPlan()
        let model = PlanModel(context: PlanFixture.context(store))
        await model.load()
        let old = try #require(model.snapshot?.saved?.planId)
        await model.delete()
        #expect(model.snapshot?.canRestore == true)
        await model.refreshPreview(after: .zero)
        #expect(model.preview?.fits == true)
        // Looking at a new plan takes nothing away from the old one.
        await model.restore()
        #expect(model.snapshot?.saved?.planId == old)
        await model.delete()
        model.setKind(.build)
        await model.create()
        #expect(model.snapshot?.saved != nil && model.snapshot?.canRestore == false)
    }
}
