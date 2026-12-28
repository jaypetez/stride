import Foundation
import StrideEngine
import Testing

@testable import Stride

/// "Change your plan" and the session page's Move and Shorten (IOS-126; Android `PlanEditViewModelTest`,
/// `SessionViewModelTest`): nothing is saved before it was shown and confirmed, a refusal changes nothing, a check-in
/// comes first, and only the last change can be taken back.
@MainActor
@Suite("Plan changes")
struct PlanEditTests {
    struct Fixture {
        let store: StrideStore
        let context: PlanContext
        let model: PlanEditModel
        /// A run ahead, and a day of its week it may go to.
        let from: String
        let target: String

        func plan() throws -> TrainingPlan {
            try TrainingPlan(json: try #require(try store.savedPlan()).planJson)
        }

        /// How long the saved plan's sessions on `date` take.
        func seconds(on date: String) throws -> Double {
            let saved = try JSONDecoder().decode(SavedDays.self, from: Data(try plan().json.utf8))
            let day = saved.weeks.flatMap(\.days).first { $0.date == date }
            return (day?.sessions ?? []).compactMap(\.targetDurationSec).reduce(0, +)
        }
    }

    /// The demo season's 10K plan on Wednesday 13 January 2027, with a move that works.
    static func fixture(_ name: String) async throws -> Fixture {
        let (store, context) = try PlanFixture.adaptStore("edit-\(name)")
        let model = PlanEditModel(context: context)
        await model.load()
        let content = try #require(model.content)
        for week in content.weeks {
            let runs = week.days.filter { $0.canEdit && $0.hasRun }
            let rests = week.days.filter { $0.canEdit && !$0.hasRun }
            for run in runs {
                for rest in rests {
                    let request = PlanEditRequest.move(from: run.date, to: rest.date)
                    if case .shown(let shown) = PlanChangeStore(context: context).preview({ _ in request }),
                        shown.preview.canApply
                    {
                        return Fixture(store: store, context: context, model: model, from: run.date, target: rest.date)
                    }
                }
            }
        }
        throw NoMove()
    }

    private struct NoMove: Error {}

    @MainActor private final class Saving { var isDone = false }

    /// A race two days ahead is a new, rushed one.
    private static let tooSoon = PlanEditRequest.goal(.init(date: "2027-01-15"))

    // MARK: - Shown first

    @Test("Nothing is saved before the change on show is confirmed, and confirming saves just that")
    func previewSavesNothing() async throws {
        let fixture = try await Self.fixture("confirm")
        let before = try #require(try fixture.store.savedPlan())
        await fixture.model.move(from: fixture.from, to: fixture.target)
        let shown = try #require(fixture.model.change.shown)
        #expect(fixture.model.change.isOpen && shown.preview.canApply && !shown.preview.changes.isEmpty)
        #expect(shown.movedNote == .untilRebuild)
        #expect(try fixture.store.savedPlan() == before)

        fixture.model.change.cancel()
        #expect(!fixture.model.change.isOpen && fixture.model.change.shown == nil)
        await fixture.model.apply()
        #expect(try fixture.store.savedPlan() == before && fixture.model.change.notice == nil)

        await fixture.model.move(from: fixture.from, to: fixture.target)
        await fixture.model.apply()
        #expect(fixture.model.change.notice == .saved(title: shown.preview.title))
        #expect(!fixture.model.change.isOpen)
        #expect(try fixture.plan().revision == (TrainingPlan(json: before.planJson).revision ?? 1) + 1)
        var previous = before
        previous.slot = .previous
        #expect(try fixture.store.previousPlan() == previous)
        let day = try #require(fixture.model.content?.weeks.flatMap(\.days).first { $0.date == fixture.target })
        #expect(day.hasRun)
    }

    @Test("A change that does not fit says why, offers no save and changes nothing")
    func refused() async throws {
        let fixture = try await Self.fixture("refused")
        let before = try fixture.store.savedPlan()
        await fixture.model.change.preview(Self.tooSoon)
        let preview = try #require(fixture.model.change.shown?.preview)
        #expect(preview.status == .refused && !preview.canApply && !preview.message.isEmpty)
        #expect(preview.changes.isEmpty && fixture.model.change.shown?.movedNote == nil)
        await fixture.model.apply()
        #expect(try fixture.store.savedPlan() == before && fixture.model.change.isOpen)
    }

    @Test("Past days and the runs already done stay as they are")
    func pastStays() async throws {
        let fixture = try await Self.fixture("past")
        func past() throws -> [PlanWeekDay] {
            let day = try TodayLoader(fixture.store, context: fixture.context).day()
            return (1...5).compactMap { day.planWeek($0) }.flatMap(\.days).filter(\.isPast)
        }
        let before = try past()
        #expect(before.contains { $0.sessions.contains { $0.state == .done } })
        fixture.model.edit { $0.runDays = 4 }
        await fixture.model.preview(.days)
        #expect(fixture.model.change.shown?.preview.canApply == true)
        await fixture.model.apply()
        #expect(fixture.model.change.successes == 1)
        #expect(try past() == before)
    }

