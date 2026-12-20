import SwiftUI

/// Stat tiles in rows of equal-width cells: `maxColumns` a row, or fewer where the widest tile would not fit its cell
/// on one line, as in the narrow detail beside the Runs list, where "10.36" broke across two lines (IOS-060).
struct StatTileGrid: Layout {
    var maxColumns: Int
    var spacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        grid(subviews, width: proposal.width ?? .infinity)
            .sizeThatFits(proposal: proposal, subviews: subviews, cache: &cache)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        grid(subviews, width: bounds.width)
            .placeSubviews(in: bounds, proposal: proposal, subviews: subviews, cache: &cache)
    }

    private func grid(_ subviews: Subviews, width: CGFloat) -> FitnessCardGrid {
        let widest = subviews.map { $0.sizeThatFits(.unspecified).width }.max() ?? 0
        return FitnessCardGrid(
            columns: Self.columns(widest: widest, width: width, maxColumns: maxColumns, spacing: spacing),
            spacing: spacing)
    }

    /// The most columns, up to `maxColumns`, whose cells are at least `widest` wide; at least one.
    static func columns(widest: CGFloat, width: CGFloat, maxColumns: Int, spacing: CGFloat) -> Int {
        let fitting = (1...max(maxColumns, 1)).last { count in
            (width - spacing * CGFloat(count - 1)) / CGFloat(count) >= widest
        }
        return fitting ?? 1
    }
}
