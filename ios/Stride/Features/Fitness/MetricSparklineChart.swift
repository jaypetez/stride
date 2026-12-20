import StrideEngine
import SwiftUI

// Chart geometry for the Progress tiles (ADR 0012): the engine's sparkline points scaled to the tile's frame. The
// points come from the engine; nothing here computes a training number.

/// A tile's sparkline (docs/design/progress.md §1): the engine's 28 daily or 8 weekly points as a 2 pt line in the
/// tone's colour with a 3 pt dot on the last point; no axes, labels, grid or fill. A day without data is a gap.
/// Decorative: the tile's spoken label carries the numbers.
struct MetricSparkline: View {
    let points: [MetricSeriesPoint]
    let color: Color

    private var values: [Double?] { points.map(\.value) }

    var body: some View {
        ZStack {
            SparklineShape(values: values)
                .stroke(color, style: StrokeStyle(lineWidth: SparklineStyle.line, lineCap: .round, lineJoin: .round))
            SparklineDot(values: values)
                .fill(color)
        }
        .frame(maxWidth: .infinity)
        .frame(height: Spacing.step8)
        .accessibilityHidden(true)
    }
}

/// Stroke and dot sizes (points, not training numbers).
enum SparklineStyle {
    static let line: CGFloat = 2
    static let dot: CGFloat = 3
}

/// Where each value sits in a frame: evenly spaced across, scaled between the lowest and highest value (centred when
/// they are equal), inset so the stroke and the dot stay inside.
struct SparklineGeometry {
    let values: [Double?]
    let rect: CGRect

    private var inset: CGFloat { SparklineStyle.dot }

    func point(at index: Int) -> CGPoint? {
        guard values.indices.contains(index), let value = values[index] else { return nil }
        let present = values.compactMap { $0 }
        guard let low = present.min(), let high = present.max() else { return nil }
        let width = rect.width - inset * 2
        let height = rect.height - inset * 2
        let step = values.count > 1 ? width / CGFloat(values.count - 1) : 0
        let xPos = rect.minX + inset + step * CGFloat(index)
        let share = high > low ? (value - low) / (high - low) : 0.5
        let yPos = rect.maxY - inset - height * CGFloat(share)
        return CGPoint(x: xPos, y: yPos)
    }

    /// The last point with a value.
    var lastPoint: CGPoint? {
        guard let index = values.lastIndex(where: { $0 != nil }) else { return nil }
        return point(at: index)
    }
}

/// The line, broken where a value is missing.
struct SparklineShape: Shape {
    let values: [Double?]

    func path(in rect: CGRect) -> Path {
        let geometry = SparklineGeometry(values: values, rect: rect)
        var path = Path()
        var drawing = false
        for index in values.indices {
            guard let point = geometry.point(at: index) else {
                drawing = false
                continue
            }
            if drawing {
                path.addLine(to: point)
            } else {
                path.move(to: point)
                drawing = true
            }
        }
        return path
    }
}

/// The dot on the last point.
struct SparklineDot: Shape {
    let values: [Double?]

    func path(in rect: CGRect) -> Path {
        guard let last = SparklineGeometry(values: values, rect: rect).lastPoint else { return Path() }
        let radius = SparklineStyle.dot / 2
        return Path(ellipseIn: CGRect(x: last.x - radius, y: last.y - radius, width: radius * 2, height: radius * 2))
    }
}
