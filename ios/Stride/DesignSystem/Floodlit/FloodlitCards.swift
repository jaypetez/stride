import SwiftUI

/// A redesigned page: it scrolls, on the Floodlit background, with 16 points to each edge. On iPad and in a wide
/// window its one column stops growing at `maxWidth` and stays in the middle; pass nil for a page with columns of its
/// own. The title is the system's: set `.navigationTitle` on the page. `subtitle` is the line under it, e.g. the date.
struct FloodlitPage<Content: View>: View {
    private let subtitle: String?
    private let maxWidth: CGFloat?
    private let content: Content

    init(subtitle: String? = nil, maxWidth: CGFloat? = 720, @ViewBuilder content: () -> Content) {
        self.subtitle = subtitle
        self.maxWidth = maxWidth
        self.content = content()
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
                if let subtitle {
                    UnitText(subtitle)
                        .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                }
                content
            }
            .frame(maxWidth: maxWidth ?? .infinity, alignment: .leading)
            .padding(.horizontal, FloodlitSpacing.screen)
            .padding(.vertical, FloodlitSpacing.large)
            .frame(maxWidth: .infinity)
        }
        .background(FloodlitColors.background.color.ignoresSafeArea())
    }
}

/// Related content on a page, set off by its tone instead of a line. `trailing` sits at the other end of the title.
///
/// For a card that opens something, make it the label of a `Button` or a `NavigationLink` with
/// `.buttonStyle(.floodlitPress)`, and put no other button in it.
struct FloodlitCard<Content: View, Trailing: View>: View {
    private let title: String?
    private let subtitle: String?
    private let content: Content
    private let trailing: Trailing

    init(
        title: String? = nil, subtitle: String? = nil, @ViewBuilder content: () -> Content,
        @ViewBuilder trailing: () -> Trailing = { EmptyView() }
    ) {
        self.title = title
        self.subtitle = subtitle
        self.content = content()
        self.trailing = trailing()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.medium) {
            if title != nil || subtitle != nil || Trailing.self != EmptyView.self {
                SideBySide(alignment: .center) {
                    heading
                        .frame(maxWidth: .infinity, alignment: .leading)
                    trailing
                }
            }
            content
        }
        .foregroundStyle(FloodlitColors.text.color)
        .padding(Spacing.step6)
        .frame(maxWidth: .infinity, alignment: .leading)
        .ownHeight()
        .background(FloodlitColors.surface.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.xLarge))
        .environment(\.isInsideCard, true)
    }

    private var heading: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
            if let title {
                UnitText(title)
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                    // A title that takes a second line at a larger text size is never cut to one.
                    .ownHeight()
                    .accessibilityAddTraits(.isHeader)
            }
            if let subtitle {
                UnitText(subtitle)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
                    .ownHeight()
            }
        }
    }
}

/// The heading of a part of a page, with an optional `action` at its end (a `StrideButton` of kind `.text`).
struct SectionHeader<Action: View>: View {
    private let title: String
    private let action: Action

    init(_ title: String, @ViewBuilder action: () -> Action = { EmptyView() }) {
        self.title = title
        self.action = action()
    }

    var body: some View {
        SideBySide(alignment: .center) {
            Text(title)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle(FloodlitColors.text.color)
                .accessibilityAddTraits(.isHeader)
                .frame(maxWidth: .infinity, alignment: .leading)
            action
        }
        .padding(.top, FloodlitSpacing.small)
        .ownHeight()
    }
}

/// One number on a tile: a label with an optional icon, the value with its unit, and an optional caption. The texts
/// come from the engine. The tile picks the grey that shows: one tone away from the page or the card it sits on.
/// VoiceOver reads it as one, with `spoken` instead of value and unit, e.g. "5 minutes 19 per kilometre".
struct FloodlitStatTile: View {
    let label: String
    let value: String
    var unit: String?
    /// What VoiceOver reads instead of "value unit".
    var spoken: String?
    var caption: String?
    var icon: StrideGlyph?
    /// Colours the value; put its word in `caption`.
    var tone: StrideTone?

