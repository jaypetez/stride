import StrideEngine
import SwiftUI

/// Accessibility identifiers of the Progress hub and the metric pages (docs/design/progress.md), shared with the UI
/// tests and the Maestro flows.
enum ProgressID {
    static let hub = "progress.hub"
    static let loading = "progress.loading"
    static let heroChart = "progress.hero.chart"
    /// The Overview / Runs / Records switch (NAV-032); its segments are `ProgressSection.segmentID`.
    static let progressSwitch = "progress.switch"

    static func tile(_ id: MetricId) -> String { "progress.tile.\(id.rawValue)" }
    static func group(_ group: MetricGroup) -> String { "progress.group.\(group.rawValue)" }
    static func page(_ id: MetricId) -> String { "metric.\(id.rawValue)" }
    static func range(_ page: String, _ range: MetricRange) -> String { "metric.\(page).range.\(range.rawValue)" }
    static func chart(_ id: MetricId) -> String { "metric.\(id.rawValue).chart" }
    static func methods(_ id: MetricId) -> String { "metric.\(id.rawValue).methods" }
    static func askCoach(_ id: MetricId) -> String { "metric.\(id.rawValue).askCoach" }
    static func seeRunningLoad(_ id: MetricId) -> String { "metric.\(id.rawValue).runningLoad" }
    static let week = "progress.week"

    static func tile(_ page: ExtraPage) -> String { "progress.tile.\(page.rawValue)" }
    static func page(_ page: ExtraPage) -> String { "metric.\(page.rawValue)" }
    static func chart(_ page: ExtraPage) -> String { "metric.\(page.rawValue).chart" }
    static func methods(_ page: ExtraPage) -> String { "metric.\(page.rawValue).methods" }
    static func askCoach(_ page: ExtraPage) -> String { "metric.\(page.rawValue).askCoach" }
    static func related(_ id: MetricId) -> String { "metric.\(id.rawValue).related" }
}

extension MetricTone {
    private var tone: StrideTone {
        switch self {
        case .neutral: .neutral
        case .accent: .accent
        case .accent2: .positive
        case .warn: .caution
        case .danger: .critical
        }
    }

    /// The status word's colour. "Fresh" is plain text: cyan words are for what can be pressed.
    var textColor: ColorToken {
        self == .neutral || self == .accent ? FloodlitColors.text : tone.textColor
    }

    /// The small line's colour.
    var lineColor: ColorToken { tone.markColor }
}

/// How a tile opens its metric: pushed on the stack (iPhone, a narrow iPad window), or shown beside the hub.
enum MetricTileAction {
    case push
    case select((MetricId) -> Void)
}

/// What opens a metric's page, a tile or one of the hero's numbers: a single button with one spoken label; nothing
/// inside it is focusable on its own.
struct MetricControl<Face: View>: View {
    let id: MetricId
    let spoken: String
    let action: MetricTileAction
    let isSelected: Bool
    private let face: Face

    init(
        id: MetricId, spoken: String, action: MetricTileAction, isSelected: Bool,
        @ViewBuilder face: () -> Face
    ) {
        self.id = id
        self.spoken = spoken
        self.action = action
        self.isSelected = isSelected
        self.face = face()
    }

    var body: some View {
        control
            .buttonStyle(.floodlitPress)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(spoken)
            .accessibilityHint(ProgressText.opensDetails)
            .accessibilityAddTraits(isSelected ? [.isButton, .isSelected] : .isButton)
            .accessibilityIdentifier(ProgressID.tile(id))
    }

    @ViewBuilder private var control: some View {
        switch action {
        case .push:
            NavigationLink(value: Route.metric(id: id.rawValue)) { face }
        case .select(let select):
            Button {
                select(id)
            } label: {
                face
            }
        }
    }
}

/// One metric's tile.
struct MetricTileView: View {
    let tile: MetricTile
    let text: MetricTileText
    let line: MetricLine?
    var isWide = false
    var isSelected = false

    var body: some View {
        // For a pace or a race time less is better, so up is faster.
        TileFace(
            words: TileWords(
                name: text.name, value: text.value?.text, unit: text.value?.unit, status: text.status,
                tone: tile.tone, detail: text.change?.shown, empty: text.empty),
            values: line?.values ?? [], normal: line?.normal,
            isInverted: tile.id == .racePrediction || tile.id == .trainingPaces, isWide: isWide,
            isSelected: isSelected)
    }
}

/// What a tile says.
struct TileWords: Equatable {
    let name: String
    var value: String?
    var unit: String?
    var status: String?
    var tone: MetricTone = .neutral
    /// The change, or what the value is part of.
    var detail: String?
    /// Why there is nothing to show, in place of all of it.
    var empty: String?
}

/// One Progress tile (docs/design/progress.md §1): the name, the value with its unit, the status word in its tone, the
/// change in words, and the small line over the runner's normal range; or why there is nothing to show. A wide tile has
/// the line beside the words.
struct TileFace: View {
    let words: TileWords
    let values: [Double?]
    var normal: ClosedRange<Double>?
    /// Less is better, so up is better.
    var isInverted = false
    var isWide = false
    var isSelected = false

    private var hasLine: Bool {
        words.empty == nil && values.contains { $0 != nil }
    }

    var body: some View {
        Group {
            if isWide {
                HStack(spacing: FloodlitSpacing.large) {
                    text
                    if hasLine {
                        sparkline(height: 56)
                    }
                }
            } else {
                VStack(alignment: .leading, spacing: FloodlitSpacing.medium) {
                    text
                    // The lines of a row sit on one level, however many lines of words are above them.
                    Spacer(minLength: 0)
                    if hasLine {
                        sparkline(height: 36)
                    }
                }
            }
        }
        .multilineTextAlignment(.leading)
        .padding(FloodlitSpacing.large)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(FloodlitColors.surface.color, in: RoundedRectangle(cornerRadius: FloodlitRadius.xLarge))
        .overlay {
            if isSelected {
                RoundedRectangle(cornerRadius: FloodlitRadius.xLarge)
                    .strokeBorder(BrandColors.focus.color, lineWidth: 2)
            }
        }
    }

    private var text: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xxSmall) {
            Text(words.name)
                .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                .foregroundStyle(FloodlitColors.textMuted.color)
                .padding(.bottom, FloodlitSpacing.xxSmall)
            if let empty = words.empty {
                Text(empty)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
            } else {
                if let value = words.value {
                    HeroNumber(value: value, unit: words.unit, size: .metric, animatesChanges: false)
                }
                if let status = words.status {
                    Text(status)
                        .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                        .foregroundStyle(words.tone.textColor.color)
                }
                if let detail = words.detail {
                    Text(detail)
                        .font(StrideFont.body(TypeScale.xSmall))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .ownHeight()
    }

    private func sparkline(height: CGFloat) -> some View {
        Sparkline(
            values: values, color: words.tone.lineColor, normal: normal, isInverted: isInverted, height: height)
    }
}

extension MetricLine {
    /// The runner's normal range, when there is one.
    var normal: ClosedRange<Double>? {
        guard let normalLow, let normalHigh, normalLow <= normalHigh else { return nil }
        return normalLow...normalHigh
    }
}
