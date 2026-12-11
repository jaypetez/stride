import SwiftUI

/// A single headline metric: an optional icon and label, the value in Barlow
/// Condensed with its unit, and an optional caption.
///
/// The value and unit are text the engine already formatted (ADR 0012): the
/// tile only lays them out.
struct StatTile: View {
    let label: String
    let value: String
    var unit: String?
    var caption: String?
    var icon: StrideIcon?
    /// Tints the icon and the value; `nil` keeps the icon in the accent and the value in the text colour.
    var accent: ColorToken?

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step1) {
            HStack(spacing: Spacing.step2) {
                if let icon {
                    icon.image
                        .resizable()
                        .scaledToFit()
                        .frame(width: Spacing.step5, height: Spacing.step5)
                        .foregroundStyle((accent ?? BrandColors.accentText).color)
                        .accessibilityHidden(true)
                }
                Text(label)
                    .textCase(.uppercase)
                    .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                    .foregroundStyle(BrandColors.textMuted.color)
            }
            HStack(alignment: .firstTextBaseline, spacing: Spacing.step2) {
                Text(value)
                    .font(StrideFont.display(TypeScale.xxxLarge))
                    .foregroundStyle((accent ?? BrandColors.text).color)
                if let unit {
                    Text(unit)
                        .font(StrideFont.body(TypeScale.small))
                        .foregroundStyle(BrandColors.textMuted.color)
                }
            }
            if let caption {
                Text(caption)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(BrandColors.textMuted.color)
            }
        }
        .padding(Spacing.step4)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(BrandColors.surface.color, in: RoundedRectangle(cornerRadius: Radius.medium))
        .overlay {
            RoundedRectangle(cornerRadius: Radius.medium)
                .strokeBorder(BrandColors.border.color, lineWidth: 1)
        }
        .accessibilityElement(children: .combine)
    }
}
