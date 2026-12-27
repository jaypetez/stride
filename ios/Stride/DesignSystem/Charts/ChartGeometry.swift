import SwiftUI

// Chart geometry (ADR 0012): the only maths in the charts. It scales the engine's finished values to points on the
// screen and keeps labels apart; nothing here computes, rounds or formats a training number.

/// Turns a value into its place on a plot: 0 at the top edge, 1 at the bottom.
struct PlotScale: Equatable, Sendable {
    let low: Double
    let high: Double
    /// Larger values lower, e.g. a pace: faster is higher.
    let isInverted: Bool

    /// Covers every finite one of `values`. A single value sits in the middle.
    init(covering values: [Double], isInverted: Bool = false) {
        let finite = values.filter(\.isFinite)
        let least = finite.min() ?? 0
        let most = finite.max() ?? 1
        low = least < most ? least : least - 1
        high = least < most ? most : most + 1
        self.isInverted = isInverted
    }

    func place(of value: Double) -> CGFloat {
        let share = min(max((value - low) / (high - low), 0), 1)
        return CGFloat(isInverted ? share : 1 - share)
    }
}

/// Where the samples of a series lie: from edge to edge of a plot, or for bars (`inSlots`) in the middle of equal slots.
enum SamplePlaces {
    /// How far along the plot sample `index` of `count` is, 0 to 1. A lone sample sits in the middle.
    static func along(_ index: Int, of count: Int, inSlots: Bool = false) -> CGFloat {
        if inSlots {
            return (CGFloat(index) + 0.5) / CGFloat(max(count, 1))
        }
        return count > 1 ? CGFloat(index) / CGFloat(count - 1) : 0.5
    }

    /// The sample nearest to `share` of the way along.
    static func nearest(to share: CGFloat, of count: Int, inSlots: Bool = false) -> Int {
        guard count > 1 else { return 0 }
        let inside = min(max(share, 0), 1)
        if inSlots {
            return min(Int(inside * CGFloat(count)), count - 1)
        }
        return Int((inside * CGFloat(count - 1)).rounded())
    }

    /// The runs of samples without a gap in between; each is drawn as a line of its own.
    static func runs(_ places: [CGFloat?]) -> [Range<Int>] {
        var runs: [Range<Int>] = []
        var start: Int?
        for (index, place) in places.enumerated() {
            if place != nil {
                start = start ?? index
            } else if let first = start {
                runs.append(first..<index)
                start = nil
            }
        }
        if let first = start {
            runs.append(first..<places.count)
        }
        return runs
    }
}

/// A curve through every point that never overshoots one (monotone cubic, Fritsch-Carlson). It smooths nothing.
enum MonotoneCurve {
    /// The slope of the curve at each point. The points go from left to right.
    static func slopes(_ points: [CGPoint]) -> [CGFloat] {
        guard points.count > 1 else { return points.map { _ in 0 } }
        let steps = zip(points, points.dropFirst()).map { from, next in (next.y - from.y) / (next.x - from.x) }
        return points.indices.map { index in
            guard index > 0 else { return steps[0] }
            guard index < points.count - 1 else { return steps[index - 1] }
            let before = steps[index - 1]
            let after = steps[index]
            guard before * after > 0 else { return 0 }
            // The weighted harmonic mean keeps the curve monotone between two points.
            let left = points[index].x - points[index - 1].x
            let right = points[index + 1].x - points[index].x
            let leftWeight = 2 * right + left
            let rightWeight = right + 2 * left
            return (leftWeight + rightWeight) / (leftWeight / before + rightWeight / after)
        }
    }

    static func path(_ points: [CGPoint]) -> Path {
        var path = Path()
        guard let first = points.first else { return path }
        let tangents = Self.slopes(points)
        path.move(to: first)
        for index in points.indices.dropFirst() {
            let from = points[index - 1]
            let end = points[index]
            let third = (end.x - from.x) / 3
            path.addCurve(
                to: end, control1: CGPoint(x: from.x + third, y: from.y + tangents[index - 1] * third),
                control2: CGPoint(x: end.x - third, y: end.y - tangents[index] * third))
        }
        return path
    }
}

