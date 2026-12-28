import StrideEngine
import SwiftUI
import Testing

@testable import Stride

/// iPad's regular-width layouts (IOS-060): when Runs and Plan split into two panes and how many columns Fitness
/// takes, the keyboard shortcuts, and the day the Plan split opens on.
@MainActor
@Suite("Wide layouts")
struct WideLayoutTests {
    @Test("Compact width never splits; regular width splits once both panes fit")
    func splits() {
        #expect(!WideLayout.splits(.compact, width: 1_366))
        #expect(!WideLayout.splits(nil, width: 1_366))
        #expect(!WideLayout.splits(.regular, width: 600))
        #expect(WideLayout.splits(.regular, width: 678))
        #expect(WideLayout.splits(.regular, width: 1_366))
    }

    @Test("Fitness takes one column on compact width, two or three on regular width")
    func columns() {
        #expect(WideLayout.columns(.compact, width: 1_366) == 1)
        #expect(WideLayout.columns(.regular, width: 507) == 1)
        #expect(WideLayout.columns(.regular, width: 683) == 2)
        #expect(WideLayout.columns(.regular, width: 1_366) == 3)
    }

    @Test("Stat tiles take three columns only where the widest tile fits its cell")
    func statTileColumns() {
        func columns(_ width: CGFloat) -> Int {
            StatTileGrid.columns(widest: 110, width: width, maxColumns: 3, spacing: 8)
        }
        #expect(columns(358) == 3)
        #expect(columns(326) == 2)
        #expect(columns(200) == 1)
        #expect(columns(50) == 1)
        #expect(StatTileGrid.columns(widest: 110, width: 1_000, maxColumns: 1, spacing: 8) == 1)
    }

    @Test("⌘1 to ⌘4 open the destinations in the sidebar's order")
    func shortcuts() {
        let keys = TopLevelDestination.allCases.map(\.shortcutKey)
        #expect(keys == ["1", "2", "3", "4"])
    }

    @Test("The Plan split opens on today in the plan")
    func opensOnToday() throws {
        let context = PlanFixture.context(try PlanFixture.storeWithPlan(), at: PlanFixture.midPlan)
        let saved = try #require(try PlanLoader.load(context: context).saved)
        let plan = saved.view
        let page = try #require(saved.page)
        let key = try #require(PlanDayKey.opening(in: plan, week: page.openWeek))
        let week = try #require(plan.weeks.first { $0.weekNumber == key.week })
        #expect(week.isCurrent)
        #expect(week.days.first { $0.day == key.day }?.isToday == true)
    }

    @Test("Before the plan starts, the Plan split opens on its first day")
    func opensOnTheFirstDay() throws {
        let context = PlanFixture.context(try PlanFixture.storeWithPlan())
        let saved = try #require(try PlanLoader.load(context: context).saved)
        let plan = saved.view
        let page = try #require(saved.page)
        let first = try #require(plan.weeks.first)
        let firstDay = try #require(first.days.first)
        let key = try #require(PlanDayKey.opening(in: plan, week: page.openWeek))
        #expect(key == PlanDayKey(week: first.weekNumber, day: firstDay.day))
    }
}
