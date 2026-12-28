import StrideEngine
import SwiftUI

/// Accessibility identifiers of the full-screen route map, shared with the tests.
enum RouteFullMapID {
    static let screen = "run.map"
    static let map = "run.map.area"
    static let lineStyle = "run.map.lineStyle"
    static let recentre = "run.map.recentre"
    static let close = "run.map.close"
}

/// The full-screen map's line: pace colours (when the engine gave pace stretches) or the plain line.
enum RouteLineStyle: String, CaseIterable, Identifiable {
    case pace
    case plain

    var id: String { rawValue }

    var title: String {
        switch self {
        case .pace: RunsText.paceColours
        case .plain: RunsText.plainLine
        }
    }
}

/// The full-screen route map (MAP-022, Android's `RouteMapScreen`): the map area over its controls. With tiles allowed
/// it is a MapKit map that pans, zooms and rotates, the line, pace stretches, ends and km or mile markers drawn as
/// MapKit overlays and annotations so they move with it, a re-centre button and MapKit's compass once rotated. Until
/// the tiles have rendered, offline, or when they fail, the same layers are drawn, still, from the engine's projection.
/// Every position, band and projection comes from the engine (``RouteLayers``); this view only draws them.
struct RouteFullMap: View {
    let route: RouteModel
    @Environment(\.routeMapTiles) private var tiles
    @State private var phase = RouteMapPhase.loading
    @State private var style = RouteLineStyle.pace
    @State private var recentre = 0

    private var layers: RouteLayers { route.layers }
    /// Whether the line is pace-coloured: chosen, and the engine gave stretches.
    private var pace: Bool { style == .pace && !layers.segments.isEmpty }
    private var showMap: Bool { tiles && phase != .failed }
    private var mapShown: Bool { showMap && phase == .shown }

    var body: some View {
        VStack(spacing: 0) {
            mapArea
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            RouteMapControls(layers: layers, units: route.units, style: $style)
        }
        .onChange(of: route) { phase = .loading }
        .accessibilityElement(children: .contain)
        .accessibilityIdentifier(RouteFullMapID.screen)
    }

    private var mapArea: some View {
        ZStack(alignment: .topTrailing) {
            ZStack {
                if showMap {
                    RouteTileMap(
                        layers: layers, pace: pace, recentre: recentre, onShow: { phase = .shown },
                        onFail: { phase = .failed })
                }
                // Over the map until it has rendered: still, so no gesture moves a map nobody can see yet.
                if !mapShown {
                    RouteLayersDrawingView(layers: layers, pace: pace)
                        .background(FloodlitColors.surfaceRaised.color)
                }
            }
            .background(FloodlitColors.surfaceRaised.color)
            // One element reads the route; the map's own surface is not a VoiceOver target.
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(RunsText.fullMapSummary(markers: layers.markers.count))
            .accessibilityAddTraits(.isImage)
            .accessibilityIdentifier(RouteFullMapID.map)
            if mapShown {
                Button {
                    recentre += 1
                } label: {
                    StrideIcon.target.image
                        .foregroundStyle(FloodlitColors.action.color)
                        .frame(width: Spacing.step10, height: Spacing.step10)
                        .background(FloodlitColors.surface.color, in: Circle())
                        .contentShape(Circle())
                }
                .padding(Spacing.step4)
                .accessibilityLabel(RunsText.recentre)
                .accessibilityIdentifier(RouteFullMapID.recentre)
            }
        }
        .clipped()
    }
}

/// Under the map: the pace/plain choice, the legend of the bands the line uses, and what the ends and markers mark.
struct RouteMapControls: View {
    let layers: RouteLayers
    let units: Units
    @Binding var style: RouteLineStyle

