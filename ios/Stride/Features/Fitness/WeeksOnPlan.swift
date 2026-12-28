import Foundation
import StrideEngine

/// What Progress says of the weeks on plan (#1114, IOS-129): the engine counts them, and a day that a check-in held or
/// tired readings eased never counts against the runner. They say how many, never which days were held or why.
enum WeeksOnPlanState: Equatable, Sendable {
    case noPlan
    /// The saved plan or its rows cannot be read.
    case unreadable
    /// The plan has not begun, or it is over and no week in a row is left.
    case noWeek
    case weeks(WeeksOnPlan)

    init(_ weeks: WeeksOnPlan?) {
        if let weeks, weeks.current > 0 || weeks.inProgress {
            self = .weeks(weeks)
        } else {
            self = .noWeek
        }
    }

    var hasWeeks: Bool {
        if case .weeks = self { return true }
        return false
    }
}

extension FitnessSource {
    /// The weeks on plan of `input`'s plan. The days the answers in `kept` held count as held too: Today may not have
    /// noted them yet.
    func weeksOnPlan(_ input: PlanDayInput, under kept: KeptCheckIns, _ mode: StoreMode) -> WeeksOnPlanState {
        guard let plan = input.plan else { return .noPlan }
        var log = planDays(mode)
        if mode == .demo {
            // The demo's runs are all there: it never syncs.
            log = engine.planDaysSynced(log, today: clock.today)
        }
        do {
            log = try engine.planDaysHeld(log, kept: kept, today: clock.today)
            return WeeksOnPlanState(try engine.weeksOnPlan(log, plan: plan, request: input.request))
        } catch {
            return .unreadable
        }
    }
}

/// The weeks on plan in words (Android `WeeksOnPlanText`): a number and what is under way, never what was lost.
enum WeeksOnPlanText {
    /// The rule on the Methods page.
    static let methodsAnchor = "weeks-on-plan"

    static var title: String { weeksString("Weeks on plan") }
    static var method: String {
        weeksString(
            """
            Weeks in a row, Monday to Sunday, in which you did what your plan asked. Rest days count, and so do easier \
            days and days held for illness, pain or time off. One session left out in a week is fine. Running more \
            than planned changes nothing.
            """)
    }

    /// The words of the hub's tile and of its page's headline: never a zero.
    static func text(_ state: WeeksOnPlanState, formatter: MetricFormatter) -> MetricTileText {
        switch state {
        case .noPlan: empty(weeksString("There is no plan to count weeks for."))
        case .unreadable: empty(weeksString("Your plan could not be read."))
        case .noWeek: empty(weeksString("Your plan has no week under way."))
        case .weeks(let weeks): text(weeks, formatter: formatter)
        }
    }

    private static func text(_ weeks: WeeksOnPlan, formatter: MetricFormatter) -> MetricTileText {
        let isFirst = weeks.current == 0
        let first = weeksString("This week")
        let status: String? =
            if weeks.waiting {
                weeksString("Last week counts after the next sync")
            } else if isFirst {
                weeksString("In progress")
            } else if weeks.inProgress {
                weeksString("This week is in progress")
            } else {
                nil
            }
        let all = weeks.total > weeks.current ? total(weeks.total) : nil
        return MetricTileText(
            name: title,
            value: isFirst
                ? MetricValueText(text: first, unit: nil, spoken: first)
                : formatter.value(.streak, Double(weeks.current)),
            status: status, change: all.map { (shown: $0, spoken: $0) }, empty: nil)
    }

    /// Every week kept so far, when that is more than the weeks in a row.
    private static func total(_ count: Int) -> String {
        count == 1 ? weeksString("1 week on plan in all") : weeksString("\(count) weeks on plan in all")
    }

    private static func empty(_ reason: String) -> MetricTileText {
        MetricTileText(name: title, value: nil, status: nil, change: nil, empty: reason)
    }
}

/// A string from the `WeeksOnPlan` String Catalog.
private func weeksString(_ value: String.LocalizationValue) -> String {
    String(localized: value, table: "WeeksOnPlan")
}
