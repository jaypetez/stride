import StrideEngine
import SwiftUI

/// Accessibility identifiers shared with the UI tests.
enum OnboardingID {
    static let getStarted = "onboarding.getStarted"
    static let next = "onboarding.continue"
    static let back = "onboarding.back"
    static let name = "onboarding.profile.name"
    static let birthYear = "onboarding.profile.birthYear"
    static let disclaimer = "onboarding.disclaimer"
    static let connectGarmin = "onboarding.connectGarmin"
    static let tryDemo = "onboarding.tryDemo"

    static func parq(_ index: Int, yes: Bool) -> String {
        "onboarding.parq.\(yes ? "yes" : "no").\(index)"
    }
}

/// The widest the onboarding column grows on iPad, as on Android.
enum OnboardingLayout {
    static let maxWidth: CGFloat = 640
}

/// Continue: the primary pill, and while the step is incomplete a grey pill whose text keeps full contrast (the
/// design system's faded disabled button is below 4.5:1, which the accessibility audit rejects).
struct OnboardingContinueStyle: ButtonStyle {
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .foregroundStyle((isEnabled ? BrandColors.onAccent : BrandColors.textMuted).color)
            .padding(.horizontal, Spacing.step6)
            .padding(.vertical, Spacing.step4)
            .frame(minHeight: Spacing.step10)
            .background((isEnabled ? BrandColors.accent : BrandColors.surfaceRaised).color, in: Capsule())
            .opacity(configuration.isPressed ? 0.8 : 1)
    }
}

/// Back: an outlined pill in the body text colour (full contrast on the background), at least 48 pt.
struct OnboardingBackStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .foregroundStyle(BrandColors.text.color)
            .padding(.horizontal, Spacing.step6)
            .padding(.vertical, Spacing.step4)
            .frame(minWidth: Spacing.step10, minHeight: Spacing.step10)
            .background(BrandColors.background.color, in: Capsule())
            .overlay {
                Capsule().strokeBorder(BrandColors.border.color, lineWidth: 1)
            }
            .opacity(configuration.isPressed ? 0.8 : 1)
    }
}

/// A step's title and optional subtitle; the title is a VoiceOver header.
struct StepTitle: View {
    let title: String
    var subtitle: String?

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step3) {
            Text(title)
                .font(StrideFont.display(TypeScale.xxxLarge))
                .foregroundStyle(BrandColors.text.color)
                .accessibilityAddTraits(.isHeader)
            if let subtitle {
                Text(subtitle)
                    .font(StrideFont.body(TypeScale.large))
                    .foregroundStyle(BrandColors.textMuted.color)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// One choice of a single-choice group (sex, units, race goal, a PAR-Q answer): the selected one is filled with
/// the accent. VoiceOver reads its label and "selected".
struct ChoiceChip: View {
    let label: String
    let isSelected: Bool
    /// What VoiceOver reads after `label`, when the label alone is ambiguous ("Yes": the question).
    var hint: String?
    var identifier: String?
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(label)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle((isSelected ? BrandColors.onAccent : BrandColors.text).color)
                // Wraps and grows with Dynamic Type instead of truncating.
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
                .padding(.horizontal, Spacing.step5)
                .padding(.vertical, Spacing.step3)
                .frame(minWidth: Spacing.step10, minHeight: Spacing.step10)
                .background((isSelected ? BrandColors.accent : BrandColors.surfaceRaised).color, in: Capsule())
                .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityHint(hint ?? "")
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
        .accessibilityIdentifier(identifier ?? label)
    }
}

/// Lays `content` out in a row, or in a column when the row does not fit (large text, a narrow window).
struct ChoiceRow<Content: View>: View {
    @ViewBuilder let content: () -> Content

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: Spacing.step3) { content() }
            VStack(alignment: .leading, spacing: Spacing.step3) { content() }
        }
    }
}

/// A section label inside a form.
struct SectionLabel: View {
    let title: String

    var body: some View {
        Text(title)
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .foregroundStyle(BrandColors.text.color)
            .accessibilityAddTraits(.isHeader)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// An error under a field, in the danger colour.
struct FieldError: View {
    let message: String

    var body: some View {
        Text(message)
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(BrandColors.dangerText.color)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

extension ProfileError {
    /// The message shown under the field (Android's `profile_error_*` strings). The bounds come from the engine.
    var message: String {
        let low = min.map(String.init) ?? ""
        let high = max.map(String.init) ?? ""
        switch problem {
        case .nameEmpty: return String(localized: "Enter your name")
        case .nameTooLong: return String(localized: "Use at most \(high) characters")
        case .birthYearEmpty: return String(localized: "Enter your birth year")
        case .birthYearRange: return String(localized: "Enter a year between \(low) and \(high)")
        case .bpmRange: return String(localized: "Enter \(low)–\(high) bpm, or leave blank")
        case .thresholdNotBelowMax: return String(localized: "Threshold HR must be below max HR")
        case .restingNotBelowMax: return String(localized: "Resting HR must be below max HR")
        case .raceDateMissing: return String(localized: "Pick the race date")
        case .raceDatePast: return String(localized: "The race date must be today or later")
        }
    }
}
