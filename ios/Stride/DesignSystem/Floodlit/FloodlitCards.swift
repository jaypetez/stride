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
                    Text(subtitle)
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
                Text(title)
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                    .accessibilityAddTraits(.isHeader)
            }
            if let subtitle {
                Text(subtitle)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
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
/// VoiceOver reads it as one.
struct FloodlitStatTile: View {
    let label: String
    let value: String
    var unit: String?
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
            StatFigure(value: value, unit: unit, tone: tone)
            if let caption {
                Text(caption)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
            }
        }
        .padding(FloodlitSpacing.large)
        .frame(maxWidth: .infinity, alignment: .leading)
        .ownHeight()
        .background(
            Self.fill(isInsideCard: isInsideCard, colorScheme: colorScheme).color,
            in: RoundedRectangle(cornerRadius: FloodlitRadius.large)
        )
        .accessibilityElement(children: .combine)
    }
}

/// One figure of a `StatRow`. `tone` colours the value; put its word in `caption`.
struct StatItem: Hashable, Sendable {
    let label: String
    let value: String
    var unit: String?
    var caption: String?
    var tone: StrideTone?
}

/// Two to four figures next to each other, with space between them instead of boxes; under each other at the
/// accessibility text sizes. VoiceOver reads each figure as one.
struct StatRow: View {
    let stats: [StatItem]

    init(_ stats: [StatItem]) {
        self.stats = stats
    }

    var body: some View {
        SideBySide {
            ForEach(Array(stats.enumerated()), id: \.offset) { _, stat in
                VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
                    Text(stat.label)
                        .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                    StatFigure(value: stat.value, unit: stat.unit, tone: stat.tone)
                    if let caption = stat.caption {
                        Text(caption)
                            .font(StrideFont.body(TypeScale.small))
                            .foregroundStyle(FloodlitColors.textMuted.color)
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
    let tone: StrideTone?

    var body: some View {
        HStack(alignment: .firstTextBaseline, spacing: FloodlitSpacing.xSmall) {
            Text(value)
                .font(StrideFont.display(NumeralScale.stat, weight: .semiBold))
                .foregroundStyle((tone?.textColor ?? FloodlitColors.text).color)
                .layoutPriority(1)
            if let unit {
                Text(unit)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
            }
        }
        .lineLimit(1)
        .minimumScaleFactor(0.5)
    }
}
