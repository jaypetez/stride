import SwiftUI

/// Accessibility identifiers shared with the UI tests.
enum OnboardingID {
    static let getStarted = "onboarding.getStarted"
}

/// Onboarding, on its own flow before the five destinations (no tab bar or sidebar), as on
/// Android. A placeholder: IOS-040 builds the real steps (profile, PAR-Q, disclaimer) in
/// `Features/Onboarding` and keeps this entry point and its `onFinish` hand-over.
struct OnboardingFlow: View {
    let onFinish: () -> Void

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: Spacing.step6) {
                    Text("Welcome to Stride")
                        .font(StrideFont.display(TypeScale.xxxxLarge))
                        .foregroundStyle(BrandColors.text.color)
                        .accessibilityAddTraits(.isHeader)
                    Text("Your running coach, on iPhone and iPad.")
                        .font(StrideFont.body(TypeScale.large))
                        .foregroundStyle(BrandColors.textMuted.color)
                    Button("Get started", action: onFinish)
                        .buttonStyle(.stridePrimary)
                        .accessibilityIdentifier(OnboardingID.getStarted)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(Spacing.step6)
            }
            .background(BrandColors.background.color.ignoresSafeArea())
            .accessibilityElement(children: .contain)
            .accessibilityIdentifier(Route.onboarding.screenID)
        }
    }
}

#Preview {
    OnboardingFlow {}
}
