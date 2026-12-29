import Foundation
import GRDB
import StrideEngine
import SwiftUI
import Testing

@testable import Stride

/// The weeks on plan on Progress (IOS-129; Android `WeeksOnPlanText`): rest, an eased session and a check-in never
/// break them, more than the plan never helps, and they are words and a count, never a zero or a reason. The count
/// itself is the engine's, which `weeks-on-plan.json` pins for both apps.
@MainActor
@Suite("Weeks on plan", .appCheckInsStayEmpty)
struct WeeksOnPlanTests {
    /// The two sessions of the last full week that the tests leave out: a Tuesday and a Wednesday.
    private static let leftOut = ["2026-12-01", "2026-12-02"]
    private static let monday = StrideClock.pinned(
        at: FitnessFixture.clock.now.addingTimeInterval(-10 * 86_400), zone: .gmt)
    private static let tuesday = StrideClock.pinned(
        at: FitnessFixture.clock.now.addingTimeInterval(-9 * 86_400), zone: .gmt)

    /// The demo season four full weeks into its plan, every past session done but those on `missed`.
    private static func season(missed: [String] = []) throws -> TodayFixture.Synced {
        let fixture = try TodayFixture.demoAfterSync()
        try fixture.store.write { db in
            for var row in try PlanProgressRecord.filter(Column("date") < fixture.clock.today).fetchAll(db) {
                row.status = missed.contains(row.date) ? "missed" : "completed"
                if missed.contains(row.date) { row.activityId = nil }
                try row.update(db)
            }
        }
        return fixture
    }

