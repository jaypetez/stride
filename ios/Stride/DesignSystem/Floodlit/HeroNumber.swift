import SwiftUI

/// The answer on a screen: `value` in Barlow Condensed with its `unit` on the same baseline. Both are text the engine
/// already formatted (ADR 0012).
///
/// It grows with Dynamic Type and shrinks to the width it gets, so it never wraps or loses a digit. The digits roll
/// when the value changes; with Reduce Motion on they just change. White on a `StrideHero`, the text colour elsewhere.
struct HeroNumber: View {
    enum Size: CaseIterable, Sendable {
        /// The one answer on a screen.
        case hero
        /// A hero that shares its row, e.g. a predicted time.
        case display
        case metric

        var step: TypeStep {
            switch self {
            case .hero: NumeralScale.hero
            case .display: NumeralScale.display
            case .metric: NumeralScale.metric
            }
        }
    }

    let value: String
    var unit: String?
    var size: Size = .hero
    /// Nil: white on a hero, the text colour elsewhere.
    var color: ColorToken?
    /// What VoiceOver reads instead of "value unit", e.g. "5 minutes 12 per kilometre".
    var spoken: String?
    var animatesChanges = true

    @Environment(\.heroTone) private var heroTone
    @Environment(\.legibilityWeight) private var legibilityWeight
    @Environment(\.strideMotion) private var motion

    /// How the digits move when the value changes; nil when they just change.
    static func roll(animatesChanges: Bool, motion: StrideMotion) -> Animation? {
        animatesChanges ? motion.spatialFast : nil
    }

    var body: some View {
        let roll = Self.roll(animatesChanges: animatesChanges, motion: motion)
        DigitHeightLayout {
            Text(line)
                .lineLimit(1)
                .minimumScaleFactor(0.2)
                .contentTransition(roll == nil ? .identity : .numericText())
                .animation(roll, value: value)
        }
        .foregroundStyle((color ?? (heroTone == nil ? FloodlitColors.text : FloodlitColors.onHero)).color)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spoken ?? [value, unit].compactMap { $0 }.joined(separator: " "))
        .accessibilityAddTraits(.isStaticText)
    }

    /// Value and unit as one text, so that they shrink together.
    private var line: AttributedString {
        var number = AttributedString(value)
        number[AttributeScopes.SwiftUIAttributes.FontAttribute.self] = font(size.step)
        guard let unit else { return number }
        let step = size.step
        let small = TypeStep(size: step.size * 0.4, lineHeight: step.lineHeight * 0.4, textStyle: step.textStyle)
        var suffix = AttributedString("\u{00A0}\(unit)")
        suffix[AttributeScopes.SwiftUIAttributes.FontAttribute.self] = font(small)
        return number + suffix
    }

    private func font(_ step: TypeStep) -> Font {
        StrideFont.display(step).font(for: legibilityWeight)
    }
}

/// Gives one line of Barlow Condensed the height of its digits instead of the font's whole line, so that a big number
/// sits close to the title under it. Nothing is cut: the text still draws in full around its baseline.
struct DigitHeightLayout: Layout {
    /// The digits' height, and the room above and below them (a unit's "g" or "/"), as parts of the font's size. In
    /// Barlow Condensed the baseline lies exactly one font size below the top of the line.
    private static let above: CGFloat = 0.78
    private static let below: CGFloat = 0.1

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard let line = subviews.first?.dimensions(in: Self.widthOnly(proposal)) else { return .zero }
        return CGSize(width: line.width, height: line[.firstTextBaseline] * (Self.above + Self.below))
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard let line = subviews.first else { return }
        let offer = Self.widthOnly(proposal)
        let baseline = line.dimensions(in: offer)[.firstTextBaseline]
        line.place(at: CGPoint(x: bounds.minX, y: bounds.minY - baseline * (1 - Self.above)), proposal: offer)
    }

    /// The width alone: a line offered less height than it has would shrink for that too.
    private static func widthOnly(_ proposal: ProposedViewSize) -> ProposedViewSize {
        ProposedViewSize(width: proposal.width, height: nil)
    }
}
