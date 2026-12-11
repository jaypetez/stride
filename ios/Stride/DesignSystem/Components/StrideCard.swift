import SwiftUI

/// A titled surface that groups related content on a screen: a flat `surface`
/// card outlined with the `border` token, as on Android and the web.
struct StrideCard<Content: View>: View {
    private let title: String?
    private let subtitle: String?
    private let content: Content

    init(title: String? = nil, subtitle: String? = nil, @ViewBuilder content: () -> Content) {
        self.title = title
        self.subtitle = subtitle
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step4) {
            if title != nil || subtitle != nil {
                VStack(alignment: .leading, spacing: Spacing.step1) {
                    if let title {
                        Text(title)
                            .font(StrideFont.body(TypeScale.large, weight: .semiBold))
                            .foregroundStyle(BrandColors.text.color)
                            .accessibilityAddTraits(.isHeader)
                    }
                    if let subtitle {
                        Text(subtitle)
                            .font(StrideFont.body(TypeScale.small))
                            .foregroundStyle(BrandColors.textMuted.color)
                    }
                }
            }
            content
        }
        .padding(Spacing.step5)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(BrandColors.surface.color, in: RoundedRectangle(cornerRadius: Radius.large))
        .overlay {
            RoundedRectangle(cornerRadius: Radius.large)
                .strokeBorder(BrandColors.border.color, lineWidth: 1)
        }
    }
}
