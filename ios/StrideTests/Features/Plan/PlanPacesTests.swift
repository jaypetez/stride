import Foundation
import StrideEngine
import Testing

@testable import Stride

/// Plan → Paces (IOS-127; Android `PlanPacesViewModelTest`): heat only slows, a time trial changes the fitness score and
/// removing it changes it back, what cannot be right is refused, and a stop shows none of it.
@MainActor
@Suite("Plan paces", .serialized, .appCheckInsStayEmpty)
struct PlanPacesTests {
    private static func model(_ context: PlanContext) async throws -> (PlanModel, SavedPlan) {
        let model = PlanModel(context: context)
        await model.load()
        return (model, try #require(model.snapshot?.saved))
    }

    private static func midPlan() async throws -> (PlanModel, SavedPlan) {
        try await model(PlanFixture.context(try PlanFixture.storeWithPlan(), at: PlanFixture.midPlan))
    }

    /// The seconds of "5:43–5:04".
    private static func seconds(_ range: String) -> [Int] {
        range.split(separator: "–").map { pace in
            pace.split(separator: ":").compactMap { Int($0) }.reduce(0) { $0 * 60 + $1 }
        }
    }

    // MARK: Heat

    @Test("Heat only slows the paces, and too much of it leaves none")
    func heat() async throws {
        let (model, saved) = try await Self.midPlan()
        #expect(model.paces(of: saved)?.rows.compactMap(\.inHeat).isEmpty == true)

        model.setHeat(true)
        let warm = try #require(model.paces(of: saved))
        #expect(warm.weather?.heat.status == .slower)
        let slowed = warm.rows.filter { $0.inHeat != nil }
        #expect(!slowed.isEmpty)
        for row in slowed {
            let pairs = zip(Self.seconds(try #require(row.inHeat)), Self.seconds(row.range))
            #expect(pairs.allSatisfy { $0 >= $1 })
        }

        model.moveWeather(warmer: 20)
        model.moveWeather(damper: 20)
        let hot = try #require(model.paces(of: saved))
        #expect(hot.weather?.heat.status == .tooHot)
        #expect(hot.rows.allSatisfy { $0.inHeat == nil })
        let row = PlanPaceRow(row: hot.rows[0], unit: hot.unit, isByFeel: true)
        #expect(row.value == PlanPacesText.byFeel)

        model.setHeat(false)
        #expect(model.paces(of: saved) == saved.paces)
    }

    // MARK: Time trials

    @Test("A time trial changes the fitness score, and removing it changes it back")
    func timeTrialSetsTheScore() async throws {
        let (model, before) = try await Self.midPlan()
        model.openTrial()
        model.editTrial { $0.time = "18:00" }
        await model.saveTrial()
        #expect(model.pacing.form == nil && model.pacing.notice == .saved)
        let trial = try #require(model.snapshot?.trials.first)
        #expect(trial.text.distance == "5 km" && trial.text.time == "18:00")
        let score = try #require(model.snapshot?.saved?.fitness)
        #expect(score.source == .timeTrial && score.vdotText != before.fitness?.vdotText)
        #expect(PlanPacesText.fitness(score).contains("5 km"))

        await model.removeTrial(trial.trial)
        #expect(model.snapshot?.trials.isEmpty == true)
        #expect(model.snapshot?.saved?.fitness == before.fitness)

        await model.undoTrial()
        #expect(model.snapshot?.trials.first == trial && model.pacing.notice == nil)
        #expect(model.snapshot?.saved?.fitness == score)
    }

    @Test("A changed time trial replaces the old one, and undo brings it back")
    func changeAndUndo() async throws {
        let (model, _) = try await Self.midPlan()
        for time in ["18:00", "19:00"] {
            model.openTrial()
            model.editTrial { $0.time = time }
            await model.saveTrial()
        }
        #expect(model.snapshot?.trials.count == 2)
        let slower = try #require(model.snapshot?.trials.first { $0.text.time == "19:00" })

        // Changed into the other one: refused, and nothing is lost.
        model.openTrial(slower.trial)
        model.editTrial { $0.time = "18:00" }
        await model.saveTrial()
        #expect(model.pacing.form?.error == StrideEngine.shared.timeTrialAlreadyStored)
        #expect(model.snapshot?.trials.count == 2)

        model.editTrial { $0.time = "20:00" }
        await model.saveTrial()
        #expect(Set(model.snapshot?.trials.map(\.text.time) ?? []) == ["18:00", "20:00"])
        await model.undoTrial()
        #expect(Set(model.snapshot?.trials.map(\.text.time) ?? []) == ["18:00", "19:00"])
    }

    @Test("What cannot be right is refused with a reason", arguments: ["", "fast", "0:30", "9:59:59"])
    func impossibleTimes(time: String) async throws {
        let (model, _) = try await Self.midPlan()
        model.openTrial()
        model.editTrial { $0.time = time }
        await model.saveTrial()
        #expect(model.pacing.form?.error?.isEmpty == false)
        #expect(model.snapshot?.trials.isEmpty == true)
    }

    @Test("A distance that cannot be read and a day to come are refused")
    func impossibleDistanceAndDay() async throws {
        let (model, _) = try await Self.midPlan()
        model.openTrial()
        model.editTrial {
            $0.time = "18:00"
            $0.distanceM = nil
        }
        await model.saveTrial()
        #expect(model.pacing.form?.error == "Enter a distance from 1 to 100 km.")
        model.editTrial {
            $0.distanceM = 5_000
            $0.date = "2027-01-21"
        }
        await model.saveTrial()
        #expect(model.pacing.form?.error?.isEmpty == false && model.snapshot?.trials.isEmpty == true)
    }

    @Test("A new plan starts from the time trial")
    func newPlan() async throws {
        let store = try PlanFixture.storeWithPlan()
        let context = PlanFixture.context(store)
        let usual = try #require(try PlanLoader.load(context: context).saved?.paces)
        let trial = TimeTrial(id: "tt", date: "2026-12-05", distanceM: 5_000, timeSec: 1_080)
        try store.saveTimeTrial(TimeTrialRecord(trial, createdAt: "2026-12-05T10:00:00Z"))
        _ = try PlanLoader.create(PlanFixture.tenK, context: context)
        let saved = try #require(try PlanLoader.load(context: context).saved)
        #expect(saved.paces?.vdotText == saved.fitness?.vdotText)
        #expect(saved.paces?.vdotText != usual.vdotText)
    }

    // MARK: Stop

    @Test("A stop shows no pace, no heat and no time trial, and takes no new one")
    func stop() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        let context = SessionFixture.context(fixture, checkIns)
        let (model, saved) = try await Self.model(context)
        #expect(saved.paces != nil)
        model.setHeat(true)
        model.openTrial()
        model.editTrial { $0.time = "18:00" }

        // The answer is kept while the form is open: Save stores nothing.
        try checkIns.answer(.cardiac, fixture.store.mode, clock: fixture.clock)
        await model.saveTrial()
        #expect(try fixture.store.timeTrials().isEmpty)
        #expect(model.snapshot?.isStopped == true && model.pacing == PlanPacesState())
        #expect(model.snapshot?.saved?.paces == nil && model.snapshot?.saved?.fitness == nil)
        #expect(model.snapshot?.trials.isEmpty == true)
        model.openTrial()
        #expect(model.pacing.form == nil)
    }
}
