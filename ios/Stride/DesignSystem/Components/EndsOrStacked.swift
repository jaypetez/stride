import SwiftUI

/// Two views at the two ends of one line, on one baseline, or under each other where they do not fit beside each other.
/// Both keep their identity at every text size: `ViewThatFits` swaps between two copies instead, and the accessibility
/// audit then loses the text it grows ("Dynamic Type font sizes are partially unsupported", run 52244614723).
struct EndsOrStacked: Layout {
    /// The least gap between the two on one line.
    var spacing: CGFloat
    /// The gap between them under each other.
    var lineSpacing: CGFloat

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout Void) -> CGSize {
        if fits(proposal.width, subviews) {
            let sizes = subviews.map { $0.sizeThatFits(.unspecified) }
            let line = baseline(subviews)
            let below = zip(subviews, sizes).map { $1.height - $0.dimensions(in: .unspecified)[.firstTextBaseline] }
            let width = sizes.map(\.width).reduce(0, +) + gap(subviews)
            return CGSize(width: max(width, proposal.width ?? width), height: line + (below.max() ?? 0))
        }
        let sizes = subviews.map { $0.sizeThatFits(ProposedViewSize(width: proposal.width, height: nil)) }
        let height = sizes.map(\.height).reduce(0, +) + lineSpacing * CGFloat(max(subviews.count - 1, 0))
        return CGSize(width: proposal.width ?? sizes.map(\.width).max() ?? 0, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout Void) {
        if fits(bounds.width, subviews) {
            let line = baseline(subviews)
            for (index, view) in subviews.enumerated() {
                let own = view.dimensions(in: .unspecified)
                let left = index == 0 ? bounds.minX : bounds.maxX - own.width
                view.place(
                    at: CGPoint(x: left, y: bounds.minY + line - own[.firstTextBaseline]), proposal: .unspecified)
            }
            return
        }
        var top = bounds.minY
        let width = ProposedViewSize(width: bounds.width, height: nil)
        for view in subviews {
            view.place(at: CGPoint(x: bounds.minX, y: top), proposal: width)
            top += view.sizeThatFits(width).height + lineSpacing
        }
    }

    private func fits(_ width: CGFloat?, _ subviews: Subviews) -> Bool {
        guard let width else { return true }
        return subviews.map { $0.sizeThatFits(.unspecified).width }.reduce(0, +) + gap(subviews) <= width
    }

    private func gap(_ subviews: Subviews) -> CGFloat { subviews.count > 1 ? spacing : 0 }

    private func baseline(_ subviews: Subviews) -> CGFloat {
        subviews.map { $0.dimensions(in: .unspecified)[.firstTextBaseline] }.max() ?? 0
    }
}
