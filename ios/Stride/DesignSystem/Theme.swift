import SwiftUI
import UIKit

/// The Night track theme for SwiftUI (IOS-022). Every value comes from
/// `Tokens.generated.swift` and the asset catalog, both generated from
/// `assets/brand/tokens.json` by `scripts/brand-ios.mjs`: never hard-code a
/// colour, size or font name in a view.
extension ColorToken {
    /// The asset-catalog colour: it follows the light or dark appearance.
    var color: Color {
        Color(assetName)
    }

    /// The asset-catalog colour for UIKit, or clear if the catalog lacks it
    /// (`DesignSystemTests` proves every token is present).
    var uiColor: UIColor {
        UIColor(named: assetName) ?? .clear
    }
}

extension StrideIcon {
    /// The Phosphor icon as a template image: it takes the foreground style.
    var image: Image {
        Image(rawValue).renderingMode(.template)
    }
}

extension StrideArt {
    /// The art in its own colours, hidden from VoiceOver: the text beside it says the same (Android `StrideArtImage`).
    var image: some View {
        Image(rawValue)
            .renderingMode(.original)
            .resizable()
            .scaledToFit()
            .accessibilityHidden(true)
    }
}

/// Weights of Inter, the body face.
enum BodyWeight: Sendable {
    case regular
    case semiBold
    case bold

    var fontName: String {
        switch self {
        case .regular: FontNames.interRegular
        case .semiBold: FontNames.interSemiBold
        case .bold: FontNames.interBold
        }
    }

    /// One step heavier, for the Bold Text setting. Bold is the heaviest bundled face, so it stays.
    var boldText: BodyWeight {
        switch self {
        case .regular: .semiBold
        case .semiBold, .bold: .bold
        }
    }
}

/// Weights of Barlow Condensed, the display face for headlines and stat values.
enum DisplayWeight: Sendable {
    case semiBold
    case bold

    var fontName: String {
        switch self {
        case .semiBold: FontNames.barlowCondensedSemiBold
        case .bold: FontNames.barlowCondensedBold
        }
    }

    /// One step heavier, for the Bold Text setting. Bold is the heaviest bundled face, so it stays.
    var boldText: DisplayWeight {
        .bold
    }
}

extension TypeStepStyle {
    /// The Dynamic Type style a type-scale step grows with.
    var textStyle: Font.TextStyle {
        switch self {
        case .caption: .caption
        case .footnote: .footnote
        case .body: .body
        case .callout: .callout
        case .title3: .title3
        case .title2: .title2
        case .title: .title
        case .largeTitle: .largeTitle
        }
    }
}

/// Fonts from the type scale. They scale with Dynamic Type, up to the largest
/// accessibility size, and get heavier with the Bold Text setting.
enum StrideFont {
    /// Inter at a type-scale step.
    static func body(_ step: TypeStep, weight: BodyWeight = .regular) -> StrideFontStyle {
        StrideFontStyle(
            step: step, fontName: weight.fontName, boldTextFontName: weight.boldText.fontName, tabularFigures: false)
    }

    /// Barlow Condensed at a type-scale step, with tabular figures so values line up.
    static func display(_ step: TypeStep, weight: DisplayWeight = .bold) -> StrideFontStyle {
        StrideFontStyle(
            step: step, fontName: weight.fontName, boldTextFontName: weight.boldText.fontName, tabularFigures: true)
    }
}

/// A brand font before the Bold Text setting is known. SwiftUI never swaps a
/// face named with `Font.custom` for a heavier one, so `View.font(_:)` below
/// picks the face from the environment's `legibilityWeight`.
struct StrideFontStyle: Hashable, Sendable {
    let step: TypeStep
    let fontName: String
    /// The face used while Bold Text is on.
    let boldTextFontName: String
    let tabularFigures: Bool

    func font(for legibilityWeight: LegibilityWeight?) -> Font {
        let name = legibilityWeight == .bold ? boldTextFontName : fontName
        let font = Font.custom(name, size: step.size, relativeTo: step.textStyle.textStyle)
        return tabularFigures ? font.monospacedDigit() : font
    }
}

extension View {
    /// Sets a brand font that follows the Bold Text setting, also when it changes while the app runs.
    func font(_ style: StrideFontStyle) -> some View {
        modifier(StrideFontModifier(style: style))
    }
}

private struct StrideFontModifier: ViewModifier {
    @Environment(\.legibilityWeight) private var legibilityWeight

    let style: StrideFontStyle

    func body(content: Content) -> some View {
        content.font(style.font(for: legibilityWeight))
    }
}