/// Finds room for labels.
enum LabelRoom {
    /// A label's place on its axis.
    struct Span: Equatable {
        let start: CGFloat
        let length: CGFloat

        func overlaps(_ other: Span, gap: CGFloat) -> Bool {
            start < other.start + other.length + gap && other.start < start + length + gap
        }
    }

    /// Which labels to draw so that none touch: the first, then the last, then those between that still fit.
    static func kept(_ spans: [Span], gap: CGFloat) -> Set<Int> {
        guard let last = spans.indices.last else { return [] }
        var kept: [Int] = []
        for index in [0, last] + Array(spans.indices.dropFirst().dropLast()) where !kept.contains(index) {
            if kept.allSatisfy({ !spans[$0].overlaps(spans[index], gap: gap) }) {
                kept.append(index)
            }
        }
        return Set(kept)
    }

    /// Moves label centres apart by at least `gap`, in their order, inside `range`. Returns them in the order given.
    static func spread(_ centres: [CGFloat], gap: CGFloat, in range: ClosedRange<CGFloat>) -> [CGFloat] {
        let order = centres.indices.sorted { centres[$0] < centres[$1] }
        var spread = centres
        var floor = range.lowerBound + gap / 2
        for index in order {
            spread[index] = max(spread[index], floor)
            floor = spread[index] + gap
        }
        var ceiling = range.upperBound - gap / 2
        for index in order.reversed() {
            spread[index] = min(spread[index], ceiling)
            ceiling = spread[index] - gap
        }
        return spread
    }

    /// The first corner of a box where no line runs through a label; the first corner if all are taken. `width` and
    /// `height` are the label's share of the plot, `top` and `bottom` the box's edges on it.
    static func clearCorner(
        top: CGFloat, bottom: CGFloat, label: CGSize, lines: [[CGFloat?]]
    ) -> UnitPoint {
        let corners: [UnitPoint] = [.topLeading, .bottomLeading, .topTrailing, .bottomTrailing]
        let clear = corners.first { corner in
            let labelTop = corner.y == 0 ? top : bottom - label.height
            return lines.allSatisfy { line in
                let reach = SamplePlaces.nearest(to: label.width, of: line.count)
                let samples = corner.x == 0 ? line.prefix(reach + 1) : line.suffix(reach + 1)
                return samples.allSatisfy { place in
                    guard let place else { return true }
                    return place < labelTop || place > labelTop + label.height
                }
            }
        }
        return clear ?? .topLeading
    }
}

extension Path {
    /// Adds an upright bar that leans like `LeanShape`. `left` is its foot, on `base`; bars on the same base all lean
    /// alike, however high they are.
    mutating func addLeanBar(left: CGFloat, width: CGFloat, top: CGFloat, base: CGFloat) {
        let lean = (base - top) * LeanShape.shift
        move(to: CGPoint(x: left + lean, y: top))
        addLine(to: CGPoint(x: left + width + lean, y: top))
        addLine(to: CGPoint(x: left + width, y: base))
        addLine(to: CGPoint(x: left, y: base))
        closeSubpath()
    }
}

/// Where a row of upright bars stands.
struct BarSlot: Equatable {
    let left: CGFloat
    let width: CGFloat
}

/// The widths of a `StepBars` chart: each step by its share of the time, but never too thin to see.
enum StepBarGeometry {
    /// From this many steps on the gaps get narrow.
    private static let many = 20

    static func slots(seconds: [Double], in size: CGSize) -> [BarSlot] {
        let times = seconds.map { max($0, 0) }
        let total = times.reduce(0, +)
        guard total > 0 else { return [] }
        let gap: CGFloat = times.count > many ? 1 : 3
        let sliver = min(3, size.width / CGFloat(times.count * 4))
        let taken = size.height * LeanShape.shift + gap * CGFloat(times.count - 1) + sliver * CGFloat(times.count)
        let room = max(size.width - taken, 0)
        var left: CGFloat = 0
        return times.map { time in
            let slot = BarSlot(left: left, width: sliver + CGFloat(time / total) * room)
            left += slot.width + gap
            return slot
        }
    }
}
