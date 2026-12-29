import Foundation
import StrideEngine
import SwiftUI
import Testing

@testable import Stride

/// Plan → Season (IOS-125; Android `PlanScreenTest`): the weeks a check-in leaves, a tap that opens a week, a stop, and the
/// list of what was changed to keep the plan safe.
@MainActor
@Suite("Plan season", .serialized, .appCheckInsStayEmpty)
struct PlanSeasonTests {
    @Test("Every week of the season is in one part and opens in This week")
    func opensAWeek() async throws {
        let model = PlanModel(context: PlanFixture.context(try PlanFixture.storeWithPlan(), at: PlanFixture.midPlan))
        await model.load()
        let saved = try #require(model.snapshot?.saved)
        let season = try #require(saved.season)
        let page = try #require(saved.page)
        #expect(season.parts.flatMap(\.weekNumbers) == page.weeks.map(\.week.weekNumber))
        #expect(season.bars.map(\.weekNumber) == page.weeks.map(\.week.weekNumber))
        #expect(season.bars.filter { $0.kind == .race }.map(\.weekNumber) == [season.race?.weekNumber])

        model.segment = .season
        let last = try #require(season.parts.last?.weekNumbers.last)
        model.openWeek(last, of: saved)
        #expect(model.segment == .week && model.shownWeek(of: saved) == last)
    }

    @Test("The bars and the weeks are what a fever leaves, and a stop leaves none")
    func checkIns() async throws {
        let fixture = try TodayFixture.demoAfterSync()
        defer { fixture.cleanUp() }
        let checkIns = CheckInStore()
        let model = PlanModel(context: SessionFixture.context(fixture, checkIns))
        await model.load()
        let normal = try #require(model.snapshot?.saved?.season)

        await model.runCheckIn(.systemic)
        let held = try #require(model.snapshot?.saved?.season)
        let pairs = zip(normal.bars, held.bars)
        #expect(pairs.contains { $1.plannedKm < $0.plannedKm })
        #expect(pairs.allSatisfy { $1.plannedKm <= $0.plannedKm })

        await model.runCheckIn(.cardiac)
        #expect(model.snapshot?.isStopped == true && model.snapshot?.saved?.season == nil)
        // The next day and a restart change nothing.
        let later = PlanModel(context: SessionFixture.context(fixture, checkIns, days: 1))
        await later.load()
        #expect(later.snapshot?.isStopped == true && later.snapshot?.saved?.season == nil)
    }

    @Test("A new plan says that nothing had to change, or what did; an older one says neither")
    func safety() async throws {
        let store = try PlanFixture.storeWithPlan()
        let context = PlanFixture.context(store)
        let season = try #require(try PlanLoader.load(context: context).saved?.season)
        #expect(season.nothingChanged == season.safety.isEmpty)

        let record = try #require(try store.savedPlan())
        try store.savePlan(id: record.planId, json: record.planJson, state: nil, keepingPrevious: false)
        let older = try #require(try PlanLoader.load(context: context).saved?.season)
        #expect(!older.nothingChanged && older.safety.isEmpty)
    }

    @Test("Every reason has its words, and a line says where, what it was and why")
    func words() throws {
        let lines = try Self.lines()
        #expect(lines.count == 2)
        let run = try #require(lines.first { $0.date != nil })
        #expect(PlanSeasonText.safetyPlace(run).hasSuffix("week \(run.weekNumber)"))
        #expect(PlanSeasonText.safetyReasons(run).contains("longest run in the 30 days"))
        #expect(PlanSeasonText.safetyReasons(run).hasSuffix("Some of that distance went to other runs that week."))
        let week = try #require(lines.first { $0.date == nil })
        #expect(PlanSeasonText.safetyPlace(week) == "All of week \(week.weekNumber)")
        #expect(PlanSeasonText.safetyReasons(week) == "That week was too much more than you are used to.")

        for reason in SafetyReason.allCases {
            let json = #"{"weekNumber":1,"date":"2027-01-10","reasons":["\#(reason.rawValue)"],"moved":false}"#
            let line = try JSONDecoder().decode(SafetyLine.self, from: Data(json.utf8))
            #expect(PlanSeasonText.safetyReasons(line).hasSuffix("."))
        }
    }

    /// The safety list of today-day.json, which Android's sheet shows the same way.
    static func lines() throws -> [SafetyLine] {
        try SessionFixture.output("a plan that was changed to keep it safe", "planSeason", as: PlanSeason.self).safety
    }
}
