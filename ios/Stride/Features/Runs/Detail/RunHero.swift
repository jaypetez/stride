import StrideEngine
import SwiftUI

/// The run's route at the top of its page, from edge to edge (Android's `RouteHero`): a still MapKit map, or the engine's
/// drawing of the same line until the tiles are there, offline and when they fail. A tap opens the full-screen map, and
/// the moment picked in the charts is marked on it.
struct RunRouteHero: View {
    static let height: CGFloat = 320

    let route: RouteModel
    let scrubber: ChartScrubber
    let onOpenMap: () -> Void
    @Environment(\.routeMapTiles) private var tiles
    @State private var phase = RouteMapPhase.loading

    private var showMap: Bool { tiles && phase != .failed }
    private var mapShown: Bool { showMap && phase == .shown }
    /// A run in one pace band has nothing to compare, so its line is plain.
    private var pace: Bool { route.layers.bands.count > 1 }

    var body: some View {
        // The button is at the top, as on the full-screen map: Apple's logo and Legal link are at the bottom.
        ZStack(alignment: .topTrailing) {
            ZStack {
                if showMap {
                    RunHeroMap(
                        route: route, pace: pace, scrubber: scrubber, onShow: { phase = .shown },
                        onFail: { phase = .failed })
                }
                // Over the map until it has rendered, so loading never shows a blank (or world-wide) frame.
                if !mapShown {
                    RouteLayersDrawingView(layers: route.page.hero, pace: pace)
                        .overlay { RunHeroSpot(route: route.page, scrubber: scrubber) }
                        .background(FloodlitColors.surfaceRaised.color)
                }
            }
            .contentShape(Rectangle())
            .onTapGesture(perform: onOpenMap)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(RunsText.route)
            .accessibilityAddTraits(.isImage)
            .accessibilityIdentifier(RunDetailID.route)
            Button(action: onOpenMap) {
                GlyphImage(.system("arrow.up.left.and.arrow.down.right"), size: 20)
                    .foregroundStyle(FloodlitColors.action.color)
                    .frame(minWidth: Spacing.step10, minHeight: Spacing.step10)
                    .background(FloodlitColors.surface.color, in: Circle())
                    .contentShape(Circle())
            }
            .buttonStyle(.floodlitPress)
            .accessibilityLabel(RunsText.openMap)
            .accessibilityIdentifier(RunDetailID.openMap)
            .padding(FloodlitSpacing.large)
        }
        .frame(height: Self.height)
        .frame(maxWidth: .infinity)
        .clipShape(
            UnevenRoundedRectangle(
                bottomLeadingRadius: FloodlitRadius.xxLarge, bottomTrailingRadius: FloodlitRadius.xxLarge)
        )
        .onChange(of: route) { phase = .loading }
    }
}

/// The hero's MapKit map. Its own view, so that picking a moment only moves the dot.
private struct RunHeroMap: View {
    let route: RouteModel
    let pace: Bool
    let scrubber: ChartScrubber
    let onShow: () -> Void
    let onFail: () -> Void

    var body: some View {
        RouteTileMap(
            layers: route.page.hero, pace: pace, isStill: true, spot: route.position(at: scrubber.index),
            onShow: onShow, onFail: onFail)
    }
}

/// The picked moment on the drawn hero: the engine places every moment once for each size.
private struct RunHeroSpot: View {
    let route: RunPageRoute
    let scrubber: ChartScrubber
    private let engine = StrideEngine.shared

    var body: some View {
        GeometryReader { geometry in
            let size = geometry.size
            let spots = try? engine.runSpots(
                route, width: size.width, height: size.height, padding: RouteLayersDrawingView.padding)
            RunSpot(spots: spots ?? [], scrubber: scrubber)
        }
    }
}

/// A dot at the picked moment's place, if it is on the shown line.
struct RunSpot: View {
    let spots: [SpotPlace?]
    let scrubber: ChartScrubber
    var radius: CGFloat = 7

    var body: some View {
        if let index = scrubber.picked(of: spots.count), let place = spots[index] {
            Circle()
                .fill(RouteColors.spot.color)
                .stroke(RouteColors.ring.color, lineWidth: 3)
                .frame(width: radius * 2, height: radius * 2)
                .position(x: place.across, y: place.down)
        }
    }
}