    @Environment(\.isInsideCard) private var isInsideCard
    @Environment(\.colorScheme) private var colorScheme

    /// In light a grey tile is lost on the grey page, so there it is white like a card.
    static func fill(isInsideCard: Bool, colorScheme: ColorScheme) -> ColorToken {
        colorScheme == .light && !isInsideCard ? FloodlitColors.surface : FloodlitColors.surfaceRaised
    }

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
            HStack(spacing: FloodlitSpacing.xSmall) {
                if let icon {
                    GlyphImage(icon, size: 16)
                        .foregroundStyle((tone?.textColor ?? FloodlitColors.textMuted).color)
                }
                Text(label)
                    .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                    .foregroundStyle(FloodlitColors.textMuted.color)
            }
            StatFigure(
                value: value, unit: unit, spoken: spoken, ink: tone?.textColor ?? FloodlitColors.text,
                quietInk: FloodlitColors.textMuted)
            if let caption {
                UnitText(caption)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
            }
        }
        .padding(FloodlitSpacing.large)
        .frame(maxWidth: .infinity, alignment: .leading)
        .ownHeight()
        .rowHeight()
        .background(
            Self.fill(isInsideCard: isInsideCard, colorScheme: colorScheme).color,
            in: RoundedRectangle(cornerRadius: FloodlitRadius.large)
        )
        .accessibilityElement(children: .combine)
    }
}

/// One figure of a `StatRow`. `tone` colours the value; put its word in `caption`. VoiceOver reads `spoken` instead of
/// value and unit, e.g. "5 minutes 36 per kilometre".
struct StatItem: Hashable, Sendable {
    let label: String
    let value: String
    var unit: String?
    var spoken: String?
    var caption: String?
    var tone: StrideTone?
}

/// Two to four figures next to each other, with space between them instead of boxes; under each other at the
/// accessibility text sizes. VoiceOver reads each figure as one. On a `StrideHero` it is white, whatever the tone.
struct StatRow: View {
    let stats: [StatItem]

    @Environment(\.heroTone) private var heroTone

    init(_ stats: [StatItem]) {
        self.stats = stats
    }

    /// The value's colour. A tone's colour is made for a card and cannot be read on a hero's gradient.
    static func ink(tone: StrideTone?, isOnHero: Bool) -> ColorToken {
        isOnHero ? FloodlitColors.onHero : tone?.textColor ?? FloodlitColors.text
    }

    /// The colour of the label, the unit and the caption.
    static func quietInk(isOnHero: Bool) -> ColorToken {
        isOnHero ? FloodlitColors.onHeroMuted : FloodlitColors.textMuted
    }

    var body: some View {
        let isOnHero = heroTone != nil
        let quietInk = Self.quietInk(isOnHero: isOnHero)
        SideBySide {
            ForEach(Array(stats.enumerated()), id: \.offset) { _, stat in
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    Text(stat.label)
                        .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                        .foregroundStyle(quietInk.color)
                    StatFigure(
                        value: stat.value, unit: stat.unit, spoken: stat.spoken,
                        ink: Self.ink(tone: stat.tone, isOnHero: isOnHero), quietInk: quietInk)
                    if let caption = stat.caption {
                        UnitText(caption)
                            .font(StrideFont.body(TypeScale.small))
                            .foregroundStyle(quietInk.color)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityElement(children: .combine)
            }
        }
        .ownHeight()
    }
}

/// A value in Barlow Condensed and its unit on one baseline, on one line: both shrink a little before they are cut.
private struct StatFigure: View {
    let value: String
    let unit: String?
    let spoken: String?
    let ink: ColorToken
    let quietInk: ColorToken

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: FloodlitSpacing.xSmall) {
            Text(value)
                .font(StrideFont.display(NumeralScale.stat, weight: .semiBold))
                .foregroundStyle(ink.color)
                .layoutPriority(1)
            if let unit {
                Text(unit)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(quietInk.color)
            }
        }
        .lineLimit(1)
        .minimumScaleFactor(0.5)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(spoken ?? [value, unit].compactMap { $0 }.joined(separator: " "))
        .accessibilityAddTraits(.isStaticText)
    }
}
