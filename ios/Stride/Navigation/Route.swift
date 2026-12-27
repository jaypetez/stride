import Foundation

/// Every screen the app can navigate to, as a value (IOS-023).
///
/// It mirrors Android's route keys (`android/core/navigation/.../StrideRoutes.kt`); the few that differ are
/// listed with the reason in `RouteParityTests`. A route is here before its screen is: until then ``hasScreen``
/// is false and nothing can open it.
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
    /// `{"coach":{}}` saved before NAV-033 still decodes. `sessionDate` asks about that day's planned session, and
    /// `plan` about the plan's current week (both IOS-112, not built yet).
    case coach(
        activityId: Int64? = nil, metric: String? = nil, range: String? = nil, sessionDate: String? = nil,
        plan: Bool? = nil)
    case licences
    /// Races & records (RACE-016): pushed from Runs until NAV-032, now Progress's Records view. Kept so a saved state
    /// decodes.
    case races
    /// Plan → "Why this pace?": the methods page, opened at an anchor (`paces`, `vdot`, `caps`, `season`).
    case methods(anchor: String?)
    /// You → Edit profile (MVP-021).
    case profileEdit
    /// The day page the first version saved for a `plan/day` link; ``session(date:index:)`` took its place. It never
    /// got a screen (#928). Kept so saved navigation still decodes.
    case planDay(date: String)
    /// Progress → one metric's page (NAV-031). `id` is the engine's metric id (`form`, `loadRatio`...),
    /// stored as text so an id a later engine drops still decodes (the page then says so). It can also be one of
    /// ``extraMetricPages``.
    case metric(id: String)

    // The redesign's pages (IOS-112), as Android names them.
    /// Plan → one planned session: its day (`yyyy-MM-dd`) and its place in that day.
    case session(date: String, index: Int)
    /// Plan → a week. `weekStart` is its Monday (`yyyy-MM-dd`), nil for the week holding today.
    case week(weekStart: String? = nil)
    /// Plan → the goal race.
    case race
    /// Plan → the goal race → race week and race day.
    case raceDay
    /// Race-day pacing: target, course, weather and splits.
    case racePacing
    /// Plan → change the saved plan.
    case planEdit
    /// Plan → fuelling.
    case fuel
    /// Plan → strength and mobility; one session, or nil for the overview.
    case strength(sessionId: String? = nil)
    /// Today → how today's readiness is made.
    case readiness
    /// You → Shoes.
    case shoes
    /// You → Goal race.
    case goal
    /// You → Units and appearance.
    case appearance
    /// You → Notifications.
    case notifications
    /// You → Connections.
    case connections
    /// You → Connections → Apple Health.
    case connectHealth
    /// You → Data and privacy.
    case dataPrivacy
    /// You → About.
    case about
}

extension Route {
    /// The metric pages that are not metrics of the shared engine's list (Android's `MetricDetailRoute.EXTRA_PAGES`).
    static let extraMetricPages: Set<String> = ["runningLoad", "durability"]

    /// Whether the app has a screen for this route. Without one, a link opens its tab, a saved path drops it and
    /// nothing can push it (`AppNavigation`). The issue that builds a screen takes its line out here and adds the
    /// screen in `DestinationScreen`.
    var hasScreen: Bool {
        switch self {
        case .coach(_, _, _, let sessionDate, let plan): sessionDate == nil && plan != true
        case .metric(let id): !Self.extraMetricPages.contains(id)
        case .session: false
        case .week: false
        case .race: false
        case .raceDay: false
        case .racePacing: false
        case .planEdit: false
        case .fuel: false
        case .strength: false
        case .readiness: false
        case .shoes: false
        case .goal: false
        case .appearance: false
        case .notifications: false
        case .connections: false
        case .connectHealth: false
        case .dataPrivacy: false
        case .about: false
        // Never pushed: onboarding is a flow of its own (`AppRoot`), and a session took the plan day's place.
        case .onboarding: false
        case .planDay: false
        default: true
        }
    }
}

extension [Route] {
    /// The path without the routes that have no screen, so what is left still opens.
    var withScreens: [Route] { filter(\.hasScreen) }
}

extension Route {
    /// The screen title, also its VoiceOver label.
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
        case .session: "Session"
        case .week: "Week"
        case .race: "Race"
        case .raceDay: "Race day"
        case .racePacing: "Race pacing"
        case .planEdit: "Change plan"
        case .fuel: "Fuel"
        case .strength: "Strength"
        case .readiness: "Readiness"
        case .shoes: "Shoes"
        case .goal: "Goal race"
        case .appearance: "Units and appearance"
        case .notifications: "Notifications"
        case .connections: "Connections"
        case .connectHealth: "Apple Health"
        case .dataPrivacy: "Data and privacy"
        case .about: "About"
        }
    }

    /// A stable accessibility identifier for UI tests: `screen.<name>`, or for the redesign's pages the page's tag in
    /// `docs/design/revamp/TESTTAGS.md` where it has one.
    var screenID: String {
        switch self {
        case .today: "screen.today"
        case .activities: "screen.runs"
        case .fitness: "screen.fitness"
        case .plan: "screen.plan"
        case .settings: "screen.you"
        case .progress: "screen.progress"
        case .activityDetail: "screen.run"
        case .connectGarmin: "screen.connectGarmin"
        case .onboarding: "screen.onboarding"
        case .coach: "screen.coach"
        case .licences: "screen.licences"
        case .races: "screen.races"
        case .methods: "screen.methods"
        case .profileEdit: "screen.profileEdit"
        case .planDay: "screen.planDay"
        case .metric: "screen.metric"
        case .session: "session.page"
        case .week: "screen.week"
        case .race: "screen.race"
        case .raceDay: "screen.raceDay"
        case .racePacing: "screen.racePacing"
        case .planEdit: "plan.edit.screen"
        case .fuel: "screen.fuel"
        case .strength: "screen.strength"
        case .readiness: "readiness.page"
        case .shoes: "shoes.page"
        case .goal: "screen.goal"
        case .appearance: "screen.appearance"
        case .notifications: "screen.notifications"
        case .connections: "screen.connections"
        case .connectHealth: "screen.connectHealth"
        case .dataPrivacy: "screen.dataPrivacy"
        case .about: "screen.about"
        }
    }
}
