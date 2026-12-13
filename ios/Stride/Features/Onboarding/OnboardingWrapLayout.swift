import SwiftUI

/// Lays its children out in one row while they fit at their ideal widths, otherwise one per line, each child keeping
/// its identity at every text size. `ViewThatFits` swaps between two copies of the children instead, and the
/// accessibility audit reads a copy that disappears as the text grows as "Dynamic Type partially unsupported".
struct OnboardingWrapLayout: Layout {
    var spacing: CGFloat
    /// In one row, the last child sits at the trailing edge (Back on the left, Continue on the right; Get started
    /// alone on the right).
    var spreads = false

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let width = proposal.width ?? .infinity
        let ideals = subviews.map { $0.sizeThatFits(.unspecified) }
        if fitsInRow(ideals, width: width) {
            let totalWidth = spreads && width.isFinite ? width : rowWidth(of: ideals)
            return CGSize(width: totalWidth, height: ideals.map(\.height).max() ?? 0)
        }
        let column = subviews.map { $0.sizeThatFits(ProposedViewSize(width: width, height: nil)) }
        let gaps = spacing * CGFloat(max(column.count - 1, 0))
        return CGSize(width: column.map(\.width).max() ?? 0, height: column.map(\.height).reduce(0, +) + gaps)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let ideals = subviews.map { $0.sizeThatFits(.unspecified) }
        if fitsInRow(ideals, width: bounds.width) {
            var xPos = bounds.minX
            for (index, subview) in subviews.enumerated() {
                let size = ideals[index]
                if spreads, index == subviews.count - 1 { xPos = bounds.maxX - size.width }
                subview.place(at: CGPoint(x: xPos, y: bounds.minY), proposal: ProposedViewSize(size))
                xPos += size.width + spacing
            }
            return
        }
        var yPos = bounds.minY
        for subview in subviews {
            let size = subview.sizeThatFits(ProposedViewSize(width: bounds.width, height: nil))
            subview.place(at: CGPoint(x: bounds.minX, y: yPos), proposal: ProposedViewSize(size))
            yPos += size.height + spacing
        }
    }

    private func rowWidth(of sizes: [CGSize]) -> CGFloat {
        sizes.map(\.width).reduce(0, +) + spacing * CGFloat(max(sizes.count - 1, 0))
    }

    private func fitsInRow(_ sizes: [CGSize], width: CGFloat) -> Bool {
        rowWidth(of: sizes) <= width
    }
}
