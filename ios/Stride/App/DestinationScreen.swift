import SwiftUI

/// The screen for a route: the built screens, and a placeholder for each screen its own issue has not built yet.
/// Each screen's issue adds its case here.
struct DestinationScreen: View {
    let route: Route

    var body: some View {
        switch route {
        case .today:
            // Until Today is built (IOS-041), the Garmin key-expiry banner (IOS-033) sits above its placeholder.
            PlaceholderScreen(route: route)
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
        case .coach(let activityId):
            CoachScreen(activityId: activityId)
        case .races:
            RacesScreen()
        case .methods(let anchor):
            MethodsScreen(anchor: anchor)
        case .connectGarmin:
            GarminConnectRoute()
        case .fitness:
            FitnessRoute()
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
