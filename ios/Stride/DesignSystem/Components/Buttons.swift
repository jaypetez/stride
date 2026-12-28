import SwiftUI

/// Opacity of a pressed or disabled button: a design token, not a computed value.
private enum ButtonOpacity {
    static let pressed = 0.8
    static let disabled = 0.4

    static func value(isEnabled: Bool, isPressed: Bool) -> Double {
        if !isEnabled {
            return disabled
        }
        return isPressed ? pressed : 1
    }
}

/// The primary call to action: `onAccent` text on the `accent` pill.
struct StridePrimaryButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .multilineTextAlignment(.center)
            .foregroundStyle(BrandColors.onAccent.color)
            .padding(.horizontal, Spacing.step6)
            .padding(.vertical, Spacing.step4)
            .frame(minHeight: Spacing.step10)
            // As high as its words: at the largest text a long one was cut off with "…".
            .fixedSize(horizontal: false, vertical: true)
            .background(BrandColors.accent.color, in: Capsule())
            .opacity(ButtonOpacity.value(isEnabled: isEnabled, isPressed: configuration.isPressed))
    }
}

/// A secondary action: `accentText` on an outlined pill.
struct StrideOutlinedButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .multilineTextAlignment(.center)
            .foregroundStyle(BrandColors.accentText.color)
            .padding(.horizontal, Spacing.step6)
            .padding(.vertical, Spacing.step4)
            .frame(minHeight: Spacing.step10)
            // As high as its words: at the largest text a long one was cut off with "…".
            .fixedSize(horizontal: false, vertical: true)
            .overlay {
                Capsule().strokeBorder(BrandColors.border.color, lineWidth: 1)
            }
            .opacity(ButtonOpacity.value(isEnabled: isEnabled, isPressed: configuration.isPressed))
    }
}

/// A low-emphasis inline action: `accentText` with no container.
struct StrideTextButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .multilineTextAlignment(.leading)
            .foregroundStyle(BrandColors.accentText.color)
            .frame(minHeight: Spacing.step10)
            // As high as its words: at the largest text a long one was cut off with "…".
            .fixedSize(horizontal: false, vertical: true)
            // The whole 48-point row takes the tap, not just the words.
            .contentShape(Rectangle())
            .opacity(ButtonOpacity.value(isEnabled: isEnabled, isPressed: configuration.isPressed))
    }
}

extension ButtonStyle where Self == StridePrimaryButtonStyle {
    static var stridePrimary: StridePrimaryButtonStyle { StridePrimaryButtonStyle() }
}

extension ButtonStyle where Self == StrideOutlinedButtonStyle {
    static var strideOutlined: StrideOutlinedButtonStyle { StrideOutlinedButtonStyle() }
}

extension ButtonStyle where Self == StrideTextButtonStyle {
    static var strideText: StrideTextButtonStyle { StrideTextButtonStyle() }
}
