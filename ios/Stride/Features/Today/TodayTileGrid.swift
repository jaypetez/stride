import SwiftUI

/// Lays the wellness tiles out in rows of `columns` equal-width cells, top-aligned, every tile drawn and keeping its
/// identity at every text size. A `LazyVGrid` drops the cells that grow below the screen, and the accessibility
/// audit reads a tile that disappears as the text grows as "Dynamic Type partially unsupported".
struct TodayTileGrid: Layout {
    var columns: Int
    var spacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        var width = proposal.width ?? .infinity
        if !width.isFinite {
            let widest = subviews.map { $0.sizeThatFits(.unspecified).width }.max() ?? 0
            width = widest * CGFloat(perRow) + spacing * CGFloat(perRow - 1)
        }
        let heights = rowHeights(subviews, cellWidth: cellWidth(in: width))
        let gaps = spacing * CGFloat(max(heights.count - 1, 0))
        return CGSize(width: width, height: heights.reduce(0, +) + gaps)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let cell = cellWidth(in: bounds.width)
        let heights = rowHeights(subviews, cellWidth: cell)
        var yPos = bounds.minY
        for (row, height) in heights.enumerated() {
            for column in 0..<perRow {
                let index = row * perRow + column
                guard index < subviews.count else { break }
                let xPos = bounds.minX + CGFloat(column) * (cell + spacing)
                subviews[index].place(
                    at: CGPoint(x: xPos, y: yPos), proposal: ProposedViewSize(width: cell, height: nil))
            }
            yPos += height + spacing
        }
    }

    private var perRow: Int { max(columns, 1) }

    private func cellWidth(in width: CGFloat) -> CGFloat {
        max((width - spacing * CGFloat(perRow - 1)) / CGFloat(perRow), 0)
    }

    /// Each row's height: its tallest tile at the cell width.
    private func rowHeights(_ subviews: Subviews, cellWidth: CGFloat) -> [CGFloat] {
        stride(from: 0, to: subviews.count, by: perRow).map { start in
            subviews[start..<min(start + perRow, subviews.count)]
                .map { $0.sizeThatFits(ProposedViewSize(width: cellWidth, height: nil)).height }
                .max() ?? 0
        }
    }
}