    private static func dayLog(excused: [String] = []) -> PlanDayLog {
        let days = excused.map { "\"\($0)\"" }.joined(separator: ",")
        return PlanDayLog(
            stored: #"{"excused":[\#(days)],"since":"2026-09-01","syncedOn":"\#(FitnessFixture.today)"}"#)
    }

    private static func source(_ fixture: TodayFixture.Synced, _ checkIns: CheckInStore) -> FitnessSource {
        let store = fixture.store
        let profile = fixture.preferences.profile
        return FitnessSource(
            store: { store }, profile: { profile }, kept: { checkIns.kept($0) }, clock: fixture.clock,
            planDays: { checkIns.days($0) })
    }

    /// Progress over `fixture`, with `excused` in the log and what `answers` keeps.
    private static func model(
        _ fixture: TodayFixture.Synced, excused: [String] = [], answers: (CheckInStore) throws -> Void = { _ in }
    ) throws -> ProgressModel {
        let checkIns = CheckInStore()
        let log = dayLog(excused: excused)
        checkIns.changeDays(.real) { _ in log }
        try answers(checkIns)
        let model = ProgressModel(source: source(fixture, checkIns))
        model.loadNow()
        return model
    }

    private static func count(_ model: ProgressModel) throws -> Int {
        guard case .weeks(let weeks) = model.weeks else {
            Issue.record("no weeks: \(model.weeks)")
            return -1
        }
        return weeks.current
    }

    private static func weeks(
        current: Int, total: Int, inProgress: Bool = true, waiting: Bool = false
    ) throws -> WeeksOnPlanState {
        let json = """
            {"asOf":"2026-11-01","current":\(current),"total":\(total),"inProgress":\(inProgress),\
            "waiting":\(waiting),"weeks":[]}
            """
        return WeeksOnPlanState(try JSONDecoder().decode(WeeksOnPlan.self, from: Data(json.utf8)))
    }

    private static func text(_ state: WeeksOnPlanState) throws -> MetricTileText {
        WeeksOnPlanText.text(state, formatter: try FitnessFixture.syncedModel().formatter)
    }

    // MARK: - What counts

    @Test("Weeks with rest days count, and so does one with a single session left out; two left out do not")
    func whatCounts() throws {
        #expect(try Self.count(Self.model(Self.season())) == 4)
        #expect(try Self.count(Self.model(Self.season(missed: [Self.leftOut[0]]))) == 4)
        #expect(try Self.count(Self.model(Self.season(missed: Self.leftOut))) == 0)
    }

    @Test("An eased day, a fever, a stop and pain never break the weeks in a row")
    func holdsBreakNothing() throws {
        let fixture = try Self.season(missed: Self.leftOut)
        #expect(try Self.count(Self.model(fixture, excused: Self.leftOut)) == 4)
        for symptom in [CheckInSymptom.systemic, .cardiac] {
            // Today was not opened since, so only the answer itself tells of the days.
            let model = try Self.model(fixture) { try $0.answer(symptom, .real, clock: Self.tuesday) }
            #expect(try Self.count(model) == 4, "\(symptom)")
        }
        let pain = PainReport(area: .knee, severity: .severe, changesStride: false)
        let model = try Self.model(fixture) { try $0.answer(pain, in: fixture.store, clock: Self.monday) }
        #expect(try Self.count(model) == 4)
    }

    @Test("More runs than the plan asks for change nothing, and make up for nothing")
    func moreIsNotBetter() throws {
        for missed in [[], Self.leftOut] {
            let fixture = try Self.season(missed: missed)
            let before = try Self.model(fixture).weeks
            try fixture.store.write { db in
                for var run in try ActivityRecord.fetchAll(db) {
                    run.id += 1_000_000_000
                    try run.insert(db)
                }
            }
            #expect(try Self.model(fixture).weeks == before)
        }
    }

    @Test("The demo counts its weeks without a sync")
    func demo() throws {
        let store = try StrideStore.inMemory(.demo)
        try DemoMode.load(into: store, today: FitnessFixture.today, fallbackZone: .gmt)
        let plan = try TrainingPlan(json: SyncGolden.planJSON())
        try store.savePlan(id: plan.id, json: plan.json, keepingPrevious: false)
        let model = ProgressModel(source: FitnessFixture.source(store))
        model.loadNow()
        #expect(model.weeks.hasWeeks)
    }

    // MARK: - What it says

    @Test("The words are Android's: a number, what is under way and every week so far")
    func words() throws {
        let some = try Self.text(Self.weeks(current: 3, total: 7))
        #expect(some.spoken == "Weeks on plan, 3 weeks, This week is in progress, 7 weeks on plan in all")
        #expect(some.value == MetricValueText(text: "3", unit: "weeks", spoken: "3 weeks"))
        let one = try Self.text(Self.weeks(current: 1, total: 1, inProgress: false))
        #expect(one.spoken == "Weeks on plan, 1 week")
        let waiting = try Self.text(Self.weeks(current: 2, total: 2, waiting: true))
        #expect(waiting.status == "Last week counts after the next sync")
        let first = try Self.text(Self.weeks(current: 0, total: 1))
        #expect(first.spoken == "Weeks on plan, This week, In progress, 1 week on plan in all")
    }

    @Test("There is never a zero, a loss or a reason")
    func calm() throws {
        let states = [
            WeeksOnPlanState.noPlan, .unreadable, .noWeek, try Self.weeks(current: 0, total: 0),
            try Self.weeks(current: 0, total: 9), try Self.weeks(current: 0, total: 9, inProgress: false),
            try Self.weeks(current: 0, total: 9, inProgress: false, waiting: true),
        ]
        for state in states {
            let text = try Self.text(state)
            #expect(text.value?.text != "0")
            #expect(!text.spoken.contains(#/(?i)\b(0|lost|missed|broke\w*|streak|ill\w*|pain|fever|rest\w*|held)\b/#))
        }
    }

    @Test("Without a plan the tile and its page say so")
    func withoutAPlan() throws {
        let model = ProgressModel(source: FitnessFixture.source(try StrideStore.inMemory(.real)))
        model.loadNow()
        #expect(model.weeks == .noPlan)
        let tile = model.tileText(try #require(model.tile(.streak)))
        #expect(tile.name == "Weeks on plan" && tile.value == nil)
        #expect(tile.empty == "There is no plan to count weeks for.")
        #expect(model.page(.streak)?.headline == tile)
    }

    @Test("A plan that cannot be read is not called no plan")
    func unreadablePlan() throws {
        let store = try StrideStore.inMemory(.real)
        try store.savePlan(id: "broken", json: "{", keepingPrevious: false)
        let model = ProgressModel(source: FitnessFixture.source(store))
        model.loadNow()
        #expect(model.weeks == .unreadable)
    }

    @Test("The streak's tile and page are the weeks on plan, and the weekly distance does not say them twice")
    func onProgress() throws {
        let model = try Self.model(Self.season())
        let tile = model.tileText(try #require(model.tile(.streak)))
        #expect(tile.name == "Weeks on plan" && tile.value?.text == "4")
        #expect(model.line(.streak) == nil && model.name(.streak) == tile.name)
        #expect(model.page(.streak)?.headline == tile)
        let volume = try #require(model.page(.weeklyVolume))
        #expect(volume.detail.related.contains(.streak) && !volume.related.contains { $0.id == .streak })
        #expect(volume.cards?.calendar != nil)
        #expect(model.name(.form) == ProgressText.name(.form))
    }

    // MARK: - Privacy

    @Test("What the coach is sent about the streak is the same with days held, and says nothing of them")
    func coach() async throws {
        let fixture = try Self.season(missed: Self.leftOut)
        let directory = FileManager.default.temporaryDirectory.appending(component: "weeks-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: directory) }
        let holder = try StoreHolder(mode: .real, directory: directory)
        func sent(excused: [String]) async throws -> String {
            let checkIns = CheckInStore()
            let log = Self.dayLog(excused: excused)
            checkIns.changeDays(.real) { _ in log }
            let source = StoreCoachFactsSource(
                holder: holder, clock: fixture.clock, progress: Self.source(fixture, checkIns))
            return try #require(try await source.facts(for: CoachMetric(id: .streak))).json
        }
        let plain = try await sent(excused: [])
        #expect(try await sent(excused: Self.leftOut) == plain)
        #expect(!plain.contains(#/(?i)\bplan/#))
    }
}
