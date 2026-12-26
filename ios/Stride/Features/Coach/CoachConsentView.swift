import StrideEngine
import SwiftUI

/// The permission App Review 5.1.2(i) asks for before personal data goes to a third-party AI: shown before the
/// coach's first request, and again when the list grew (#1175). It names Anthropic, every kind of value any request
/// can send (``CoachText/sentKinds``) and what this one sends (the same lines as the request's FACTS), links
/// the privacy policies, and asks "Allow" or "Not now". Nothing is sent until the user allows it.
struct CoachConsentView: View {
    let lines: [CoachFactLine]
    var asksAgain = false
    let onAllow: @MainActor () -> Void
    let onDecline: @MainActor () -> Void

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: Spacing.step5) {
                    Text("Send your training facts to Anthropic?")
                        .font(StrideFont.display(TypeScale.xxLarge))
                        .foregroundStyle(BrandColors.text.color)
                        .accessibilityAddTraits(.isHeader)
                    paragraph(
                        String(
                            localized: """
                                The AI coach is run by Anthropic, a third-party AI company. To answer, Stride sends \
                                the facts below to Anthropic with your own API key. Nothing is sent until you allow it.
                                """))
                    if asksAgain {
                        paragraph(CoachText.asksAgain)
                    }
                    StrideCard(
                        title: String(localized: "What the coach can send"),
                        subtitle: String(localized: "Each question sends only what it needs.")
                    ) {
                        VStack(alignment: .leading, spacing: Spacing.step2) {
                            ForEach(CoachText.sentKinds, id: \.self) { paragraph("• \($0)") }
                        }
                    }
                    StrideCard(
                        title: String(localized: "What Stride sends"),
                        subtitle: String(localized: "For this question")
                    ) {
                        CoachFactRows(lines: lines)
                    }
                    paragraph(
                        String(
                            localized: """
                                Stride never sends GPS, streams, laps, FIT files, your name, raw Garmin data or what \
                                you answered to "How do you feel?". \
                                Anthropic handles what it receives under its privacy policy. You can withdraw this \
                                permission at any time in You or on the coach screen.
                                """))
                    link(String(localized: "Stride's privacy policy"), to: CoachText.privacyPolicyURL)
                    link(String(localized: "Anthropic's privacy policy"), to: CoachText.anthropicPrivacyURL)
                    Button(action: onAllow) {
                        Text("Allow").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.stridePrimary)
                    .accessibilityIdentifier("coach.consent.allow")
                    Button(action: onDecline) {
                        Text("Not now").frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.strideOutlined)
                    .accessibilityIdentifier("coach.consent.notNow")
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(Spacing.step5)
            }
            .background(BrandColors.background.color.ignoresSafeArea())
            .navigationTitle(String(localized: "AI coach"))
            .navigationBarTitleDisplayMode(.inline)
        }
        .accessibilityIdentifier("screen.coachConsent")
        // The choice is the user's to make: swiping the sheet away is "Not now", never "Allow".
        .interactiveDismissDisabled()
    }

    private func paragraph(_ text: String) -> some View {
        Text(text)
            .font(StrideFont.body(TypeScale.medium))
            .foregroundStyle(BrandColors.text.color)
            .fixedSize(horizontal: false, vertical: true)
    }

    private func link(_ title: String, to url: URL) -> some View {
        Link(destination: url) {
            Text(title)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle(BrandColors.accentText.color)
                .underline()
                .frame(minHeight: Spacing.step10, alignment: .leading)
        }
    }
}
