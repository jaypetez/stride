import SwiftUI

/// A Phosphor glyph and a short label on a pill: a session type, a race, a
/// shoe. The label carries the meaning; the glyph repeats it.
struct GlyphChip: View {
    let icon: StrideIcon
    let label: String
    /// The glyph's colour (a large-text/icon pair on `surfaceRaised`).
    var tint: ColorToken = BrandColors.accentText

    var body: some View {
        HStack(spacing: Spacing.step2) {
            icon.image
                .resizable()
                .scaledToFit()
                .frame(width: Spacing.step5, height: Spacing.step5)
                .foregroundStyle(tint.color)
                .accessibilityHidden(true)
            Text(label)
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                .foregroundStyle(BrandColors.text.color)
        }
        .padding(.horizontal, Spacing.step4)
        .padding(.vertical, Spacing.step2)
        .background(BrandColors.surfaceRaised.color, in: Capsule())
        .accessibilityElement(children: .combine)
    }
}