    @Test("When the plan changed under the preview nothing is saved, and the same change is shown again")
    func planChangedMeanwhile() async throws {
        let fixture = try await Self.fixture("stale")
        await fixture.model.move(from: fixture.from, to: fixture.target)
        // Another window rebuilds the plan.
        _ = try PlanAdaptLoader.replanNow(
            fixture.store, preferences: fixture.context.preferences, clock: fixture.context.clock)
        let now = try fixture.store.savedPlan()
        await fixture.model.apply()
        #expect(try fixture.store.savedPlan() == now)
        #expect(fixture.model.change.isOpen && fixture.model.change.isNew && fixture.model.change.shown != nil)
        #expect(fixture.model.change.notice == nil)
    }

    @Test("A change shown before midnight is not saved on the next day")
    func previewedYesterday() async throws {
        let fixture = try await Self.fixture("midnight")
        let before = try fixture.store.savedPlan()
        await fixture.model.move(from: fixture.from, to: fixture.target)
        let shown = try #require(fixture.model.change.shown)
        var next = fixture.context
        next.clock = .pinned(at: PlanFixture.adaptDay.addingTimeInterval(86_400), zone: .gmt)
        guard case .planChanged = PlanChangeStore(context: next).save(shown.draft) else {
            Issue.record("yesterday's preview was saved")
            return
        }
        #expect(try fixture.store.savedPlan() == before)
        await fixture.model.apply()
        #expect(fixture.model.change.successes == 1, "on its own day it is saved")
    }

    @Test("A run that a sync matched since the preview: nothing is saved, and the change is shown again")
    func ranMeanwhile() async throws {
        let fixture = try await Self.fixture("ran")
        let before = try fixture.store.savedPlan()
        await fixture.model.move(from: fixture.from, to: fixture.target)
        // The last run was today's.
        try fixture.store.write { db in
            try db.execute(
                sql: """
                    UPDATE activity SET start_epoch_sec = ?, local_date = ?
                    WHERE id = (SELECT id FROM activity ORDER BY start_epoch_sec DESC LIMIT 1)
                    """, arguments: [Int(PlanFixture.adaptDay.timeIntervalSince1970) - 3_600, PlanFixture.adaptToday])
        }
        try PlanAdaptLoader.refreshProgress(
            fixture.store, preferences: fixture.context.preferences, clock: fixture.context.clock)
        await fixture.model.apply()
        #expect(try fixture.store.savedPlan() == before)
        #expect(fixture.model.change.isOpen && fixture.model.change.isNew && fixture.model.change.successes == 0)
    }

    // MARK: - The check-ins come first

    @Test("While training is stopped there is nothing to change, and an open change closes")
    func stopped() async throws {
        let fixture = try await Self.fixture("stopped")
        let before = try fixture.store.savedPlan()
        await fixture.model.move(from: fixture.from, to: fixture.target)
        try fixture.context.checkIns.answer(.cardiac, fixture.store.mode, clock: fixture.context.clock)
        // Confirmed before the page heard of it.
        await fixture.model.change.apply()
        #expect(try fixture.store.savedPlan() == before)
        #expect(fixture.model.change.notice == .paused && !fixture.model.change.isOpen)

        await fixture.model.change.preview(.skip(date: fixture.from))
        #expect(fixture.model.change.notice == .paused && fixture.model.change.shown == nil)

        await fixture.model.load()
        guard case .paused(let today) = fixture.model.state else {
            Issue.record("the page still offers changes")
            return
        }
        #expect(TodayHeroContent(today).tone == .stop && fixture.model.page == nil)
        #expect(fixture.model.change.notice == nil)
    }

    @Test("No run goes onto a day a check-in holds, and it says why")
    func heldDay() async throws {
        let fixture = try await Self.fixture("held")
        try fixture.context.checkIns.answer(.systemic, fixture.store.mode, clock: fixture.context.clock)
        await fixture.model.load()
        let today = PlanFixture.adaptToday
        let before = try fixture.store.savedPlan()
        let later = try #require(
            fixture.model.content?.weeks.dropFirst(2).flatMap(\.days).first { $0.canEdit && $0.hasRun })
        await fixture.model.move(from: later.date, to: today)
        let preview = try #require(fixture.model.change.shown?.preview)
        #expect(preview.status == .refused && !preview.canApply && !preview.message.isEmpty)
        #expect(preview.alternative == nil)
        await fixture.model.apply()
        #expect(try fixture.store.savedPlan() == before)
    }

