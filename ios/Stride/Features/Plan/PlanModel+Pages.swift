import Foundation
import StrideEngine

/// The plan's three pages (Android `PlanSegment`).
enum PlanSegment: String, CaseIterable, Sendable {
    case week
    case season
    case paces

    var label: String {
        switch self {
        case .week: PlanPageText.thisWeek
        case .season: PlanPageText.season
        case .paces: PlanPageText.paces
        }
    }
}

/// A week picked by hand, and what it was picked in.
struct PlanWeekPick: Equatable, Sendable {
    let planId: String
    let openWeek: Int
    let week: Int
}

extension SavedPlan {
    /// The first and the last week of the plan's page.
    var weekRange: ClosedRange<Int> {
        let numbers = page?.weeks.map(\.week.weekNumber) ?? []
        return (numbers.min() ?? 1)...(numbers.max() ?? 1)
    }
}

extension PlanModel {
    /// The number of the week on show: the one picked, else the one that matters today.
    func shownWeek(of saved: SavedPlan) -> Int {
        guard let page = saved.page else { return 1 }
        if let pick = pickedWeek, pick.planId == saved.planId, pick.openWeek == page.openWeek,
            saved.weekRange.contains(pick.week)
        {
            return pick.week
        }
        return page.openWeek
    }

    /// Shows `week`, when the plan has it.
    func showWeek(_ week: Int, of saved: SavedPlan) {
        guard let page = saved.page, saved.weekRange.contains(week) else { return }
        pickedWeek = PlanWeekPick(planId: saved.planId, openWeek: page.openWeek, week: week)
    }

    /// Opens `week` in This week, from the season or the agenda.
    func openWeek(_ week: Int, of saved: SavedPlan) {
        showWeek(week, of: saved)
        segment = .week
    }

    /// Brings back the plan that was deleted last.
    func restore() async {
        guard !replanning else { return }
        replanning = true
        let context = context
        let restored = await Task.detached { (try? PlanLoader.restore(context: context)) == true }.value
        replanning = false
        if restored {
            clearMessages()
            planChanged()
        }
        adaptMessage = restored ? PlanPageText.restored : PlanPageText.restoreFailed
        await load()
        if let message = adaptMessage { announce(message) }
    }
}
