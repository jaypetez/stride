import SwiftUI

/// A stand-in for a screen that its own issue has not built yet (IOS-041 onwards). It shows the
/// screen's title and what it was opened with, so navigation, deep links and restoration can be
/// seen and tested before the real screens exist. It shows no engine data.
struct PlaceholderScreen: View {
    let route: Route

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.step5) {
                if let icon {
                    icon.image
                        .resizable()
                        .scaledToFit()
                        .frame(width: Spacing.step10, height: Spacing.step10)
                        .foregroundStyle(BrandColors.accentText.color)
                        .accessibilityHidden(true)
                }
                Text(route.title)
                    .font(StrideFont.display(TypeScale.xxxLarge))
                    .foregroundStyle(BrandColors.text.color)
                    .accessibilityAddTraits(.isHeader)
                if let detail {
                    Text(detail)
                        .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                        .foregroundStyle(BrandColors.text.color)
                }
                Text("This screen is on its way to iPhone and iPad.")
                    .font(StrideFont.body(TypeScale.medium))
                    .foregroundStyle(BrandColors.textMuted.color)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(Spacing.step5)
        }
        .background(BrandColors.background.color.ignoresSafeArea())
        .navigationTitle(route.title)
        .navigationBarTitleDisplayMode(.inline)
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(route.screenID)
    }

    /// The destination's icon on a top-level screen.
    private var icon: StrideIcon? {
        TopLevelDestination.allCases.first { $0.route == route }?.icon
    }

    /// What a detail screen was opened with, passed through as text.
    private var detail: String? {
        switch route {
        case .activityDetail(let activityId): "Activity \(activityId)"
        case .coach(let activityId?): "About activity \(activityId)"
        case .methods(let anchor?): "Section: \(anchor)"
        case .planDay(let date): date
        default: nil
        }
    }
}

#Preview {
    NavigationStack {
        PlaceholderScreen(route: .planDay(date: "2026-12-14"))
    }
}
