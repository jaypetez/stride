import SwiftUI

/// Whether the user allowed Stride to send the coach's facts to Anthropic (App Review 5.1.2(i)), and "Withdraw
/// permission", shown in You's AI coach card. Withdrawing here also stops the coach screen (``CoachScreen``).
struct CoachConsentStatus: View {
    @AppStorage(CoachPreferences.Key.aiConsent) private var consent = false

    var body: some View {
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
