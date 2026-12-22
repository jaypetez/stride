import Foundation

/// Every screen the app can navigate to, as a value (IOS-023).
///
/// It mirrors Android's route keys (`android/core/navigation/.../StrideRoutes.kt`) case for
/// case, plus `planDay`, the one route iOS adds for the `stride://plan/day/<date>` deep link.
/// Routes are `Codable` so a window's navigation path survives relaunch (scene restoration)
/// and deep links and restoration share one path type. The encoded shape is stored on the
/// device: rename a case or a label only with a migration.
enum Route: Codable, Hashable, Sendable {
    // Top-level destinations: the root of each tab or sidebar entry.
    case today
    /// The Runs tab's root until NAV-032, now Progress's Runs view. Kept so a saved state decodes.
    case activities
    /// The Fitness tab's root until NAV-032, now Progress's Overview. Kept so a saved state decodes.
    case fitness
    case plan
    case settings
    /// Progress (NAV-032): the Overview / Runs / Records switch over the metric hub, the runs and the records.
    case progress

    // Detail and flow destinations.
    case activityDetail(activityId: Int64)
    case connectGarmin
    case onboarding
    /// The coach, about a run (`activityId`) or a Progress metric's page (NAV-033: `metric` is the engine's metric id,
    /// `range` the page's range, both as text like ``metric(id:)``). Nil values are left out of the stored shape, so
    /// `{"coach":{}}` saved before NAV-033 still decodes.
    case coach(activityId: Int64? = nil, metric: String? = nil, range: String? = nil)
    case licences
    /// Races & records (RACE-016): pushed from Runs until NAV-032, now Progress's Records view. Kept so a saved state
    /// decodes.
    case races
    /// Plan → "Why this pace?": the methods page, opened at an anchor (`paces`, `vdot`, `caps`, `season`).
    case methods(anchor: String?)
    /// You → Edit profile (MVP-021).
    case profileEdit
    /// Plan → one day of the plan. `date` is the engine's day key (`yyyy-MM-dd`), passed through unchanged. Not
    /// opened yet: it has no screen, so the day link opens the plan (#928). Kept so saved navigation still decodes.
    case planDay(date: String)
    /// Progress → one metric's page (NAV-031). `id` is the engine's metric id (`form`, `loadRatio`...),
    /// stored as text so an id a later engine drops still decodes (the page then says so).
    case metric(id: String)
}

extension Route {
    /// Whether this is ``planDay(date:)``.
    var isPlanDay: Bool {
        guard case .planDay = self else { return false }
        return true
    }
}

extension Route {
    /// The screen title, also its VoiceOver label. Placeholder screens show it until each
    /// screen's own issue builds it.
    var title: String {
        switch self {
        case .today: "Today"
        case .activities: "Runs"
        case .fitness: "Fitness"
        case .plan: "Plan"
        case .settings: "You"
        case .progress: "Progress"
        case .activityDetail: "Run"
        case .connectGarmin: "Connect Garmin"
        case .onboarding: "Welcome"
        case .coach: "Coach"
        case .licences: "Licences"
        case .races: "Races & records"
        case .methods: "Methods"
        case .profileEdit: "Edit profile"
        case .planDay: "Plan day"
        case .metric: "Metric"
        }
    }

    /// A stable accessibility identifier for UI tests: `screen.<name>`.
    var screenID: String {
        let name: String
        switch self {
        case .today: name = "today"
        case .activities: name = "runs"
        case .fitness: name = "fitness"
        case .plan: name = "plan"
        case .settings: name = "you"
        case .progress: name = "progress"
        case .activityDetail: name = "run"
        case .connectGarmin: name = "connectGarmin"
        case .onboarding: name = "onboarding"
        case .coach: name = "coach"
        case .licences: name = "licences"
        case .races: name = "races"
        case .methods: name = "methods"
        case .profileEdit: name = "profileEdit"
        case .planDay: name = "planDay"
        case .metric: name = "metric"
        }
        return "screen.\(name)"
    }
}
