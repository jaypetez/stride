import StrideEngine
import SwiftUI

/// RACE-020: the days trained, with the weeks on plan when given, above a GitHub-style heatmap of daily load (Android
/// `CalendarCard`). Every count and level comes from the engine; this view only colours and places the cells.
struct TrainingCalendarCard: View {
    let card: CalendarCardModel
    /// Nil on the page whose headline says them.
    var weeks: MetricTileText?

    private var description: String {
        FitnessText.calendar(
            card, from: card.start.map(FitnessDates.shortDate) ?? "", until: card.end.map(FitnessDates.shortDate) ?? "")
    }

    /// The grid's own words (its month and weekday labels), so VoiceOver reads what the grid shows.
    private var gridLabels: String {
        FitnessText.calendarGrid(
            months: card.months.map { FitnessDates.month($0.month) }.joined(separator: ", "),
            days: [0, 2, 4].map { FitnessDates.weekday(row: $0) }.joined(separator: ", "))
    }

    var body: some View {
        FloodlitCard(title: FitnessText.calendarTitle) {
            SideBySide(spacing: FloodlitSpacing.medium) { tiles }
            // The grid and its colour key are one element: VoiceOver reads its description, months and key.
            VStack(alignment: .leading, spacing: Spacing.step3) {
                HeatmapGrid(card: card)
                HeatmapLegend()
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel("\(description) \(gridLabels) \(FitnessText.calendarKey)")
        }
        .accessibilityIdentifier(FitnessID.calendar)
    }

    @ViewBuilder private var tiles: some View {
        if let weeks, let value = weeks.value {
            FloodlitStatTile(
                label: weeks.name, value: value.text, unit: value.unit, spoken: value.spoken, caption: weeks.status)
        }
        FloodlitStatTile(
            label: FitnessText.daysTrained, value: "\(card.activeDays)",
            caption: FitnessText.inWeeks(card.weeks.count), icon: .brand(.calendar))
    }
}

/// Heatmap colours from Floodlit tokens: rest days on the empty track, load levels as mixes of the fitness
/// colour into the card surface (Android `calendarLevelColors`).
enum HeatmapColors {
    /// Share of the fitness colour for levels 1 to 4.
    private static let mix: [Double] = [0.3, 0.55, 0.8, 1]

    static func color(level: Int) -> Color {
        guard level > 0, mix.indices.contains(level - 1) else { return FloodlitColors.track.color }
        return FloodlitColors.surface.color.mix(with: ChartColors.fitness.color, by: mix[level - 1])
    }

    static let levels = 0...4
}

/// The 7-row grid (Monday first), one column per week, with month and weekday labels.
struct HeatmapGrid: View {
    let card: CalendarCardModel

    var body: some View {
        HeatmapLayout(columns: card.weeks.count) {
            ForEach(Array(card.weeks.enumerated()), id: \.offset) { column, week in
                ForEach(Array(week.days.enumerated()), id: \.offset) { row, day in
                    RoundedRectangle(cornerRadius: Radius.small / 2)
                        .fill(day.future ? Color.clear : HeatmapColors.color(level: day.level))
                        .layoutValue(key: HeatmapSlot.self, value: .cell(column: column, row: row))
                }
            }
            ForEach(Array(card.months.enumerated()), id: \.offset) { _, month in
                label(FitnessDates.month(month.month))
                    .layoutValue(key: HeatmapSlot.self, value: .month(column: month.weekIndex))
            }
            // Mon, Wed and Fri rows get a label (GitHub style).
            ForEach([0, 2, 4], id: \.self) { row in
                label(FitnessDates.weekday(row: row))
                    .layoutValue(key: HeatmapSlot.self, value: .weekday(row: row))
            }
        }
    }

    private func label(_ text: String) -> some View {
        Text(text)
            .font(StrideFont.body(TypeScale.xSmall))
            .foregroundStyle(FloodlitColors.textMuted.color)
            // The grid does not grow with the text, so larger names would lie over each other.
            .dynamicTypeSize(...DynamicTypeSize.xxLarge)
            .fixedSize()
    }
}

/// Where a heatmap subview goes.
enum HeatmapPosition: Sendable {
    case cell(column: Int, row: Int)
    case month(column: Int)
    case weekday(row: Int)
}

struct HeatmapSlot: LayoutValueKey {
    static let defaultValue = HeatmapPosition.cell(column: 0, row: 0)
}

/// Places the heatmap: square cells sized to fill the proposed width, month labels above their column, weekday
/// labels in a leading gutter. Layout geometry only.
struct HeatmapLayout: Layout {
    let columns: Int
    var gap: CGFloat = 3
    var gutter: CGFloat = 20
    /// Width when the parent proposes none (an unbounded scroll axis).
    var fallbackWidth: CGFloat = 320

    private func cellSize(width: CGFloat) -> CGFloat {
        let count = CGFloat(max(columns, 1))
        return max((width - gutter - gap * count) / count, 2)
    }

    private func monthRowHeight(_ subviews: Subviews) -> CGFloat {
        subviews.reduce(0) { tallest, subview in
            guard case .month = subview[HeatmapSlot.self] else { return tallest }
            return max(tallest, subview.sizeThatFits(.unspecified).height)
        }
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? fallbackWidth
        let cell = cellSize(width: width)
        return CGSize(width: width, height: monthRowHeight(subviews) + gap + cell * 7 + gap * 6)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let cell = cellSize(width: bounds.width)
        let top = bounds.minY + monthRowHeight(subviews) + gap
        let step = cell + gap
        func columnX(_ column: Int) -> CGFloat { bounds.minX + gutter + gap + CGFloat(column) * step }
        for subview in subviews {
            switch subview[HeatmapSlot.self] {
            case .cell(let column, let row):
                subview.place(
                    at: CGPoint(x: columnX(column), y: top + CGFloat(row) * step), anchor: .topLeading,
                    proposal: ProposedViewSize(width: cell, height: cell))
            case .month(let column):
                let width = subview.sizeThatFits(.unspecified).width
                let left = min(columnX(column), bounds.maxX - width)
                subview.place(
                    at: CGPoint(x: max(left, bounds.minX), y: bounds.minY), anchor: .topLeading,
                    proposal: .unspecified)
            case .weekday(let row):
                subview.place(
                    at: CGPoint(x: bounds.minX, y: top + CGFloat(row) * step + cell / 2), anchor: .leading,
                    proposal: .unspecified)
            }
        }
    }
}

/// "Less ▢▢▢▢▢ More": part of the heatmap's accessibility element, which reads `FitnessText.calendarKey`.
struct HeatmapLegend: View {
    var body: some View {
        HStack(spacing: Spacing.step2) {
            Text(FitnessText.less)
            ForEach(HeatmapColors.levels, id: \.self) { level in
                RoundedRectangle(cornerRadius: Radius.small / 2)
                    .fill(HeatmapColors.color(level: level))
                    .frame(width: Spacing.step4, height: Spacing.step4)
            }
            Text(FitnessText.more)
        }
        .font(StrideFont.body(TypeScale.xSmall))
        .foregroundStyle(FloodlitColors.textMuted.color)
    }
}
