import SwiftUI

/// The screen for a route: the built screens, and a placeholder for each screen its own issue has not built yet.
/// Each screen's issue adds its case here.
struct DestinationScreen: View {
    let route: Route

    var body: some View {
        switch route {
        case .activities:
            RunsScreen()
        case .activityDetail(let activityId):
            RunDetailScreen(activityId: activityId)
        case .plan:
            PlanScreen()
        default:
            PlaceholderScreen(route: route)
        }
    }
}
