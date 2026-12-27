import SwiftUI

/// How a Floodlit button looks.
enum StrideButtonKind: CaseIterable, Sendable {
    /// The main action of a page: cyan. One on a screen, and none next to a hero with a button.
    case primary
    /// Any other action.
    case tonal
    /// An action inside a text or a card: just the words.
    case text
    /// The main action on a hero, in the hero's own accent.
    case hero
    /// Any other action on a hero.
    case heroQuiet
}

/// The look of `StrideButton` and `HeroButton`, for the controls that are not a plain button: a `Menu`, a `ShareLink`,
/// a `NavigationLink`. At least 48 points high. A disabled button turns grey instead of fading, so it still reads.
struct FloodlitButtonStyle: ButtonStyle {
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.heroTone) private var heroTone

    let kind: StrideButtonKind

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
            .multilineTextAlignment(.center)
            .foregroundStyle(ink.color)
            .padding(.horizontal, kind == .text ? FloodlitSpacing.medium : Spacing.step6)
            .padding(.vertical, FloodlitSpacing.medium)
            .frame(minWidth: Spacing.step10, minHeight: Spacing.step10)
            .ownHeight()
            .background(fill, in: Capsule(style: .circular))
            .contentShape(Capsule(style: .circular))
            .opacity(configuration.isPressed ? FloodlitPress.opacity : 1)
            // A pointer over the button lifts it, as everywhere on iPad (IOS-060).
            .hoverEffect(.highlight)
    }

    private var fill: Color {
        switch kind {
        case .primary: (isEnabled ? FloodlitColors.action : FloodlitColors.track).color
        case .tonal: FloodlitColors.track.color
        case .text: .clear
        case .hero: isEnabled ? (heroTone ?? .go).accent.color : Self.quietFill
        case .heroQuiet: Self.quietFill
        }
    }

    private var ink: ColorToken {
        switch kind {
        case .primary: isEnabled ? FloodlitColors.onAction : FloodlitColors.textMuted
        case .tonal: isEnabled ? FloodlitColors.text : FloodlitColors.textMuted
        case .text: isEnabled ? FloodlitColors.action : FloodlitColors.textMuted
        case .hero: isEnabled ? FloodlitColors.onAchievement : FloodlitColors.onHeroMuted
        case .heroQuiet: isEnabled ? FloodlitColors.onHero : FloodlitColors.onHeroMuted
        }
    }

    /// Darkens the gradient, so white text only gets easier to read.
    private static let quietFill = Color.black.opacity(0.28)
}

extension ButtonStyle where Self == FloodlitButtonStyle {
    static func floodlit(_ kind: StrideButtonKind) -> FloodlitButtonStyle { FloodlitButtonStyle(kind: kind) }
}

/// What a pressed surface looks like.
enum FloodlitPress {
    static let opacity = 0.8
}

/// For a whole card, tile or row that is a button or a `NavigationLink`: its own look, dimmed while it is pressed.
struct FloodlitPressStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .contentShape(Rectangle())
            .opacity(configuration.isPressed ? FloodlitPress.opacity : 1)
            .hoverEffect(.highlight)
    }
}

extension ButtonStyle where Self == FloodlitPressStyle {
    static var floodlitPress: FloodlitPressStyle { FloodlitPressStyle() }
}

/// A button on a page or a card. While `isLoading` it shows a spinner, ignores taps and tells VoiceOver "Loading".
struct StrideButton: View {
    private let title: String
    private let icon: StrideGlyph?
    private let kind: StrideButtonKind
    private let isLoading: Bool
    private let action: () -> Void

    init(
        _ title: String, icon: StrideGlyph? = nil, kind: StrideButtonKind = .primary, isLoading: Bool = false,
        action: @escaping () -> Void
    ) {
        self.title = title
        self.icon = icon
        self.kind = kind
        self.isLoading = isLoading
        self.action = action
    }

    var body: some View {
        Button(action: action) {
            HStack(spacing: FloodlitSpacing.small) {
                if isLoading {
                    ProgressView()
                        .controlSize(.small)
                        .tint(FloodlitColors.action.color)
                        .accessibilityHidden(true)
                } else if let icon {
                    GlyphImage(icon, size: 18)
                }
                Text(title)
            }
        }
        .buttonStyle(.floodlit(kind))
        .disabled(isLoading)
        .accessibilityLabel(title)
        .accessibilityValue(isLoading ? FloodlitText.loading : "")
    }
}

/// A button on a `StrideHero`: in the hero's accent for the one main action, dark and see-through (`isQuiet`) for any
/// other beside it.
struct HeroButton: View {
    private let title: String
    private let icon: StrideGlyph?
    private let isQuiet: Bool
    private let action: () -> Void

    init(_ title: String, icon: StrideGlyph? = nil, isQuiet: Bool = false, action: @escaping () -> Void) {
        self.title = title
        self.icon = icon
        self.isQuiet = isQuiet
        self.action = action
    }

    var body: some View {
        StrideButton(title, icon: icon, kind: isQuiet ? .heroQuiet : .hero, action: action)
    }
}
