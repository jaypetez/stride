import Foundation

/// The Plan tab's pages (IOS-124), as Android's: everything here is for the app's own screen, never for a file, a widget or
/// a request, as it says what a check-in holds.

/// What the card above the plan's weeks is about.
public enum PlanHeroSubject: String, Codable, Sendable, CaseIterable {
    /// The plan's last day has passed.
    case over
    /// Its race was run.
    case raceRun = "race_run"
    /// A check-in holds its race, which is still to come.
    case heldRace = "held_race"
    case raceDay = "race_day"
    /// What this part of the plan is for.
    case phase
}

/// What a check-in, or another rule for today, left of a planned session. It never says why.
public struct HeldChange: Codable, Sendable, Equatable {
    public enum Kind: String, Codable, Sendable, CaseIterable {
        case race
        case rest
        /// The same easy run, cut to ``HeldChange/maxMin`` minutes.
        case shorter
        case easy
    }

    public let kind: Kind
    /// "Threshold run".
    public let planned: String
    /// Only for ``Kind/shorter``: the planned minutes and the most there are now.
    public let cutFrom: Int?
    public let maxMin: Int?
}

/// The card above the weeks: how far off the race is and what this part of the plan is for.
public struct PlanHero: Codable, Sendable, Equatable {
    public let subject: PlanHeroSubject
    /// Nothing to go for: a held race, or a plan that is over on a day that rests.
    public let calm: Bool
    /// A check-in rests today: a plan that is over gives no advice to run.
    public let rests: Bool
    /// Days to the race; nil without one and once it is over.
    public let daysToGo: Int?
    /// The open week, "Week 3 of 12".
    public let weekTitle: String
    /// Weeks left of the plan with this one, for a plan without a race.
    public let weeksLeft: Int
    /// The phase's wire name and its plain words, as ``PlanWeekModel``.
    public let phase: String
    public let phaseName: String
    /// The plan's first day while it has not started.
    public let startsOn: String?
    /// What the plan says on a race a check-in holds.
    public let heldRace: String?
}

/// One week as the page shows it.
public struct PlanPageWeek: Codable, Sendable, Equatable {
    public let week: PlanWeekModel
    /// What a check-in changed, by session key.
    public let held: [String: HeldChange]
    /// The hold's card belongs above this week.
    public let showsHold: Bool
    /// The week against the training limits; nil for a week a check-in made smaller.
    public let caps: PlanCapsView?
}

/// The This week view: every week of the plan as the check-in leaves it, and the one to open.
public struct PlanPage: Codable, Sendable, Equatable {
    public let weeks: [PlanPageWeek]
    public let openWeek: Int
    public let hero: PlanHero
    /// The race's own name, when the goal has one.
    public let raceName: String?
    public let changes: PlanChanges
}

/// What changed the plan. The reasons are in the app's own words, with their dates as YYYY-MM-DD for the app to write.
public struct PlanChanges: Codable, Sendable, Equatable {
    /// The change behind the current revision while it is worth showing first; nil once it is ``history``.
    public let news: PlanChange?
    /// The changes that are not ``news`` any more, newest first.
    public let history: [PlanChange]
    /// What waits for a later day.
    public let pending: [String]
    /// The last change may still be undone, when a revision before it is kept.
    public let mayUndo: Bool
    /// Days ahead whose run the runner moved: a rebuild puts these back where the plan wants them.
    public let movedDays: [String]
    /// The keys of the changes that worked the days ahead out again.
    public let rebuilt: [String]
}
