import SwiftUI

/// Everything on a plot that does not follow the finger.
struct StillPlot: View, Equatable {
    let model: PlotModel
    let height: CGFloat

    nonisolated static func == (left: StillPlot, right: StillPlot) -> Bool {
        left.model == right.model && left.height == right.height
    }

    var body: some View {
        ZStack {
            ForEach(Array(model.bands.enumerated()), id: \.offset) { _, band in
                BandShape(top: band.top, bottom: band.bottom)
                    .fill(band.color.color.opacity(PlotStroke.bandOpacity))
            }
            HorizontalLines(places: model.grid).stroke(FloodlitColors.track.color.opacity(0.7), lineWidth: 1)
            if let zero = model.zero {
                HorizontalLines(places: [zero]).stroke(FloodlitColors.textMuted.color, lineWidth: 1.5)
            }
            ForEach(Array(model.rules.enumerated()), id: \.offset) { _, rule in
                HorizontalLines(places: [rule.place]).stroke(rule.color.color, style: PlotStroke.limit)
            }
            ChartEntry { progress in
                if model.hasBars {
                    ForEach(Array(model.lines.enumerated()), id: \.offset) { _, line in
                        SampleBars(places: line.places, share: progress).fill(line.color.color)
                    }
                } else {
                    ZStack {
                        lines(progress)
                        dots.opacity(progress)
                    }
                }
            }
            ForEach(Array(model.bands.enumerated()), id: \.offset) { _, band in
                bandName(band)
            }
        }
    }

    private func lines(_ progress: CGFloat) -> some View {
        let isAlone = model.lines.filter { !$0.isFaint }.count == 1
        return ForEach(Array(model.lines.enumerated()), id: \.offset) { _, line in
            let color = line.color.color
            if line.isFaint {
                CurveShape(places: line.places)
                    .trim(from: 0, to: progress)
                    .stroke(color.opacity(0.5), style: PlotStroke.line(dash: [], isFaint: true))
            } else {
                if isAlone {
                    let top = model.bands.isEmpty ? 0.22 : 0.1
                    CurveShape(places: line.places, isFilled: true)
                        .fill(
                            LinearGradient(
                                colors: [color.opacity(top), color.opacity(0)], startPoint: .top, endPoint: .bottom)
                        )
                        .opacity(progress)
                }
                let curve = CurveShape(places: line.places).trim(from: 0, to: progress)
                curve.stroke(color.opacity(0.08), style: PlotStroke.glow(10))
                curve.stroke(color.opacity(0.14), style: PlotStroke.glow(6))
                curve.stroke(color, style: PlotStroke.line(dash: line.dash, isFaint: false))
            }
        }
    }

    /// Samples between two gaps, the caller's marks, and each line's latest value.
    private var dots: some View {
        ZStack {
            ForEach(Array(model.lines.enumerated()), id: \.offset) { _, line in
                LoneSamples(places: line.places).fill(line.color.color)
            }
            ForEach(Array(model.marks.enumerated()), id: \.offset) { _, mark in
                RingedMark(
                    color: mark.color, along: SamplePlaces.along(mark.index, of: model.count), place: mark.place,
                    radius: 5, isTriangle: true)
            }
            ForEach(Array(model.lines.enumerated()), id: \.offset) { _, line in
                if !line.isFaint, let latest = line.latest, let place = line.places[latest] {
                    RingedMark(
                        color: line.color, along: SamplePlaces.along(latest, of: model.count), place: place, radius: 4)
                }
            }
        }
    }

    @ViewBuilder
    private func bandName(_ band: PlotModel.Band) -> some View {
        if let name = band.name {
            Text(name)
                .font(StrideFont.body(TypeScale.xSmall, weight: .semiBold))
                .foregroundStyle(FloodlitColors.text.color)
                .lineLimit(1)
                .padding(.horizontal, FloodlitSpacing.xSmall)
                .frame(
                    maxWidth: .infinity, minHeight: (band.bottom - band.top) * height,
                    maxHeight: (band.bottom - band.top) * height,
                    alignment: Alignment(
                        horizontal: band.corner.x == 0 ? .leading : .trailing,
                        vertical: band.corner.y == 0 ? .top : .bottom)
                )
                .offset(y: band.top * height)
                .frame(maxHeight: .infinity, alignment: .top)
        }
    }
}

/// The picked moment on the plot: a line down it and a larger dot on each series, or its bar in the text's
/// colour. A bar with others in front of it is outlined too: they can cover all of it.
struct PickedMoment: View {
    let model: PlotModel
    let index: Int

    /// A bar in front of another one keeps its own colour, or the part of the whole it shows would be gone.
    static func barColor(of series: Int, in model: PlotModel) -> ColorToken {
        series == 0 ? FloodlitColors.text : model.lines[series].color
    }

    /// The top of all the bars at each sample, whichever series is the highest there.
    static func tops(in model: PlotModel) -> [CGFloat?] {
        (0..<model.count).map { index in
            model.lines.compactMap { $0.places.indices.contains(index) ? $0.places[index] : nil }.min()
        }
    }

