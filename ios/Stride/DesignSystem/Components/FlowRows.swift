import SwiftUI

/// Chips or buttons that wrap onto as many lines as they need (Android `FlowRow`).
struct FlowRows: Layout {
    var spacing: CGFloat = Spacing.step3

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let rows = arrange(subviews, width: proposal.width ?? .infinity)
        let height = rows.map(\.height).reduce(0, +) + spacing * CGFloat(max(rows.count - 1, 0))
        let width = rows.map(\.width).max() ?? 0
        return CGSize(width: proposal.width ?? width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var top = bounds.minY
        for row in arrange(subviews, width: bounds.width) {
            var left = bounds.minX
            for index in row.indices {
                // Offered what it was measured with. Its measured size instead can leave the text in a chip a hair too
                // little room after the padding and the check mark are taken off, and then a word is cut.
                let offer = Self.offer(to: subviews[index], width: bounds.width)
                subviews[index].place(at: CGPoint(x: left, y: top), proposal: offer)
                let size = subviews[index].sizeThatFits(offer)
                left += size.width + spacing
            }
            top += row.height + spacing
        }
    }

    private struct Row {
        var indices: [Int] = []
        var width: CGFloat = 0
        var height: CGFloat = 0
    }

    /// The room a chip is offered: as much as it likes, but never wider than the row, so that a long label wraps
    /// instead of running off the screen.
    private static func offer(to subview: LayoutSubview, width: CGFloat) -> ProposedViewSize {
        guard width.isFinite, subview.sizeThatFits(.unspecified).width > width else { return .unspecified }
        return ProposedViewSize(width: width, height: nil)
    }

    private func arrange(_ subviews: Subviews, width: CGFloat) -> [Row] {
        var rows: [Row] = [Row()]
        for index in subviews.indices {
            let size = subviews[index].sizeThatFits(Self.offer(to: subviews[index], width: width))
            let needed = rows[rows.count - 1].indices.isEmpty ? size.width : size.width + spacing
            if rows[rows.count - 1].width + needed > width && !rows[rows.count - 1].indices.isEmpty {
                rows.append(Row())
            }
            let gap = rows[rows.count - 1].indices.isEmpty ? 0 : spacing
            rows[rows.count - 1].indices.append(index)
            rows[rows.count - 1].width += size.width + gap
            rows[rows.count - 1].height = max(rows[rows.count - 1].height, size.height)
        }
        return rows
    }
}