    @Test("A change to the plan never shortens the rest a check-in asks for")
    func holdIsKept() async throws {
        let fixture = try await Self.fixture("hold")
        let checkIns = fixture.context.checkIns
        try checkIns.answer(.systemic, fixture.store.mode, clock: fixture.context.clock)
        let kept = checkIns.summary(fixture.store.mode, clock: fixture.context.clock)
        func held() throws -> [PlanWeekDay] {
            let day = try TodayLoader(fixture.store, context: fixture.context).day()
            return try #require(day.planWeek()).days.filter { $0.date == PlanFixture.adaptToday }
        }
        let before = try held()
        await fixture.model.load()
        fixture.model.edit { $0.runDays = 4 }
        await fixture.model.preview(.days)
        await fixture.model.apply()
        #expect(fixture.model.change.successes == 1, "the change was saved")
        #expect(checkIns.summary(fixture.store.mode, clock: fixture.context.clock) == kept)
        #expect(try held().map(\.canEdit) == before.map(\.canEdit))
        #expect(try TodayLoader(fixture.store, context: fixture.context).load().report.answer.session == nil)
    }

    // MARK: - Undo

    @Test("One undo brings the plan back as it was")
    func undo() async throws {
        let fixture = try await Self.fixture("undo")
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

    @Test("A change is not undone once the plan changed again, and it says so")
    func undoRefused() async throws {
        let fixture = try await Self.fixture("undo-refused")
        await fixture.model.move(from: fixture.from, to: fixture.target)
        await fixture.model.apply()
        _ = try PlanAdaptLoader.replanNow(
            fixture.store, preferences: fixture.context.preferences, clock: fixture.context.clock)
        let now = try fixture.plan().json
        await fixture.model.undo()
        #expect(try fixture.plan().json == now)
        #expect(fixture.model.change.notice == .undoRefused && fixture.model.change.failures == 1)
    }

    /// An undo gives the old revision number back, and the next change gets the same one.
    @Test("An old card never undoes a later change with the same number")
    func undoKnowsItsChange() async throws {
        let fixture = try await Self.fixture("undo-later")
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

extension PlanEditTests {
    // MARK: - The form

    @Test("The fields open on the plan, keep the break in order, and say what cannot be read")
    func form() async throws {
        let fixture = try await Self.fixture("form")
        let model = fixture.model
        #expect(model.page?.timeOffDays == 7 && model.page?.daysChanged == false && model.page?.raceChanged == false)
        #expect(model.page?.hasRace == true && model.page?.raceDate == "2027-03-07")
        model.startTimeOff(on: "2027-01-20")
        #expect(model.form?.timeOffTo == "2027-01-26")
        model.edit { $0.timeOffTo = "2027-01-01" }
        #expect(model.page?.timeOffDays == 1)

        model.edit { $0.goalTime = "soon" }
        await model.preview(.race)
        #expect(model.problem == .goalTime && !model.change.isOpen)
        model.edit { $0.goalTime = "48:00" }
        #expect(model.problem == nil)
        await model.preview(.race)
        #expect(model.change.shown?.request == .goal(.init(goalTimeSec: 2_880, clearGoalTime: false)))
        await model.apply()
        #expect(model.page?.goalTime == "0:48:00" && model.page?.raceChanged == false)
    }

    @Test("The form stays while the plan is read again after a change")
    func formStays() async throws {
        let fixture = try await Self.fixture("form-stays")
        let model = fixture.model
        await model.move(from: fixture.from, to: fixture.target)
        let saving = Saving()
        let task = Task {
            await model.apply()
            saving.isDone = true
        }
        var wasGone = false
        while !saving.isDone {
            if model.form == nil || model.page == nil { wasGone = true }
            await Task.yield()
        }
        await task.value
        #expect(!wasGone && model.change.successes == 1)
    }

    @Test("A race on the way is added and taken out")
    func tuneUp() async throws {
        let fixture = try await Self.fixture("tune-up")
        let model = fixture.model
        await model.preview(.tuneUp)
        #expect(!model.change.isOpen)
        model.edit {
            $0.tuneUpDate = "2027-02-07"
            $0.tuneUpName = " Park 5K "
        }
        await model.preview(.tuneUp)
        #expect(model.change.shown?.preview.canApply == true)
        await model.apply()
        #expect(model.page?.tuneUps.map(\.name) == ["Park 5K"] && model.form?.tuneUpDate == nil)
        await model.removeTuneUp(on: "2027-02-07")
        await model.apply()
        #expect(model.page?.tuneUps.isEmpty == true)
    }

    @Test("Without a plan, and without a database, the page says so")
    func otherStates() async throws {
        let empty = PlanEditModel(context: PlanFixture.context(try PlanFixture.store()))
        await empty.load()
        guard case .noPlan = empty.state else {
            Issue.record("no plan was found")
            return
        }
        let broken = PlanEditModel(context: PlanFixture.context(nil))
        await broken.load()
        guard case .failed = broken.state else {
            Issue.record("the page did not fail")
            return
        }
    }
}

/// The dated sessions of a saved plan, for how long they take.
private struct SavedDays: Decodable { let weeks: [SavedWeek] }

private struct SavedWeek: Decodable { let days: [SavedDay] }

private struct SavedDay: Decodable {
    let date: String?
    let sessions: [SavedSession]
}

private struct SavedSession: Decodable { let targetDurationSec: Double? }
