import SwiftUI

/// Rows that belong together, as one rounded block with a hairline of page between them. Fill it with `LinkRow`s,
/// `SwitchRow`s and `GroupItem`s.
struct RowGroup<Content: View>: View {
    private let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        VStack(spacing: FloodlitSpacing.xxSmall) { content }
            .frame(maxWidth: .infinity)
            .ownHeight()
            .clipShape(RoundedRectangle(cornerRadius: FloodlitRadius.xLarge))
            .environment(\.isInsideCard, true)
    }
}

/// A row of a `RowGroup` with free content, for what is neither a link nor a switch.
struct GroupItem<Content: View>: View {
    private let content: Content

    init(@ViewBuilder content: () -> Content) {
        self.content = content()
    }

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.medium) { content }
            .foregroundStyle(FloodlitColors.text.color)
            .modifier(GroupRowSurface())
    }
}

/// The padding, height and fill every row of a group shares.
private struct GroupRowSurface: ViewModifier {
    var fill: ColorToken = FloodlitColors.surface

    func body(content: Content) -> some View {
        content
            .padding(.horizontal, FloodlitSpacing.large)
            .padding(.vertical, FloodlitSpacing.medium)
            .frame(maxWidth: .infinity, minHeight: 64, alignment: .leading)
            .background(fill.color)
    }
}

/// A row that opens another page: an icon, what it is, what it says now, a short status, and an arrow.
///
/// `isCritical` is for something that cannot be undone; its words must say so too. With `.disabled(true)` it turns
/// grey. To open a route of the app, use `LinkRowLabel` in a `NavigationLink` instead.
struct LinkRow: View {
    private let label: LinkRowLabel
    private let action: () -> Void

    init(
        _ title: String, subtitle: String? = nil, icon: StrideGlyph? = nil, status: StatusPill? = nil,
        isCritical: Bool = false, isSelected: Bool = false, action: @escaping () -> Void
    ) {
        label = LinkRowLabel(
            title, subtitle: subtitle, icon: icon, status: status, isCritical: isCritical, isSelected: isSelected)
        self.action = action
    }

    var body: some View {
        Button(action: action) { label }
            .buttonStyle(.floodlitPress)
    }
}

/// What a `LinkRow` looks like, as the label of a link:
///
///     NavigationLink(value: Route.connections) { LinkRowLabel("Connections", icon: .brand(.watch)) }
///         .buttonStyle(.floodlitPress)
///
/// `isSelected` is for a list beside its open page, as on iPad: the row is filled, has a bar at its start and is
/// announced as selected.
struct LinkRowLabel: View {
    @Environment(\.isEnabled) private var isEnabled

    private let title: String
    private let subtitle: String?
    private let icon: StrideGlyph?
    private let status: StatusPill?
    private let isCritical: Bool
    private let isSelected: Bool

    init(
        _ title: String, subtitle: String? = nil, icon: StrideGlyph? = nil, status: StatusPill? = nil,
        isCritical: Bool = false, isSelected: Bool = false
    ) {
        self.title = title
        self.subtitle = subtitle
        self.icon = icon
        self.status = status
        self.isCritical = isCritical
        self.isSelected = isSelected
    }

    var body: some View {
        HStack(spacing: FloodlitSpacing.large) {
            SideBySide(alignment: .center, spacing: FloodlitSpacing.large) {
                if let icon {
                    IconTile(icon: icon, tint: tint)
                }
                RowText(title: title, subtitle: subtitle, color: titleColor, quietColor: quietColor)
                    .frame(maxWidth: .infinity, alignment: .leading)
                status
            }
            GlyphImage(.system("chevron.forward"), size: 14)
                .foregroundStyle(quietColor.color)
        }
        .modifier(GroupRowSurface(fill: isSelected ? FloodlitColors.accentContainer : FloodlitColors.surface))
        .overlay(alignment: .leading) {
            if isSelected {
                Capsule(style: .circular)
                    .fill(FloodlitColors.onAccentContainer.color)
                    .frame(width: 4)
                    .padding(.vertical, FloodlitSpacing.medium)
                    .padding(.leading, FloodlitSpacing.xSmall)
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }

    private var quietColor: ColorToken {
        isSelected ? FloodlitColors.onAccentContainer : FloodlitColors.textMuted
    }

    private var tint: ColorToken {
        guard isEnabled else { return FloodlitColors.textMuted }
        if isSelected { return FloodlitColors.onAccentContainer }
        return isCritical ? StrideTone.critical.textColor : FloodlitColors.action
    }

    private var titleColor: ColorToken {
        guard isEnabled else { return FloodlitColors.textMuted }
        if isSelected { return FloodlitColors.onAccentContainer }
        return isCritical ? StrideTone.critical.textColor : FloodlitColors.text
    }
}

/// A setting that is on or off, with the system's switch. VoiceOver reads title, subtitle and state as one.
struct SwitchRow: View {
    private let title: String
    private let subtitle: String?
    private let isOn: Binding<Bool>

    init(_ title: String, subtitle: String? = nil, isOn: Binding<Bool>) {
        self.title = title
        self.subtitle = subtitle
        self.isOn = isOn
    }

    var body: some View {
        Toggle(isOn: isOn) {
            RowText(title: title, subtitle: subtitle, color: FloodlitColors.text)
        }
        .tint(FloodlitColors.action.color)
        .modifier(GroupRowSurface())
    }
}

/// An icon on a small tinted square, as `LinkRow` shows it.
struct IconTile: View {
    let icon: StrideGlyph
    var tint: ColorToken = FloodlitColors.action

    var body: some View {
        GlyphImage(icon, size: 22)
            .foregroundStyle(tint.color)
            .padding(FloodlitSpacing.small)
            .background(tint.color.opacity(0.14), in: RoundedRectangle(cornerRadius: FloodlitRadius.medium))
    }
}

private struct RowText: View {
    let title: String
    let subtitle: String?
    let color: ColorToken
    var quietColor: ColorToken = FloodlitColors.textMuted

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
            Text(title)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle(color.color)
            if let subtitle {
                UnitText(subtitle)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(quietColor.color)
            }
        }
        .multilineTextAlignment(.leading)
    }
}