/// The run's name, when it was, and its distance (or time), under the route.
struct RunHeading: View {
    let model: RunDetailModel

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.xSmall) {
            if model.page.isRace {
                LeanTag(text: RunsText.race)
            }
            Text(model.page.name)
                .font(StrideFont.body(TypeScale.xLarge, weight: .semiBold))
                .foregroundStyle(FloodlitColors.text.color)
                .accessibilityAddTraits(.isHeader)
            Text(model.when)
                .font(StrideFont.body(TypeScale.small))
                .foregroundStyle(FloodlitColors.textMuted.color)
            HeroNumber(value: model.page.lead.value, unit: model.page.lead.unit)
                .padding(.top, FloodlitSpacing.small)
        }
        .ownHeight()
    }
}

/// A treadmill run, or one without GPS: the numbers on the brand gradient, over the shape of the run itself.
struct RunPlainHero: View {
    let model: RunDetailModel

    var body: some View {
        StrideHero(
            tag: model.page.isRace ? RunsText.race : nil, title: model.page.name, supporting: model.when,
            number: HeroNumber(value: model.page.lead.value, unit: model.page.lead.unit)
        ) {
            if model.page.silhouette.contains(where: { $0 != nil }) {
                RunSilhouette(heights: model.page.silhouette)
                    .frame(height: 96)
            }
        } trailing: {
            GlyphImage(SportTile.icon(model.page.sport), size: 28)
        }
    }
}

/// The run as one light shape. The charts say it in numbers and words, so this is only a picture.
struct RunSilhouette: View {
    /// 0 to 1 for each drawn moment, higher is faster or harder.
    let heights: [Double?]

    var body: some View {
        ZStack {
            SilhouetteShape(heights: heights, isClosed: true)
                .fill(
                    LinearGradient(
                        colors: [FloodlitColors.onHero.color.opacity(0.34), FloodlitColors.onHero.color.opacity(0)],
                        startPoint: .top, endPoint: .bottom))
            SilhouetteShape(heights: heights, isClosed: false)
                .stroke(
                    FloodlitColors.onHero.color, style: StrokeStyle(lineWidth: 3, lineCap: .round, lineJoin: .round))
        }
        .accessibilityHidden(true)
    }
}

private struct SilhouetteShape: Shape {
    let heights: [Double?]
    /// Down to the foot of the frame, to be filled.
    let isClosed: Bool

    func path(in rect: CGRect) -> Path {
        var path = Path()
        var piece: [CGPoint] = []
        // The line keeps clear of the frame's edges, and leaves its foot to the fill.
        let top = rect.minY + 3
        let room = rect.height * 0.72 - 3
        for (index, height) in heights.enumerated() {
            if let height {
                let across = rect.minX + SamplePlaces.along(index, of: heights.count) * rect.width
                piece.append(CGPoint(x: across, y: top + room * (1 - height)))
            } else {
                add(&piece, to: &path, foot: rect.maxY)
            }
        }
        add(&piece, to: &path, foot: rect.maxY)
        return path
    }

    /// A gap in the data stays a gap in the shape.
    private func add(_ piece: inout [CGPoint], to path: inout Path, foot: CGFloat) {
        defer { piece = [] }
        guard piece.count > 1, let first = piece.first, let last = piece.last else { return }
        path.addLines(piece)
        guard isClosed else { return }
        path.addLine(to: CGPoint(x: last.x, y: foot))
        path.addLine(to: CGPoint(x: first.x, y: foot))
        path.closeSubpath()
    }
}

/// The figures under the hero, three to a row.
struct RunFigures: View {
    let figures: [RunFigure]
    private static let perRow = 3

    var body: some View {
        VStack(alignment: .leading, spacing: FloodlitSpacing.large) {
            ForEach(Array(stride(from: 0, to: figures.count, by: Self.perRow)), id: \.self) { first in
                StatRow(
                    figures[first..<min(first + Self.perRow, figures.count)].map {
                        StatItem(label: RunsText.label($0.kind), value: $0.value, unit: $0.unit)
                    })
            }
        }
    }
}
