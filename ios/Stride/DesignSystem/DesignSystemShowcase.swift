import SwiftUI

/// Every design-system component on one screen, for previews and the snapshot
/// tests (iPhone and iPad, light and dark, the largest Dynamic Type size).
///
/// The strings are sample copy: real screens get their values and text from
/// the `StrideEngine` facade (IOS-014).
struct DesignSystemShowcase: View {
    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    private static let zones: [(letter: String, index: Int)] = [("E", 0), ("M", 1), ("T", 2), ("I", 3), ("R", 4)]

    /// Side by side normally; stacked at accessibility sizes so nothing truncates.
    private var tileLayout: AnyLayout {
        if dynamicTypeSize.isAccessibilitySize {
            return AnyLayout(VStackLayout(spacing: Spacing.step4))
        }
        return AnyLayout(HStackLayout(alignment: .top, spacing: Spacing.step4))
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: Spacing.step7) {
                Text("Night track")
                    .font(StrideFont.display(TypeScale.xxxxLarge))
                    .foregroundStyle(BrandColors.text.color)
                    .accessibilityAddTraits(.isHeader)

                StrideCard(title: "This week", subtitle: "Base phase, week 3 of 12") {
                    tileLayout {
                        StatTile(label: "Distance", value: "38.2", unit: "km", caption: "This week", icon: .path)
                        StatTile(label: "Form", value: "+4", icon: .gauge, accent: BrandColors.accent2Text)
                    }
                }

                StrideCard(title: "Training zones", subtitle: "Every zone carries its letter") {
                    HStack(spacing: Spacing.step3) {
                        ForEach(Self.zones, id: \.letter) { zone in
                            ZoneBadge(letter: zone.letter, zoneIndex: zone.index)
                        }
                    }
                }

                StrideCard(title: "Sessions") {
                    VStack(alignment: .leading, spacing: Spacing.step3) {
                        GlyphChip(icon: .personSimpleRun, label: "Easy run")
                        GlyphChip(icon: .lightning, label: "Intervals", tint: BrandColors.warnText)
                        GlyphChip(icon: .flagCheckered, label: "Race day", tint: BrandColors.accent2Text)
                    }
                }

                VStack(alignment: .leading, spacing: Spacing.step3) {
                    Button("Start run") {}
                        .buttonStyle(.stridePrimary)
                    Button("Plan a race") {}
                        .buttonStyle(.strideOutlined)
                    Button("Why this pace?") {}
                        .buttonStyle(.strideText)
                }
            }
            .padding(Spacing.step5)
        }
        .background(BrandColors.background.color.ignoresSafeArea())
    }
}

#Preview("Light") {
    DesignSystemShowcase()
        .preferredColorScheme(.light)
}

#Preview("Dark") {
    DesignSystemShowcase()
        .preferredColorScheme(.dark)
}