    var body: some View {
        VStack(alignment: .leading, spacing: Spacing.step3) {
            if layers.segments.isEmpty {
                Text(RunsText.noPaceColours)
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(FloodlitColors.textMuted.color)
                    .fixedSize(horizontal: false, vertical: true)
            } else {
                Text(RunsText.lineColour)
                    .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                    .foregroundStyle(FloodlitColors.text.color)
                    .accessibilityAddTraits(.isHeader)
                Picker(RunsText.lineColour, selection: $style) {
                    ForEach(RouteLineStyle.allCases) { option in
                        Text(option.title).tag(option)
                    }
                }
                .pickerStyle(.segmented)
                .accessibilityIdentifier(RouteFullMapID.lineStyle)
                if style == .pace {
                    legend
                }
            }
            FlowRows(spacing: Spacing.step3) {
                end(RunsText.start, RouteColors.start)
                end(RunsText.finish, RouteColors.finish)
                if !layers.markers.isEmpty {
                    Text(RunsText.markersKey(units))
                        .foregroundStyle(FloodlitColors.textMuted.color)
                }
            }
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(FloodlitColors.text.color)
            .accessibilityElement(children: .combine)
        }
        .padding(.horizontal, Spacing.step5)
        .padding(.vertical, Spacing.step4)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(FloodlitColors.surface.color)
    }

    private func end(_ name: String, _ color: ColorToken) -> some View {
        HStack(spacing: Spacing.step2) {
            RouteKey(color: color)
            Text(name)
        }
    }

    /// The bands, slow to fast, one per line so the longest label never truncates.
    private var legend: some View {
        VStack(alignment: .leading, spacing: Spacing.step2) {
            ForEach(layers.bands, id: \.self) { band in
                HStack(spacing: Spacing.step2) {
                    RouteKey(color: RouteBandColors.color(band))
                    Text(RunsText.bandLabel(band))
                }
            }
        }
        .font(StrideFont.body(TypeScale.small))
        .foregroundStyle(FloodlitColors.text.color)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(RunsText.legendSummary(layers.bands))
    }
}

/// The offline drawing: the plain or pace-coloured line, start and finish, and the markers, all projected by the
/// engine into this view's size (no tiles, no network).
struct RouteLayersDrawingView: View {
    let layers: RouteLayers
    let pace: Bool
    /// Around the route, as on the MapKit map.
    static let padding = Spacing.step8
    private let engine = StrideEngine.shared

    var body: some View {
        Canvas { [layers, pace, engine] context, size in
            let drawing = try? engine.routeLayersDrawing(
                layers, width: size.width, height: size.height, padding: Self.padding)
            guard let drawing, let start = drawing.line.points.first, let finish = drawing.line.points.last else {
                return
            }
            let stroke = StrokeStyle(lineWidth: 5, lineCap: .round, lineJoin: .round)
            if pace {
                for segment in drawing.segments {
                    var line = Path()
                    line.addLines(segment.drawing.points)
                    context.stroke(line, with: .color(RouteBandColors.color(segment.band).color), style: stroke)
                }
            } else {
                var line = Path()
                line.addLines(drawing.line.points)
                context.stroke(line, with: .color(RouteColors.line.color), style: stroke)
            }
            context.fill(Path.dot(at: start, radius: 10), with: .color(RouteColors.ring.color))
            context.fill(Path.dot(at: start, radius: 8), with: .color(RouteColors.start.color))
            context.fill(Path.dot(at: finish, radius: 5), with: .color(RouteColors.ring.color))
            context.fill(Path.dot(at: finish, radius: 4), with: .color(RouteColors.finish.color))
            let centres = drawing.markers?.points ?? []
            for (marker, centre) in zip(layers.markers, centres) {
                context.fill(Path.dot(at: centre, radius: 10.5), with: .color(FloodlitColors.text.color))
                context.fill(Path.dot(at: centre, radius: 9), with: .color(RouteColors.ring.color))
                // `draw` takes a Text, so the canvas picks the Bold Text face itself.
                let labelFont = StrideFont.body(TypeScale.xSmall, weight: .semiBold)
                let label = Text(marker.label)
                    .font(labelFont.font(for: context.environment.legibilityWeight))
                    .foregroundStyle(FloodlitColors.text.color)
                context.draw(label, at: centre)
            }
        }
    }
}
