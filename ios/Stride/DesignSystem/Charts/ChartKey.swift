import SwiftUI

/// One entry of a chart's key: a piece of what is drawn, and its name.
struct ChartKeyItem: Hashable, Sendable {
    enum Swatch: Hashable, Sendable {
        case line(dash: [CGFloat], isFaint: Bool)
        case bar
        case band
        case limit
        case mark
    }

    let text: String
    let color: ColorToken
    let swatch: Swatch
}

/// The key under a chart. Each swatch is drawn as the thing it names, so the colour is never the only cue.
struct ChartKey: View {
    let items: [ChartKeyItem]

    @ScaledMetric(relativeTo: .caption) private var height: CGFloat = 12

    var body: some View {
        FlowRows(spacing: FloodlitSpacing.medium) {
            ForEach(items, id: \.self) { item in
                HStack(spacing: FloodlitSpacing.small) {
                    swatch(item)
                        .frame(width: height * 2, height: height)
                    UnitText(item.text)
                        .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                        .foregroundStyle(FloodlitColors.text.color)
                }
            }
        }
    }

    @ViewBuilder
    private func swatch(_ item: ChartKeyItem) -> some View {
        switch item.swatch {
        case .line(let dash, let isFaint):
            HorizontalLines(places: [0.5])
                .stroke(
                    item.color.color.opacity(isFaint ? 0.5 : 1), style: PlotStroke.line(dash: dash, isFaint: isFaint))
        case .bar:
            RoundedRectangle(cornerRadius: FloodlitRadius.small / 2).fill(item.color.color)
        case .band:
            RoundedRectangle(cornerRadius: FloodlitRadius.small / 2)
                .fill(item.color.color.opacity(PlotStroke.bandOpacity * 2))
        case .limit:
            HorizontalLines(places: [0.5]).stroke(item.color.color, style: PlotStroke.limit)
        case .mark:
            PlaceMark(along: 0.5, place: 0.5, radius: height / 2, isTriangle: true).fill(item.color.color)
        }
    }
}

/// The strokes of a plot and its key.
enum PlotStroke {
    static let bandOpacity = 0.16
    /// The outline of a picked bar.
    static let pickedBar: CGFloat = 2
    static let limit = StrokeStyle(lineWidth: 1.5, dash: [5, 4])

    static func line(dash: [CGFloat], isFaint: Bool) -> StrokeStyle {
        StrokeStyle(lineWidth: isFaint ? 1 : 2.5, lineCap: .round, lineJoin: .round, dash: dash)
    }

    static func glow(_ width: CGFloat) -> StrokeStyle {
        StrokeStyle(lineWidth: width, lineCap: .round, lineJoin: .round)
    }
}

/// Lines across a plot, each `places` of the way down it.
struct HorizontalLines: Shape {
    let places: [CGFloat]

    func path(in rect: CGRect) -> Path {
        var path = Path()
        for place in places {
            let height = rect.minY + place * rect.height
            path.move(to: CGPoint(x: rect.minX, y: height))
            path.addLine(to: CGPoint(x: rect.maxX, y: height))
        }
        return path
    }
}

/// A dot, or a triangle, `along` of the way across a plot and `place` of the way down it.
struct PlaceMark: Shape {
    let along: CGFloat
    let place: CGFloat
    let radius: CGFloat
    var isTriangle = false

    func path(in rect: CGRect) -> Path {
        let centre = CGPoint(x: rect.minX + along * rect.width, y: rect.minY + place * rect.height)
        guard isTriangle else {
            return Path(
                ellipseIn: CGRect(x: centre.x - radius, y: centre.y - radius, width: radius * 2, height: radius * 2))
        }
        var path = Path()
        path.move(to: CGPoint(x: centre.x, y: centre.y - radius))
        path.addLine(to: CGPoint(x: centre.x + radius, y: centre.y + radius * 0.8))
        path.addLine(to: CGPoint(x: centre.x - radius, y: centre.y + radius * 0.8))
        path.closeSubpath()
        return path
    }
}
