import SwiftUI

/// The coach's settings in You: whether the coach is on, whether the user allowed sending facts to Anthropic (App
/// Review 5.1.2(i)), and "Withdraw permission". Withdrawing here also stops the coach screen (``CoachScreen``).
struct CoachSettingsSection: View {
    @AppStorage(CoachPreferences.Key.enabled) private var enabled = false
    @AppStorage(CoachPreferences.Key.aiConsent) private var consent = false

    var body: some View {
        StrideCard(
            title: String(localized: "AI coach"),
            subtitle: enabled
                ? String(localized: "On. Uses your own Anthropic API key.")
                : String(localized: "Off. Turn it on from the coach on Today.")
        ) {
            Text(
                consent
                    ? String(localized: "You allowed Stride to send your computed training facts to Anthropic.")
                    : String(localized: "Stride sends nothing to Anthropic. The coach asks before it sends anything.")
            )
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle(BrandColors.text.color)
            .fixedSize(horizontal: false, vertical: true)
            .accessibilityIdentifier("you.coachConsent")
            if consent {
                Button(String(localized: "Withdraw permission")) {
                    consent = false
                }
                .buttonStyle(.strideOutlined)
                .accessibilityIdentifier("you.coachWithdraw")
            }
        }
    }
}
