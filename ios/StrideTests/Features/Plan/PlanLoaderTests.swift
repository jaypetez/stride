import Foundation
import StrideEngine
import Testing

@testable import Stride

/// The plan builder (IOS-046) from the store to the screen: the app makes the same plan as Android for every kind of
/// plan (`contracts/science-golden/plan-builder.json`, which Android's `PlanBuilderParityTest` also holds), saves it,
/// shows it, and refuses what the engine refuses.
@Suite("Plan loader", .appCheckInsStayEmpty)
struct PlanLoaderTests {
    // MARK: - The same plan as Android

    private static let goldenURL = URL(fileURLWithPath: #filePath)
        .deletingLastPathComponent()  // Plan
        .deletingLastPathComponent()  // Features
        .deletingLastPathComponent()  // StrideTests
        .deletingLastPathComponent()  // ios
        .deletingLastPathComponent()  // repository root
        .appendingPathComponent("contracts/science-golden/plan-builder.json")

    private static func goldenCases() throws -> [[String: Any]] {
        let data = try Data(contentsOf: goldenURL)
        let root = try #require(try JSONSerialization.jsonObject(with: data) as? [String: Any])
        return try #require(root["cases"] as? [[String: Any]])
    }

    /// Mismatches between two JSON trees: strings and booleans exactly, numbers within 1e-9 relative.
    private static func diff(_ expected: Any, _ actual: Any, _ path: String = "$") -> [String] {
        switch (expected, actual) {
        case (let lhs as [String: Any], let rhs as [String: Any]):
            return Set(lhs.keys).union(rhs.keys).sorted().flatMap { key in
                diff(lhs[key] ?? NSNull(), rhs[key] ?? NSNull(), "\(path).\(key)")
            }
        case (let lhs as [Any], let rhs as [Any]):
            guard lhs.count == rhs.count else { return ["\(path): \(lhs.count) vs \(rhs.count) items"] }
            return zip(lhs, rhs).enumerated().flatMap { index, pair in diff(pair.0, pair.1, "\(path)[\(index)]") }
        case (let lhs as String, let rhs as String):
            return lhs == rhs ? [] : ["\(path): \(lhs) vs \(rhs)"]
        case (let lhs as NSNumber, let rhs as NSNumber):
            let tolerance = 1e-9 * max(abs(lhs.doubleValue), abs(rhs.doubleValue), 1)
            return abs(lhs.doubleValue - rhs.doubleValue) <= tolerance ? [] : ["\(path): \(lhs) vs \(rhs)"]
        case (is NSNull, is NSNull):
            return []
        default:
            return ["\(path): \(expected) vs \(actual)"]
        }
    }

    @Test("Every kind of plan the form makes from the demo season is the plan Android makes")
    func theAppMakesTheGoldenPlans() throws {
        let built = try Self.goldenCases().filter { ($0["fn"] as? String) == "buildFormPlan" }
            .filter { (($0["output"] as? [String: Any])?["outcome"] as? String) == "built" }
        #expect(built.count == 6)
        for golden in built {
            let name = golden["name"] as? String ?? "?"
            let input = try #require(golden["input"] as? [String: Any])
            let requestData = try JSONSerialization.data(withJSONObject: try #require(input["request"]))
            let request = try JSONDecoder().decode(PlanFormRequest.self, from: requestData)
            let store = try PlanFixture.store()
            let outcome = try PlanLoader.create(request, context: PlanFixture.context(store))
            #expect(outcome == .created(repairs: []), "\(name)")
            let saved = try #require(try store.savedPlan(), "\(name)")
            let actual = try JSONSerialization.jsonObject(with: Data(saved.planJson.utf8))
            let expected = try #require((golden["output"] as? [String: Any])?["plan"])
            let mismatches = Self.diff(expected, actual)
            #expect(mismatches.isEmpty, "\(name): \(mismatches.prefix(5))")
        }
    }

    // MARK: - Loading, creating, deleting

    @Test("Without a database the form still opens, with the engine's dates and no seed")
    func loadsWithoutAStore() throws {
        let snapshot = try PlanLoader.load(context: PlanFixture.context(nil))
        #expect(snapshot.today == "2026-12-10")
        #expect(snapshot.defaults.earliestRaceDate == "2026-12-20")
        #expect(snapshot.defaults.defaultRaceDate == "2027-03-04")
        #expect(snapshot.seed == nil)
        #expect(snapshot.saved == nil)
        let refused = try PlanLoader.create(PlanFixture.tenK, context: PlanFixture.context(nil))
        #expect(refused == .notSaved(reasons: [PlanBuilderText.nowhereToSave]))
    }

    @Test("The demo season seeds the build form; a created plan is saved and shown")
    func createsAndShowsAPlan() throws {
        let store = try PlanFixture.store()
        let before = try PlanLoader.load(context: PlanFixture.context(store))
        #expect(before.seed != nil)
        #expect(before.saved == nil)
        #expect(try PlanLoader.create(PlanFixture.tenK, context: PlanFixture.context(store)) == .created(repairs: []))
        let after = try PlanLoader.load(context: PlanFixture.context(store))
        let saved = try #require(after.saved)
        #expect(saved.planId == "plan-1796904000")
        #expect(saved.view.distance == "10k")
        #expect(saved.view.goalTimeText == "45:00")
        #expect(saved.view.currentWeekIndex == nil)
        #expect(saved.view.ladder != nil)
        let later = PlanFixture.context(store, at: PlanFixture.midPlan)
        let midPlan = try #require(try PlanLoader.load(context: later).saved)
        #expect(midPlan.view.currentWeekIndex == 5)
        #expect(midPlan.view.weeks[5].isCurrent)
        let miles = try #require(try PlanLoader.load(context: PlanFixture.context(store, units: .imperial)).saved)
        #expect(miles.view.distanceUnit == "mi")
    }

    @Test("A race too soon is refused and nothing is saved; delete removes the plan")
    func refusesAndDeletes() throws {
        let store = try PlanFixture.storeWithPlan()
        var tooSoon = PlanFixture.tenK
        tooSoon.raceDate = "2026-12-13"
        guard case .invalid(let message) = try PlanLoader.create(tooSoon, context: PlanFixture.context(store)) else {
            Issue.record("a race before the first full week must be refused")
            return
        }
        #expect(message.contains("2026-12-20"))
        #expect(try store.savedPlan()?.planId == "plan-1796904000")
        try PlanLoader.delete(context: PlanFixture.context(store))
        #expect(try store.savedPlan() == nil)
    }

    @Test("A new plan keeps the day until which the old plan allows no longer long run (#1219)")
    func aNewPlanWaitsLikeTheOldOne() throws {
        let store = try PlanFixture.store()
        let context = PlanFixture.context(store)
        let marathon = PlanFormRequest(
            kind: .race, distance: .marathon, raceDate: "2027-04-04",
            preferences: PlanPreferences(runDaysPerWeek: 5, longRunDay: 7, extraLongRuns: true))
        func make() throws -> String {
            guard case .created = try PlanLoader.create(marathon, context: context) else {
                Issue.record("no plan was made")
                return ""
            }
            return try #require(try store.savedPlan()).planJson
        }
        // The old plan's log knows the last day an illness held.
        _ = try make()
        try store.savePlanState(#"{"adaptation":{"easedUntil":"2026-12-20"}}"#)
        #expect(try make().contains(#""longRunsNotUntil":"2027-01-03""#))
        // The new plan knows the day itself, and the next one takes it from there.
        #expect(try make().contains(#""longRunsNotUntil":"2027-01-03""#))
        // A deleted plan leaves its longer long runs too, here one on the Sunday before the new plan starts.
        let old = #"""
            {"id":"old","createdAt":"2026-12-01","goal":{"distance":"marathon"},"startDate":"2026-12-07",
            "methodology":"daniels","weeks":[{"weekNumber":1,"phase":"build","focus":"","extraLongRun":true,"days":[
            {"day":7,"date":"2026-12-13","sessions":[
            {"type":"long","title":"","description":"","rationale":"","targetDistanceM":29000}]}]}]}
            """#
        try store.savePlan(id: "old", json: old, keepingPrevious: false)
        try PlanLoader.delete(context: context)
        #expect(try store.savedPlan() == nil)
        #expect(try store.deletedPlan() != nil)
        #expect(try make().contains(#""longRunsNotUntil":"2026-12-21""#))
        #expect(try store.deletedPlan() == nil)
    }

    @Test("The rest days of a deleted plan are no limit for the next one, with a sore knee too (as on Android)")
    func aDeletedPlanEasesNoDay() throws {
        func made(deleting old: PlanFormRequest?) throws -> (json: String, preview: PlanFormPreview?) {
            let store = try PlanFixture.store()
            let context = PlanFixture.context(store)
            if let old {
                _ = try PlanLoader.create(old, context: context)
                try PlanLoader.delete(context: context)
            }
            let sore = PainReport(area: .knee, severity: .moderate, changesStride: true)
            try context.checkIns.answer(sore, in: store, clock: context.clock)
            let preview = try PlanLoader.preview(PlanFixture.tenK, context: context)
            guard case .created = try PlanLoader.create(PlanFixture.tenK, context: context) else {
                Issue.record("no plan was made")
                return ("", preview)
            }
            return (try #require(try store.savedPlan()).planJson, preview)
        }
        // Three running days: it rested on days on which the new plan runs.
        let few = PlanFormRequest(
            kind: .build, weeks: 8, preferences: PlanPreferences(runDaysPerWeek: 3, longRunDay: 7))
        let alone = try made(deleting: nil)
        let after = try made(deleting: few)
        #expect(after.json == alone.json)
        #expect(after.preview == alone.preview)
        #expect(alone.preview?.lightDays.isEmpty == false)
    }

    @Test("A deleted plan that cannot be read never blocks a new one, and is not brought back")
    func aBrokenDeletedPlanBlocksNothing() throws {
        let store = try PlanFixture.store()
        let context = PlanFixture.context(store)
        try store.savePlan(id: "broken", json: "{", keepingPrevious: false)
        try PlanLoader.delete(context: context)
        #expect((try? PlanLoader.restore(context: context)) != true)
        #expect(try store.savedPlan() == nil)
        guard case .created = try PlanLoader.create(PlanFixture.tenK, context: context) else {
            Issue.record("no plan was made")
            return
        }
    }

    @Test("A deleted plan comes back as it was, with its state and its progress")
    func aDeletedPlanComesBack() throws {
        let store = try PlanFixture.storeWithPlan()
        let context = PlanFixture.context(store)
        let saved = try #require(try store.savedPlan())
        try PlanLoader.delete(context: context)
        #expect(try PlanLoader.restore(context: context))
        #expect(try store.savedPlan() == saved)
        #expect(try !PlanLoader.restore(context: context))
    }

    @Test("The guardrail seed is the latest stored daily load on or before today")
    func guardrailSeedReadsTheStoredLoad() throws {
        let store = try PlanFixture.store()
        #expect(try PlanLoader.guardrailSeed(store, today: PlanFixture.today) == PlanGuardrailSeed())
        try store.write { db in
            try DailyLoadRecord(date: "2026-12-09", load: 50, ctl: 41, atl: 47, tsb: -6).save(db)
            try DailyLoadRecord(date: "2026-12-11", load: 60, ctl: 43, atl: 49, tsb: -6).save(db)
        }
        let seed = try PlanLoader.guardrailSeed(store, today: PlanFixture.today)
        #expect(seed.seedCtl == 41)
        #expect(seed.seedAtl == 47)
    }

    // MARK: - Dates

    @Test("Day keys print in the phone's locale and survive the date picker")
    func datesPrintForTheLocale() throws {
        let britain = Locale(identifier: "en_GB")
        #expect(PlanDates.day("2026-12-13", locale: britain) == "Sun 13 Dec")
        #expect(PlanDates.shortDate("2026-12-13", locale: britain) == "13 Dec")
        #expect(PlanDates.weekday("2026-12-14", locale: britain) == "Mon")
        #expect(PlanDates.weekdayName(isoDay: 1, locale: britain) == "Mon")
        #expect(PlanDates.weekdayName(isoDay: 7, locale: britain) == "Sun")
        #expect(PlanDates.fullWeekdayName(isoDay: 6, locale: britain) == "Saturday")
        let date = try #require(PlanDates.date(fromKey: "2027-03-07"))
        #expect(PlanDates.key(from: date) == "2027-03-07")
        #expect(PlanDates.date(fromKey: "soon") == nil)
        #expect(PlanDates.day("soon") == "soon")
    }
}