/// The runner's initials in a circle, for a page or a row about them. It is a picture, letters included, and grows
/// with Dynamic Type as the icons do. VoiceOver skips it: put it in the same element as the name.
struct Avatar: View {
    private let initials: String
    @ScaledMetric private var diameter: CGFloat
    private let letters: TypeStep

    init(name: String, size: CGFloat = 40) {
        initials = Self.initials(of: name)
        _diameter = ScaledMetric(wrappedValue: size, relativeTo: .largeTitle)
        letters = TypeStep(size: size * 0.38, lineHeight: size * 0.5, textStyle: .largeTitle)
    }

    /// The first letters of the first two words, or "?" without a name.
    static func initials(of name: String) -> String {
        let letters = name.split(whereSeparator: \.isWhitespace).prefix(2).compactMap(\.first)
        return letters.isEmpty ? "?" : String(letters).uppercased()
    }

    /// How much smaller letters `width` wide are drawn, so that they stay inside a circle of `diameter`.
    static func shrink(lettersOf width: CGFloat, in diameter: CGFloat) -> CGFloat {
        min(1, (diameter - 2 * FloodlitSpacing.xSmall) / max(width, 1))
    }

    var body: some View {
        // Drawn, not laid out as a text: the accessibility audit finds a text even when it is hidden, and refuses that
        // one this small grows only as much as the icons do.
        Canvas { context, size in
            // `resolve` takes a Text, so the canvas picks the Bold Text face itself.
            let font = StrideFont.body(letters, weight: .semiBold).font(for: context.environment.legibilityWeight)
            let text = context.resolve(
                Text(initials).font(font).foregroundStyle(FloodlitColors.onAccentContainer.color))
            // Offered far more than the circle, or letters too wide for it would wrap instead of shrink.
            let natural = text.measure(in: CGSize(width: size.width * 10, height: size.height * 10))
            let scale = Self.shrink(lettersOf: natural.width, in: size.width)
            context.translateBy(x: size.width / 2, y: size.height / 2)
            context.scaleBy(x: scale, y: scale)
            context.draw(text, at: .zero, anchor: .center)
        }
        .frame(width: diameter, height: diameter)
        .background(FloodlitColors.accentContainer.color, in: Circle())
        .accessibilityHidden(true)
    }
}

/// A short status in words, with a dot in its tone: "Fresh", "On", "Moved".
struct StatusPill: View {
    let text: String
    var tone: StrideTone = .neutral

    @ScaledMetric(relativeTo: .caption) private var dot: CGFloat = 8

    var body: some View {
        HStack(spacing: FloodlitSpacing.xSmall) {
            Circle()
                .fill(tone.textColor.color)
                .frame(width: dot, height: dot)
                .accessibilityHidden(true)
            Text(text)
                .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                .foregroundStyle(FloodlitColors.text.color)
        }
        .padding(.horizontal, FloodlitSpacing.medium)
        .padding(.vertical, FloodlitSpacing.xSmall)
        .background(tone.textColor.color.opacity(0.16), in: Capsule(style: .circular))
        .accessibilityElement(children: .combine)
    }
}

/// Something to know or to do: an icon, a `title` that says it in words, why, and the way on (`actions`, as
/// `StrideButton`s of kind `.text`). The `tone` only tints it.
struct NoticeCard<Actions: View>: View {
    private let title: String
    private let text: String
    private let icon: StrideGlyph
    private let tone: StrideTone
    private let actions: Actions

    init(
        title: String, text: String, icon: StrideGlyph, tone: StrideTone = .caution,
        @ViewBuilder actions: () -> Actions = { EmptyView() }
    ) {
        self.title = title
        self.text = text
        self.icon = icon
        self.tone = tone
        self.actions = actions()
    }

    var body: some View {
        SideBySide(spacing: FloodlitSpacing.large) {
            GlyphImage(icon)
                .foregroundStyle(tone.textColor.color)
            VStack(alignment: .leading, spacing: FloodlitSpacing.small) {
                Text(title)
                    .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                    .accessibilityAddTraits(.isHeader)
                UnitText(text)
                    .font(StrideFont.body(TypeScale.small))
                if Actions.self != EmptyView.self {
                    // The words of a text button line up with the text above it.
                    FlowRows(spacing: FloodlitSpacing.small) { actions }
                        .padding(.leading, -FloodlitSpacing.medium)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .foregroundStyle(FloodlitColors.text.color)
        .padding(FloodlitSpacing.large)
        .frame(maxWidth: .infinity, alignment: .leading)
        .ownHeight()
        .background {
            RoundedRectangle(cornerRadius: FloodlitRadius.xLarge)
                .fill(FloodlitColors.surface.color)
                .overlay {
                    RoundedRectangle(cornerRadius: FloodlitRadius.xLarge)
                        .fill(tone.markColor.color.opacity(0.1))
                }
        }
        .environment(\.isInsideCard, true)
    }
}
