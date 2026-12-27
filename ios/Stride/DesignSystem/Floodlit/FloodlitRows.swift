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
    func body(content: Content) -> some View {
        content
            .padding(.horizontal, FloodlitSpacing.large)
            .padding(.vertical, FloodlitSpacing.medium)
            .frame(maxWidth: .infinity, minHeight: 64, alignment: .leading)
            .background(FloodlitColors.surface.color)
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
        isCritical: Bool = false, action: @escaping () -> Void
    ) {
        label = LinkRowLabel(title, subtitle: subtitle, icon: icon, status: status, isCritical: isCritical)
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
struct LinkRowLabel: View {
    @Environment(\.isEnabled) private var isEnabled

    private let title: String
    private let subtitle: String?
    private let icon: StrideGlyph?
    private let status: StatusPill?
    private let isCritical: Bool

    init(
        _ title: String, subtitle: String? = nil, icon: StrideGlyph? = nil, status: StatusPill? = nil,
        isCritical: Bool = false
    ) {
        self.title = title
        self.subtitle = subtitle
        self.icon = icon
        self.status = status
        self.isCritical = isCritical
    }

    var body: some View {
        HStack(spacing: FloodlitSpacing.large) {
            SideBySide(alignment: .center, spacing: FloodlitSpacing.large) {
                if let icon {
                    IconTile(icon: icon, tint: tint)
                }
                RowText(title: title, subtitle: subtitle, color: titleColor)
                    .frame(maxWidth: .infinity, alignment: .leading)
                status
            }
            GlyphImage(.system("chevron.forward"), size: 14)
                .foregroundStyle(FloodlitColors.textMuted.color)
        }
        .modifier(GroupRowSurface())
        .accessibilityElement(children: .combine)
    }

    private var tint: ColorToken {
        guard isEnabled else { return FloodlitColors.textMuted }
        return isCritical ? StrideTone.critical.textColor : FloodlitColors.action
    }

    private var titleColor: ColorToken {
        guard isEnabled else { return FloodlitColors.textMuted }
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

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
            Text(title)
                .font(StrideFont.body(TypeScale.medium, weight: .semiBold))
                .foregroundStyle(color.color)
            if let subtitle {
                UnitText(subtitle)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
            }
        }
        .multilineTextAlignment(.leading)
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
