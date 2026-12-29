import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The adaptive plan (IOS-047, Android `PlanCheckInReplanTest` and `PlanAdaptationTest`): marks beat the matcher at
/// every later sync, "Re-plan now" saves a revision that undo restores exactly, the loop runs once a day and never
/// changes demo data, and the check-in is never saved. The engine decides; these tests prove the store keeps what
/// it decided.
@MainActor
@Suite("Adaptive plan", .serialized, .appCheckInsStayEmpty)
struct PlanAdaptTests {
    private static let today = PlanFixture.adaptToday

    private static func setUp(_ name: String) throws -> (StrideStore, PlanContext) {
        try PlanFixture.adaptStore(name)
    }

    private static func session(_ context: PlanContext) throws -> PlanSessionView {
        let view = try #require(try PlanLoader.load(context: context).saved).view
        let week = try #require(view.currentWeekIndex.map { view.weeks[$0] })
        let sessions = week.days.flatMap(\.sessions).filter { !$0.rest && $0.progressKey != nil }
        return try #require(sessions.first)
    }

    @Test("A mark shows at once and survives the next sync")
    func markBeatsTheMatcher() async throws {
        let (store, context) = try Self.setUp("mark")
        let target = try Self.session(context)
        let key = try #require(target.progressKey)

        let model = PlanModel(context: context)
        await model.load()
        await model.mark(key, action: .skipped)
        #expect(model.adaptMessage == nil)
        #expect(try Self.status(of: key, in: model) == "skipped")

        // A later sync re-matches every session: the runner's mark still wins.
        try PlanProgressRefresher(store: store, preferences: context.preferences, clock: context.clock).refresh()
        await model.load()
        #expect(try Self.status(of: key, in: model) == "skipped")
        let record = try #require(try store.savedPlan())
        let overrides = try store.planProgress(planId: record.planId).overrides
        #expect(overrides.map(\.sessionKey) == [key])
        #expect(overrides.first?.action == "skipped")
    }

    private static func status(of key: String, in model: PlanModel) throws -> String {
        let view = try #require(model.snapshot?.saved).view
        let sessions = view.weeks.flatMap(\.days).flatMap(\.sessions)
        return try #require(sessions.first { $0.progressKey == key }).status
    }

    @Test("An undo that cannot be done says so, also when what is stored cannot be read (#1277)")
    func undoFails() async throws {
        let (store, context) = try Self.setUp("undo-fails")
        let model = PlanModel(context: context)
        await model.load()
        try store.deletePlan()
        await model.undo()
        #expect(model.adaptMessage == PlanAdaptText.undoFailed)

        try store.savePlan(id: "broken", json: "not a plan", keepingPrevious: false)
        try store.savePlan(id: "broken", json: "not a plan either", keepingPrevious: true)
        model.adaptMessage = nil
        await model.undo()
        #expect(model.adaptMessage == PlanAdaptText.undoFailed)
        #expect(try store.savedPlan()?.planJson == "not a plan either")
    }

    @Test("Re-plan now saves a new revision; undo restores the previous one exactly")
    func replanAndUndo() async throws {
        let (store, context) = try Self.setUp("replan")
        let model = PlanModel(context: context)
        await model.load()
        // Opening the plan ran the day's loop; the re-plan starts from whatever it saved.
        let before = try #require(try store.savedPlan())
        let revision = try TrainingPlan(json: before.planJson).revision ?? 1
        #expect(model.snapshot?.saved?.adapt.canReplan == true)
        await model.replanNow()
        let saved = try #require(model.snapshot?.saved)
        #expect(saved.adapt.canUndo)
        #expect(saved.adapt.banner.lastChange?.kind == .manual)
        #expect(saved.adapt.banner.lastChange?.revision == revision + 1)
        #expect(try store.previousPlan()?.planJson == before.planJson)
        let replanned = try #require(try store.savedPlan())
        #expect(try TrainingPlan(json: replanned.planJson).revision == revision + 1)

        await model.undo()
        #expect(model.adaptMessage == PlanAdaptText.undone)
        let restored = try #require(try store.savedPlan())
        #expect(restored.planJson == before.planJson)
        #expect(try store.previousPlan() == nil)
        #expect(model.snapshot?.saved?.adapt.canUndo == false)
        #expect(model.snapshot?.saved?.adapt.banner.lastChange == nil)
    }

