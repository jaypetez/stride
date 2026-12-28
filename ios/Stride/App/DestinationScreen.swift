import SwiftUI

/// The screen for a route. Each screen's issue adds its case here and takes the route's line out of `Route.hasScreen`.
struct DestinationScreen: View {
    let route: Route

    var body: some View {
        switch route {
        case .today:
            // The Garmin key-expiry banner (IOS-033) sits above Today.
            TodayRoute()
                .safeAreaInset(edge: .top, spacing: 0) {
                    GarminKeyExpiryCheck()
                        .padding(.horizontal, Spacing.step5)
                }
        case .activities:
            RunsScreen()
        case .activityDetail(let activityId):
            RunDetailScreen(activityId: activityId)
        case .plan:
            PlanScreen()
        case .session(let date, let index):
            SessionRoute(date: date, index: index)
        case .race:
            RaceRoute()
        case .planEdit:
            PlanEditRoute()
        case .readiness:
            ReadinessRoute()
        case .coach(let activityId, let metric, let range, _, _):
            CoachScreen(activityId: activityId, metric: CoachMetric(id: metric, range: range))
        case .races:
            RacesScreen()
        case .methods(let anchor):
            MethodsScreen(anchor: anchor)
        case .connectGarmin:
            GarminConnectRoute()
        case .progress:
            ProgressRoute()
        case .fitness:
            // The Fitness tab's root before NAV-032; a restored state maps it to Progress, so this only shows if a
            // stray one is pushed.
            FitnessRoute()
        case .metric(let id):
            MetricDetailRoute(id: id)
        case .week(let weekStart):
            WeekReviewRoute(weekStart: weekStart)
        case .settings:
            YouScreen()
        case .profileEdit:
            YouProfileEditScreen()
        case .licences:
            YouLicencesScreen()
        case .raceDay:
            RaceWeekRoute()
        case .racePacing:
            PacingRoute()
        case .goal:
            YouGoalScreen()
        case .connections, .connectHealth, .appearance, .notifications, .dataPrivacy, .about:
            YouPageScreen(route: route)
        case .onboarding, .planDay, .fuel, .strength, .shoes:
            // Never shown: `AppNavigation` lets no route without a screen onto a stack.
            PlaceholderScreen(route: route)
        }
    }
}
