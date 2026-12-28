import SwiftUI

/// "Adjust": the ways to change today, each on the page that does it. A choice whose page the app has not got yet is
/// left out; until it has them, the Plan tab marks, skips and re-plans.
struct TodayAdjustSheet: View {
    enum Choice: Hashable {
        case page(Route)
        case checkIn
        case plan
    }

    /// The session's page; nil for a day without one, and until the app has that page.
    let session: Route?
    let onChoose: (Choice) -> Void
    let onClose: () -> Void

    var body: some View {
        NavigationStack {
            FloodlitPage {
                RowGroup {
                    if let session {
                        LinkRow(
                            TodayText.adjustSession, subtitle: TodayText.adjustSessionHint,
                            icon: .brand(.personSimpleRun)
                        ) { onChoose(.page(session)) }
                        .accessibilityIdentifier(TodayID.adjustSession)
                    }
                    LinkRow(TodayText.adjustCheckIn, subtitle: TodayText.checkInHint, icon: .brand(.thermometer)) {
                        onChoose(.checkIn)
                    }
                    .accessibilityIdentifier(TodayID.adjustCheckIn)
                    if let edit = BuiltPage.planEdit {
                        LinkRow(TodayText.adjustPlan, subtitle: TodayText.adjustPlanHint, icon: .brand(.calendar)) {
                            onChoose(.page(edit))
                        }
                        .accessibilityIdentifier(TodayID.adjustPlan)
                    } else {
                        LinkRow(
                            TodayText.adjustOpenPlan, subtitle: TodayText.adjustOpenPlanHint, icon: .brand(.calendar)
                        ) { onChoose(.plan) }
                        .accessibilityIdentifier(TodayID.adjustPlan)
                    }
                }
            }
            .accessibilityIdentifier(TodayID.adjustSheet)
            .navigationTitle(TodayText.adjustTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(TodayText.close, action: onClose)
                        .accessibilityIdentifier(TodayID.adjustClose)
                }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationDragIndicator(.visible)
    }
}