    @Test("An undo makes no day longer that a fever or severe pain holds (#1277)", arguments: ["fever", "pain"])
    func undoKeepsHeldDays(_ answer: String) async throws {
        let (store, context) = try Self.setUp("undo-\(answer)")
        let before = try #require(try store.savedPlan()).planJson
        if answer == "fever" {
            try context.checkIns.answer(.systemic, store.mode, clock: context.clock)
        } else {
            let knee = PainReport(area: .knee, severity: .severe, changesStride: false, since: Self.today)
            try context.checkIns.answer(knee, in: store, clock: context.clock)
        }
        let model = PlanModel(context: context)
        await model.load()
        await model.replanNow()
        let replanned = try Self.minutes(try #require(try store.savedPlan()).planJson)
        await model.undo()
        // Not "as it was": the held days stay easier.
        #expect(try #require(model.adaptMessage).hasSuffix("The days your check-in holds stay easy or off."))
        let after = try #require(try store.savedPlan()).planJson
        #expect(after != before, "the plan as it was saved asks more of a held day")
        // Tomorrow is held by both answers; the plan's last week by neither.
        let tomorrow = "2027-01-14"
        let restored = try Self.minutes(after)
        #expect(try #require(restored[tomorrow]) <= (try #require(replanned[tomorrow])) + 0.01)
        let last = try #require(restored.keys.max())
        #expect(restored[last] == (try Self.minutes(before))[last])
        // It can be opened again.
        #expect(try PlanLoader.load(context: context).saved != nil)
    }

    /// The minutes planned on each day.
    private static func minutes(_ planJson: String) throws -> [String: Double] {
        let days = try TrainingPlan(json: planJson).weeks.flatMap(\.days)
        return Dictionary(
            days.compactMap { day in
                day.date.map { ($0, day.sessions.reduce(0) { $0 + ($1.targetDurationSec ?? 0) / 60 }) }
            },
            uniquingKeysWith: +)
    }

    @Test("Re-plan now and undo each write the shared .ics again (#926)")
    func replanRewritesTheIcs() async throws {
        let (store, context) = try Self.setUp("replan-ics")
        let model = PlanModel(context: context)
        await model.load()
        func fileKey() throws -> String {
            let saved = try #require(model.snapshot?.saved)
            return PlanExportKey.file(planId: saved.planId, revision: saved.revision)
        }
        let before = try fileKey()
        let current = try #require(try store.savedPlan())
        #expect(model.snapshot?.saved?.revision == (try TrainingPlan(json: current.planJson).revision ?? 1))

        // The menu's task is keyed on this: a re-plan keeps the plan's id but must still write the file again.
        await model.replanNow()
        let replanned = try fileKey()
        #expect(model.snapshot?.saved?.planId == current.planId)
        #expect(replanned != before)
        let export = PlanExportModel(context: context, access: FakePlanCalendarAccess(.notDetermined))
        await export.prepare()
        #expect(export.file == (try PlanExportLoader.file(context: context)))

        await model.undo()
        #expect(try fileKey() != replanned)
    }

    @Test("The loop runs once a day, and never changes demo data")
    func loopRunsOnceADay() throws {
        let (store, context) = try Self.setUp("loop")
        let first = try PlanAdaptLoader.adaptIfNewDay(store, preferences: context.preferences, clock: context.clock)
        #expect(first != nil)
        let record = try #require(try store.savedPlan())
        #expect(try StrideEngine.shared.adaptBanner(stateJson: record.stateJson).checkedOn == Self.today)
        let again = try PlanAdaptLoader.adaptIfNewDay(store, preferences: context.preferences, clock: context.clock)
        #expect(again == nil)

        let demo = try StrideStore.inMemory(.demo)
        try DemoMode.load(into: demo, today: Self.today, fallbackZone: .gmt)
        var demoContext = PlanFixture.context(demo)
        demoContext.preferences = context.preferences
        _ = try PlanLoader.create(PlanFixture.tenK, context: demoContext)
        let saved = try #require(try demo.savedPlan())
        _ = try PlanAdaptLoader.adapt(demo, preferences: context.preferences, clock: context.clock)
        #expect(try demo.savedPlan() == saved)
        #expect(try PlanAdaptLoader.adaptIfNewDay(demo, preferences: context.preferences, clock: context.clock) == nil)
    }

    @Test("A cardiac check-in shows only the safety message and saves nothing")
    func cardiacCheckInHalts() async throws {
        let (store, context) = try Self.setUp("cardiac")
        let model = PlanModel(context: context)
        await model.load()
        let before = try store.savedPlan()

        model.setCheckInOpen(true)
        await model.runCheckIn(.cardiac)
        let result = try #require(model.checkIn.result)
        #expect(result.halted)
        #expect(result.today.isEmpty)
        #expect(result.changes.isEmpty)
        #expect(result.reasons.contains { $0.contains("clinician") })
        #expect(try store.savedPlan() == before)

        // A milder answer does not lift the stop; a clinician's clearance does.
        await model.runCheckIn(.systemic)
        #expect(model.checkIn.result?.halted == true)
        #expect(model.snapshot?.saved?.checkIn?.stopped == true)
        await model.changeCheckIn { try $0.clinicianCleared($1.mode, clock: $2) }
        model.setCheckInOpen(true)
        await model.runCheckIn(.systemic)
        let systemic = try #require(model.checkIn.result)
        #expect(!systemic.halted)
        #expect(systemic.today.isEmpty)
        #expect(try store.savedPlan() == before)

        model.setCheckInOpen(false)
        #expect(model.checkIn == PlanCheckInState())
    }
}
