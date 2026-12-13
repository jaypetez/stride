import Foundation
import StrideEngine

@testable import Stride

/// The plan screen's test data (IOS-046): the shared demo season in an in-memory store on a pinned day, and the
/// contexts that read it.
enum PlanFixture {
    /// Thursday 10 December 2026, 12:00 UTC: plans start on Monday 14 December.
    static let now = Date(timeIntervalSince1970: 1_796_904_000)
    /// Wednesday 20 January 2027, 12:00 UTC: week 6 of a plan made on `now`.
    static let midPlan = Date(timeIntervalSince1970: 1_800_446_400)
    static let today = "2026-12-10"

    /// An in-memory store holding the demo season ending today.
    static func store() throws -> StrideStore {
        let store = try StrideStore.inMemory()
        try DemoMode.load(into: store, today: today, fallbackZone: .gmt)
        return store
    }

    static func context(_ store: StrideStore?, at instant: Date = now, units: Units = .metric) -> PlanContext {
        PlanContext(store: { store }, clock: .pinned(at: instant, zone: .gmt), units: { units })
    }

    /// A 10K race on Sunday 7 March 2027 with a 45:00 goal, five run days, the long run on Sunday.
    static let tenK = PlanFormRequest(
        kind: .race, distance: .tenK, raceDate: "2027-03-07", goalTimeSec: 2_700,
        preferences: PlanPreferences(runDaysPerWeek: 5, longRunDay: 7))

    /// A store with the demo season and a saved 10K plan made on `now`.
    static func storeWithPlan() throws -> StrideStore {
        let store = try store()
        _ = try PlanLoader.create(tenK, context: context(store))
        return store
    }
}
