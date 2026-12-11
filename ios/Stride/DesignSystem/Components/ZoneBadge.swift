import SwiftUI

/// A pace-zone letter (E, M, T, I or R) on a chip outlined in its zone colour.
///
/// The letter carries the meaning and the colour only repeats it, so the badge
/// never relies on colour alone (WCAG 1.4.1). The letter and the zone index
/// both come from the engine's plan view; the badge only maps the index to the
/// chart zone colour, as Android's `ZoneLetter` and the web's glyphs do.
struct ZoneBadge: View {
    let letter: String
    /// `chart.zones` index from the engine (`zoneIndex`); `nil` for a session without a zone.
    let zoneIndex: Int?

    /// The outline colour: `chart.zones[zoneIndex]`, or the axis colour when there is no zone.
    static func colorToken(forZoneIndex zoneIndex: Int?) -> ColorToken {
        guard let zoneIndex, ChartColors.zones.indices.contains(zoneIndex) else {
            return ChartColors.axis
        }
        return ChartColors.zones[zoneIndex]
    }

    var body: some View {
        Text(letter)
            .font(StrideFont.body(TypeScale.small, weight: .bold))
            .foregroundStyle(BrandColors.text.color)
            .padding(.horizontal, Spacing.step3)
            .padding(.vertical, Spacing.step1)
            .overlay {
                RoundedRectangle(cornerRadius: Radius.small)
                    .strokeBorder(Self.colorToken(forZoneIndex: zoneIndex).color, lineWidth: 1.5)
            }
            .accessibilityLabel(Text("Zone \(letter)"))
    }
}
