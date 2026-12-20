import SwiftUI

/// Lays metric tiles out in rows (docs/design/progress.md §2, Columns): the column count follows the width the grid
/// itself is given (after the sidebar, or beside a metric page on iPad), 2 below 600 pt, 3 up to 839 and 4 from 840;
/// one at the accessibility text sizes. Tiles in a row stretch to the tallest. Not lazy: every tile stays drawn and
/// in the accessibility tree at every text size (as `TodayTileGrid`).
struct ProgressTileGrid: Layout {
    /// One column at the accessibility text sizes.
    var oneColumn: Bool
    var spacing: CGFloat = Spacing.step4

    /// Container widths (points) where the grid gains a column.
    static let mediumWidth: CGFloat = 600
    static let expandedWidth: CGFloat = 840

    /// Columns for a container `width`.
    static func columns(width: CGFloat, oneColumn: Bool) -> Int {
        if oneColumn {
            return 1
        }
        if width < mediumWidth {
            return 2
        }
        return width < expandedWidth ? 3 : 4
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        var width = proposal.width ?? .infinity
        if !width.isFinite {
            // No width offered (a scroll view measuring): two of the widest tiles side by side.
            let widest = subviews.map { $0.sizeThatFits(.unspecified).width }.max() ?? 0
            width = widest * 2 + spacing
        }
        let perRow = Self.columns(width: width, oneColumn: oneColumn)
        let heights = rowHeights(subviews, perRow: perRow, cellWidth: cellWidth(in: width, perRow: perRow))
        let gaps = spacing * CGFloat(max(heights.count - 1, 0))
        return CGSize(width: width, height: heights.reduce(0, +) + gaps)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let perRow = Self.columns(width: bounds.width, oneColumn: oneColumn)
        let cell = cellWidth(in: bounds.width, perRow: perRow)
        let heights = rowHeights(subviews, perRow: perRow, cellWidth: cell)
        var yPos = bounds.minY
        for (row, height) in heights.enumerated() {
            for column in 0..<perRow {
                let index = row * perRow + column
                guard index < subviews.count else { break }
                let xPos = bounds.minX + CGFloat(column) * (cell + spacing)
                subviews[index].place(
                    at: CGPoint(x: xPos, y: yPos), proposal: ProposedViewSize(width: cell, height: height))
            }
            yPos += height + spacing
        }
    }

    private func cellWidth(in width: CGFloat, perRow: Int) -> CGFloat {
        max((width - spacing * CGFloat(perRow - 1)) / CGFloat(perRow), 0)
    }

    /// Each row's height: its tallest tile at the cell width.
    private func rowHeights(_ subviews: Subviews, perRow: Int, cellWidth: CGFloat) -> [CGFloat] {
        stride(from: 0, to: subviews.count, by: perRow).map { start in
            subviews[start..<min(start + perRow, subviews.count)]
                .map { $0.sizeThatFits(ProposedViewSize(width: cellWidth, height: nil)).height }
                .max() ?? 0
        }
    }
}
