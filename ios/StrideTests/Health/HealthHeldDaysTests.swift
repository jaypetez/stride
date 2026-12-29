import Foundation
import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// An Apple Health read is a sync for the log of held days, as a Garmin sync is (#1311; Android `HealthConnectSyncer`).
@MainActor
@Suite("Apple Health and the held days", .appCheckInsStayEmpty)
struct HealthHeldDaysTests {
    @Test("A read is a sync for the held days, also without a new run, so deleting the answers takes them")
    func readsSettleHeldWeeks() async throws {
        #expect(try await heldDaysLeft(secondRead: [HealthFixtures.run()]).isEmpty)
        // Refused access reads the same: the week still waits, and nothing in it counts as missed.
        #expect(try await heldDaysLeft(secondRead: []) == ["2026-12-10"])
    }

    @Test("A plan that cannot be read does not keep the read from counting as a sync")
    func unreadablePlan() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        try harness.store.savePlan(id: "damaged", json: "{", keepingPrevious: false)
        let setting = HealthSetting(defaults: try #require(UserDefaults(suiteName: harness.suiteName)))
        setting.isOn = true
        let adapter = CountingAdapter()
        let health = HealthSyncer(
            source: FakeHealthStore(workouts: [HealthFixtures.run()]), holder: harness.holder,
            preferences: harness.preferences, setting: setting, clock: harness.clock, lock: harness.lock,
            adapter: adapter)
        #expect(await health.sync() == .success(newRuns: 1))
        #expect(adapter.count.withLock { $0 } == 1)
    }

    private final class CountingAdapter: PlanAdapting {
        let count = Mutex(0)

        func afterSync(store: StrideStore) throws { count.withLock { $0 += 1 } }
    }

    /// The held days left on a Monday once the answers were deleted, for a runner without Garmin: Thursday was held,
    /// after a first read, and Friday and Sunday were not run. `secondRead` is what Apple Health lists on the Monday.
    private func heldDaysLeft(secondRead: [HealthWorkoutInput]) async throws -> [String] {
        let harness = try SyncHarness()
        defer { harness.remove() }
        try DemoMode.load(into: harness.store, today: harness.clock.today, fallbackZone: .gmt)
        let plan = try TrainingPlan(json: SyncGolden.planJSON())
        try harness.store.savePlan(id: plan.id, json: plan.json, keepingPrevious: false)
        let setting = HealthSetting(defaults: try #require(UserDefaults(suiteName: harness.suiteName)))
        setting.isOn = true
        let checkIns = CheckInStore()
        let engine = StrideEngine.shared
        checkIns.changeDays(.real) { _ in
            let held = PlanDayLog(stored: #"{"excused":["2026-12-10"],"since":"2026-09-01"}"#)
            return engine.planDaysSynced(held, today: "2026-12-10")
        }
        let monday = StrideClock.pinned(at: harness.clock.now.addingTimeInterval(4 * 86_400), zone: .gmt)
        for (workouts, clock) in [([HealthFixtures.run()], harness.clock), (secondRead, monday)] {
            let runner = PlanAdaptationRunner(preferences: harness.preferences, clock: clock, checkIns: checkIns)
            let health = HealthSyncer(
                source: FakeHealthStore(workouts: workouts), holder: harness.holder, preferences: harness.preferences,
                setting: setting, clock: clock, lock: harness.lock, adapter: runner)
            #expect(await health.sync() == .success(newRuns: clock.today == monday.today ? 0 : 1))
        }
        #expect(try PlanDayLogTests.excused(checkIns.days(.real)) == ["2026-12-10"])
        try checkIns.deleteAnswers(in: harness.store, clock: monday)
        return try PlanDayLogTests.excused(checkIns.days(.real))
    }
}
