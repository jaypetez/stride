import SwiftUI

/// A section header between You's cards (Android `SectionHeader`).
struct YouSectionHeader: View {
    let title: String

    var body: some View {
        Text(title)
            .font(StrideFont.body(TypeScale.small, weight: .semiBold))
            .foregroundStyle(BrandColors.accentText.color)
            .padding(.top, Spacing.step3)
            .accessibilityAddTraits(.isHeader)
    }
}

/// A row of choices, one selected (Android's `FilterChip` rows): side by side while they fit, stacked at large text
/// sizes. VoiceOver reads each as a button with its selected state.
struct YouChoiceChips<Value: Hashable>: View {
    let title: String
    let choices: [Value]
    let selected: Value
    let label: (Value) -> String
    let identifier: (Value) -> String
    let onSelect: (Value) -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step3) {
            Text(title)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
            // Onboarding's wrap layout: a row while the chips fit at their ideal width, else a column. A
            // `ViewThatFits` row "fits" by squeezing the chips, which truncates their text at large sizes.
            OnboardingWrapLayout(spacing: Spacing.step3) { chips }
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private var chips: some View {
        ForEach(choices, id: \.self) { choice in
            YouChip(text: label(choice), isSelected: choice == selected) { onSelect(choice) }
                .accessibilityIdentifier(identifier(choice))
        }
    }
}

/// One choice: a filled pill, in the accent when selected, at least 48 pt each way, like onboarding's `ChoiceChip`.
/// The text is `medium`, also like onboarding's: at `small`, the accessibility audit fails the contrast of a label as
/// short as "5K" on iPad although it is about 16:1. More padding or a wider chip does not change that.
struct YouChip: View {
    let text: String
    let isSelected: Bool
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: Spacing.step2) {
                if isSelected {
                    Image(systemName: "checkmark")
                        .accessibilityHidden(true)
                }
                Text(text)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .foregroundStyle(isSelected ? BrandColors.onAccent.color : BrandColors.text.color)
            .padding(.horizontal, Spacing.step4)
            .frame(minWidth: Spacing.step10, minHeight: Spacing.step10)
            .background((isSelected ? BrandColors.accent : BrandColors.surfaceRaised).color, in: Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }
}

/// A tappable row with an icon, a title, an optional subtitle and a chevron (Android `ActionRow`).
struct YouActionRow: View {
    let systemImage: String?
    let title: String
    let subtitle: String?
    var tint: Color = BrandColors.text.color

    var body: some View {
        HStack(spacing: Spacing.step4) {
            if let systemImage {
                Image(systemName: systemImage)
                    .foregroundStyle(tint)
                    .accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: Spacing.step1) {
                Text(title)
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                    .foregroundStyle(tint)
                if let subtitle {
                    Text(subtitle)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(BrandColors.textMuted.color)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Image(systemName: "chevron.right")
                .foregroundStyle(BrandColors.textMuted.color)
                .accessibilityHidden(true)
        }
        .padding(.vertical, Spacing.step3)
        .frame(minHeight: Spacing.step10)
        .contentShape(Rectangle())
    }
}

/// A small "On" / "Off" pill (Android `StatusPill`).
struct YouStatusPill: View {
    let text: String
    let isProblem: Bool

    var body: some View {
        Text(text)
            .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
            .foregroundStyle(isProblem ? BrandColors.dangerText.color : BrandColors.text.color)
            .padding(.horizontal, Spacing.step3)
            .padding(.vertical, Spacing.step1)
            .background(BrandColors.surfaceRaised.color, in: Capsule())
    }
}
