import StrideEngine
import SwiftUI

/// Accessibility identifiers of the Progress hub and the metric pages (docs/design/progress.md), shared with the UI
/// tests and the Maestro flows.
enum ProgressID {
    static let hub = "progress.hub"
    static let loading = "progress.loading"
    static let retry = "progress.retry"
    /// The Overview / Runs / Records switch (NAV-032); its segments are `ProgressSection.segmentID`.
    static let progressSwitch = "progress.switch"

    static func tile(_ id: MetricId) -> String { "progress.tile.\(id.rawValue)" }
    static func group(_ group: MetricGroup) -> String { "progress.group.\(group.rawValue)" }
    static func page(_ id: MetricId) -> String { "metric.\(id.rawValue)" }
    static func range(_ id: MetricId, _ range: MetricRange) -> String {
        "metric.\(id.rawValue).range.\(range.rawValue)"
    }
    static func chart(_ id: MetricId) -> String { "metric.\(id.rawValue).chart" }
    static func methods(_ id: MetricId) -> String { "metric.\(id.rawValue).methods" }
    static func askCoach(_ id: MetricId) -> String { "metric.\(id.rawValue).askCoach" }
    static func related(_ id: MetricId) -> String { "metric.\(id.rawValue).related" }
}

extension MetricTone {
    /// The status word's colour (docs/design/progress.md, Tones).
    var textColor: ColorToken {
        switch self {
        case .neutral: BrandColors.text
        case .accent: BrandColors.accentText
        case .accent2: BrandColors.accent2Text
        case .warn: BrandColors.warnText
        case .danger: BrandColors.dangerText
        }
    }

    /// The sparkline's colour: the word's, but muted for the neutral tone.
    var lineColor: ColorToken {
        self == .neutral ? BrandColors.textMuted : textColor
    }
}

/// How a tile opens its metric: pushed on the stack (iPhone, a narrow iPad window), or shown beside the hub.
enum MetricTileAction {
    case push
    case select((MetricId) -> Void)
}

/// One Progress tile as a control (docs/design/progress.md §1): a single button with one spoken label (name, value,
/// status, change) that opens the metric's page; nothing inside it is focusable on its own.
struct MetricTileControl: View {
    let tile: MetricTile
    let formatter: MetricFormatter
    let action: MetricTileAction
    var isSelected = false

    var body: some View {
        let text = formatter.tileText(tile)
        control
            .buttonStyle(MetricTileButtonStyle())
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(text.spoken)
            .accessibilityHint(ProgressText.opensDetails)
            .accessibilityAddTraits(isSelected ? [.isButton, .isSelected] : .isButton)
            .accessibilityIdentifier(ProgressID.tile(tile.id))
    }

    @ViewBuilder private var control: some View {
        switch action {
        case .push:
            NavigationLink(value: Route.metric(id: tile.id.rawValue)) {
                MetricTileView(tile: tile, formatter: formatter, isSelected: isSelected)
            }
        case .select(let select):
            Button {
                select(tile.id)
            } label: {
                MetricTileView(tile: tile, formatter: formatter, isSelected: isSelected)
            }
        }
    }
}

/// The tile's press feedback: the resting background stays `surface`; the content dims while pressed.
private struct MetricTileButtonStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .opacity(configuration.isPressed ? MetricTileStyle.pressedOpacity : 1)
    }
}

/// Tile styling (points and opacity, not training numbers).
enum MetricTileStyle {
    static let pressedOpacity = 0.7
    static let selectedBorder: CGFloat = 2
    static let chevron = "›"
}

/// A tile's face: name and ›, the value with its unit, the status word in its tone, the change in words and the
/// sparkline; or the engine's empty reason in their place.
struct MetricTileView: View {
    let tile: MetricTile
    let formatter: MetricFormatter
    var isSelected = false

    var body: some View {
        let text = formatter.tileText(tile)
        VStack(alignment: .leading, spacing: Spacing.step1) {
            HStack(alignment: .firstTextBaseline, spacing: Spacing.step2) {
                Text(text.name)
                    .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                    .foregroundStyle(BrandColors.textMuted.color)
                    .frame(maxWidth: .infinity, alignment: .leading)
                Text(MetricTileStyle.chevron)
                    .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                    .foregroundStyle(BrandColors.textMuted.color)
            }
            .padding(.bottom, Spacing.step1)
            if let empty = text.empty {
                Text(empty)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(BrandColors.textMuted.color)
            } else {
                MetricValueLine(value: text.value, valueFont: StrideFont.display(TypeScale.xxxLarge))
                if let status = text.status {
                    Text(status)
                        .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                        .foregroundStyle(tile.tone.textColor.color)
                }
                if let change = text.change {
                    Text(change.shown)
                        .font(StrideFont.body(TypeScale.xSmall))
                        .foregroundStyle(BrandColors.textMuted.color)
                }
                if tile.sparkline.contains(where: { $0.value != nil }) {
                    MetricSparkline(points: tile.sparkline, color: tile.tone.lineColor.color)
                        .padding(.top, Spacing.step3)
                }
            }
        }
        .multilineTextAlignment(.leading)
        .fixedSize(horizontal: false, vertical: true)
        .padding(Spacing.step5)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(BrandColors.surface.color, in: RoundedRectangle(cornerRadius: Radius.large))
        .overlay {
            RoundedRectangle(cornerRadius: Radius.large)
                .strokeBorder(
                    (isSelected ? BrandColors.focus : BrandColors.border).color,
                    lineWidth: isSelected ? MetricTileStyle.selectedBorder : 1)
        }
        .contentShape(RoundedRectangle(cornerRadius: Radius.large))
        // A pointer over the tile lifts it (IOS-060, as the range chips did).
        .hoverEffect(.highlight)
    }
}

/// The value in the display face with its unit after it in the muted body face; it wraps rather than truncates.
struct MetricValueLine: View {
    let value: MetricValueText?
    let valueFont: StrideFontStyle
    var unitFont = StrideFont.body(TypeScale.small)

    var body: some View {
        if let value {
            HStack(alignment: .lastTextBaseline, spacing: Spacing.step2) {
                Text(value.text)
                    .font(valueFont)
                    .foregroundStyle(BrandColors.text.color)
                if let unit = value.unit {
                    Text(unit)
                        .font(unitFont)
                        .foregroundStyle(BrandColors.textMuted.color)
                }
            }
        }
    }
}
