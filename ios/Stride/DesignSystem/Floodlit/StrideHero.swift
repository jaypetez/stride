import SwiftUI

/// The one hero of a screen, on the tone's gradient. From the top: a leaning `tag` (and `trailing` at the other end),
/// the `number`, the `title`, a `supporting` line, free `content` such as a chart, and the `actions` (`HeroButton`s).
/// Every part is optional.
///
///     StrideHero(
///         tag: "Today", title: "Long run", supporting: "16 km at 4:58 /km",
///         number: HeroNumber(value: "26", unit: "km")
///     ) {
///         StepBars(steps)
///     } actions: {
///         HeroButton("See the session") { open() }
///         HeroButton("Adjust", isQuiet: true) { adjust() }
///     }
///
/// Use it once per screen, with a `tone` that agrees with the words. Text in `content` is white; use
/// `FloodlitColors.onHeroMuted` for the quiet kind, and never `StrideButton` or a cyan text on the gradient.
struct StrideHero<Content: View, Actions: View, Trailing: View>: View {
    private let tone: HeroTone
    private let tag: String?
    private let title: String?
    private let supporting: String?
    private let number: HeroNumber?
    private let content: Content
    private let actions: Actions
    private let trailing: Trailing

    init(
        tone: HeroTone = .go,
        tag: String? = nil,
        title: String? = nil,
        supporting: String? = nil,
        number: HeroNumber? = nil,
        @ViewBuilder content: () -> Content = { EmptyView() },
        @ViewBuilder actions: () -> Actions = { EmptyView() },
        @ViewBuilder trailing: () -> Trailing = { EmptyView() }
    ) {
        self.tone = tone
        self.tag = tag
        self.title = title
        self.supporting = supporting
        self.number = number
        self.content = content()
        self.actions = actions()
        self.trailing = trailing()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.medium) {
            if tag != nil || Trailing.self != EmptyView.self {
                HStack {
                    if let tag {
                        LeanTag(text: tag, fill: tone.accent)
                    }
                    Spacer(minLength: 0)
                    trailing
                }
            }
            if number != nil || title != nil || supporting != nil {
                words
            }
            content
            if Actions.self != EmptyView.self {
                FlowRows(spacing: FloodlitSpacing.small) { actions }
            }
        }
        .foregroundStyle(FloodlitColors.onHero.color)
        .padding(Spacing.step6)
        .frame(maxWidth: .infinity, alignment: .leading)
        .ownHeight()
        .background(
            LinearGradient(
                colors: [tone.start.color, tone.end.color], startPoint: .topLeading, endPoint: .bottomTrailing),
            in: RoundedRectangle(cornerRadius: FloodlitRadius.xxLarge)
        )
        .environment(\.heroTone, tone)
        .wholeWords(of: [title].compactMap { $0 })
    }

    private var words: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
            number
            if let title {
                UnitText(title)
                    .font(StrideFont.body(TypeScale.xLarge, weight: .semiBold))
                    .accessibilityAddTraits(.isHeader)
            }
            if let supporting {
                UnitText(supporting)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.onHeroMuted.color)
            }
        }
    }
}

/// The leaning tag: TODAY, RACE, CHANGED, NEW PR. Drawn in capitals, read out as `text`. Lime by default; any other
/// pair of colours must reach 4.5:1. At most one or two on a screen.
struct LeanTag: View {
    let text: String
    var fill: ColorToken = FloodlitColors.achievement
    var ink: ColorToken = FloodlitColors.onAchievement

    var body: some View {
        Text(text.uppercased())
            .font(StrideFont.display(TypeScale.medium))
            .lineLimit(1)
            .minimumScaleFactor(0.5)
            .ownHeight()
            .foregroundStyle(ink.color)
            .modifier(LeanEffect())
            .padding(.horizontal, FloodlitSpacing.medium)
            .padding(.vertical, FloodlitSpacing.xSmall)
            .background(fill.color, in: LeanShape())
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(text)
            .accessibilityAddTraits(.isStaticText)
    }
}

/// Leans what it draws as much as `LeanShape` does. Barlow Condensed is bundled without an italic.
private struct LeanEffect: GeometryEffect {
    nonisolated func effectValue(size: CGSize) -> ProjectionTransform {
        let shift = LeanShape.shift
        return ProjectionTransform(
            CGAffineTransform(a: 1, b: 0, c: -shift, d: 1, tx: shift * size.height / 2, ty: 0))
    }
}
