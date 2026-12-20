import SwiftUI

/// The screen for a route: the built screens, and a placeholder for each screen its own issue has not built yet.
/// Each screen's issue adds its case here.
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
        case .coach(let activityId, let metric, let range):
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
        case .settings:
            YouScreen()
        case .profileEdit:
            YouProfileEditScreen()
        case .licences:
            YouLicencesScreen()
        default:
            PlaceholderScreen(route: route)
        }
    }
}
