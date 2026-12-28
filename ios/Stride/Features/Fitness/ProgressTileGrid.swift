import StrideEngine
import SwiftUI

/// Metric tiles in rows (docs/design/progress.md §2, Columns). The column count follows the `width` the grid is given
/// (after the sidebar, or beside a metric page on iPad), and a short group takes fewer, wider tiles, so that no row is
/// left with a hole. Tiles in a row are equally high. Not lazy: every tile stays drawn and in the accessibility tree at
/// every text size.
struct ProgressTileGrid: View {
    let tiles: [MetricTile]
    let model: ProgressModel
    let action: MetricTileAction
    let width: CGFloat
    /// Marks the tile whose page is shown beside the hub.
    var showsSelection = false
    /// The tile of a page beside the metrics, after them.
    var extra: ExtraTile?

    private enum Item: Identifiable {
        case metric(MetricTile)
        case extra(ExtraTile)

        var id: String {
            switch self {
            case .metric(let tile): tile.id.rawValue
            case .extra(let tile): tile.page.rawValue
            }
        }
    }

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    /// Widths (points) where the grid gains a column.
    static let mediumWidth: CGFloat = 600
    static let expandedWidth: CGFloat = 840
    private static let spacing = FloodlitSpacing.medium

    /// Columns for a `width`; one at the accessibility text sizes.
    static func columns(width: CGFloat, oneColumn: Bool) -> Int {
        if oneColumn {
            return 1
        }
        if width < mediumWidth {
            return 2
        }
        return width < expandedWidth ? 3 : 4
    }

    /// Columns for a group of `count` tiles where `available` fit (Android `groupColumns`).
    static func groupColumns(_ count: Int, available: Int) -> Int {
        if count <= available {
            return max(count, 1)
        }
        // One tile alone in the last row: one column less shares the tiles out better.
        return available > 2 && count % available == 1 ? available - 1 : available
    }

    var body: some View {
        let available = Self.columns(width: width, oneColumn: dynamicTypeSize.isAccessibilitySize)
        let items = tiles.map(Item.metric) + [extra].compactMap { $0 }.map(Item.extra)
        let perRow = Self.groupColumns(items.count, available: available)
        VStack(alignment: .leading, spacing: Self.spacing) {
            ForEach(Array(stride(from: 0, to: items.count, by: perRow)), id: \.self) { start in
                row(items[start..<min(start + perRow, items.count)], perRow: perRow, available: available)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    /// One row; its last tile takes what is left of it.
    private func row(_ members: ArraySlice<Item>, perRow: Int, available: Int) -> some View {
        let cell = max((width - Self.spacing * CGFloat(perRow - 1)) / CGFloat(perRow), 0)
        return HStack(spacing: Self.spacing) {
            ForEach(members) { item in
                let isLast = item.id == members.last?.id
                // It has more than one column to itself.
                let isWide = isLast && (members.count < perRow || (perRow == 1 && available > 1))
                control(item, isWide: isWide)
                    .frame(minWidth: isLast ? 0 : cell, maxWidth: isLast ? .infinity : cell)
            }
        }
        .ownHeight()
    }

    @ViewBuilder private func control(_ item: Item, isWide: Bool) -> some View {
        switch item {
        case .metric(let tile): control(tile, isWide: isWide)
        case .extra(let tile): ExtraTileLink(tile: tile, isWide: isWide)
        }
    }

    private func control(_ tile: MetricTile, isWide: Bool) -> some View {
        let text = model.formatter.tileText(tile)
        let isSelected = showsSelection && model.selected == tile.id
        return MetricControl(id: tile.id, spoken: text.spoken, action: action, isSelected: isSelected) {
            MetricTileView(
                tile: tile, text: text, line: model.line(tile.id), isWide: isWide, isSelected: isSelected)
        }
    }
}