    var body: some View {
        ZStack {
            if model.hasBars {
                ForEach(Array(model.lines.enumerated()), id: \.offset) { series, line in
                    SampleBars(places: line.places, share: 1, only: index)
                        .fill(Self.barColor(of: series, in: model).color)
                }
                if model.lines.count > 1 {
                    SampleBars(places: Self.tops(in: model), share: 1, only: index)
                        .stroke(FloodlitColors.text.color, lineWidth: PlotStroke.pickedBar)
                }
            } else {
                moment(along: model.along(index))
            }
        }
        .allowsHitTesting(false)
    }

    @ViewBuilder
    private func moment(along: CGFloat) -> some View {
        VerticalLine(along: along).stroke(FloodlitColors.textMuted.color, lineWidth: 1.5)
        ForEach(Array(model.lines.enumerated()), id: \.offset) { _, line in
            if !line.isFaint, line.places.indices.contains(index), let place = line.places[index] {
                RingedMark(color: line.color, along: along, place: place, radius: 5)
            }
        }
    }
}

/// A dot or a triangle with a ring of the surface it lies on, so that it stands off the line.
private struct RingedMark: View {
    let color: ColorToken
    let along: CGFloat
    let place: CGFloat
    let radius: CGFloat
    var isTriangle = false

    @Environment(\.isInsideCard) private var isInsideCard

    var body: some View {
        let ring = isInsideCard ? FloodlitColors.surface : FloodlitColors.background
        ZStack {
            PlaceMark(along: along, place: place, radius: radius + 2, isTriangle: isTriangle).fill(ring.color)
            PlaceMark(along: along, place: place, radius: radius, isTriangle: isTriangle).fill(color.color)
        }
    }
}

/// A series' line, broken at its gaps; `isFilled` closes it down to the lower edge.
struct CurveShape: Shape {
    let places: [CGFloat?]
    var isFilled = false

    func path(in rect: CGRect) -> Path {
        var path = Path()
        for run in SamplePlaces.runs(places) where run.count > 1 {
            let points = run.map { index in
                CGPoint(
                    x: rect.minX + SamplePlaces.along(index, of: places.count) * rect.width,
                    y: rect.minY + (places[index] ?? 0) * rect.height)
            }
            var curve = MonotoneCurve.path(points)
            if isFilled, let first = points.first, let last = points.last {
                curve.addLine(to: CGPoint(x: last.x, y: rect.maxY))
                curve.addLine(to: CGPoint(x: first.x, y: rect.maxY))
                curve.closeSubpath()
            }
            path.addPath(curve)
        }
        return path
    }
}

/// Samples with a gap on both sides, which no line would show.
private struct LoneSamples: Shape {
    let places: [CGFloat?]

    func path(in rect: CGRect) -> Path {
        var path = Path()
        for run in SamplePlaces.runs(places) where run.count == 1 {
            guard let place = places[run.lowerBound] else { continue }
            let along = SamplePlaces.along(run.lowerBound, of: places.count)
            path.addPath(PlaceMark(along: along, place: place, radius: 2.5).path(in: rect))
        }
        return path
    }
}

/// Bars from the lower edge up to each sample, one to a slot. A week of nothing keeps a sliver, a gap has no bar.
private struct SampleBars: Shape {
    let places: [CGFloat?]
    /// How far the bars have grown.
    var share: CGFloat
    /// Draws this bar alone.
    var only: Int?

    var animatableData: CGFloat {
        get { share }
        set { share = newValue }
    }

    func path(in rect: CGRect) -> Path {
        var path = Path()
        let width = rect.width / CGFloat(max(places.count, 1)) * 0.68
        for (index, place) in places.enumerated() where only == nil || only == index {
            guard let place else { continue }
            let height = max((1 - place) * rect.height * share, 2)
            let centre = rect.minX + SamplePlaces.along(index, of: places.count, inSlots: true) * rect.width
            let bar = CGRect(x: centre - width / 2, y: rect.maxY - height, width: width, height: height)
            path.addPath(Path(roundedRect: bar, cornerRadius: min(width, height, 6) / 2, style: .circular))
        }
        return path
    }
}

struct VerticalLine: Shape {
    let along: CGFloat

    func path(in rect: CGRect) -> Path {
        var path = Path()
        path.move(to: CGPoint(x: rect.minX + along * rect.width, y: rect.minY))
        path.addLine(to: CGPoint(x: rect.minX + along * rect.width, y: rect.maxY))
        return path
    }
}

struct BandShape: Shape {
    let top: CGFloat
    let bottom: CGFloat

    func path(in rect: CGRect) -> Path {
        let lane = CGRect(
            x: rect.minX, y: rect.minY + top * rect.height, width: rect.width, height: (bottom - top) * rect.height)
        return Path(roundedRect: lane, cornerRadius: 4, style: .circular)
    }
}
