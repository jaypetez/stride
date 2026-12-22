import MapKit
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
        case .pace: "Pace colours"
        case .plain: "Plain line"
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
                    RouteInteractiveMap(
                        layers: layers, pace: pace, recentre: recentre, onShow: { phase = .shown },
                        onFail: { phase = .failed })
                }
                // Over the map until it has rendered: still, so no gesture moves a map nobody can see yet.
                if !mapShown {
                    RouteLayersDrawingView(layers: layers, pace: pace)
                        .background(BrandColors.surfaceRaised.color)
                }
            }
            .background(BrandColors.surfaceRaised.color)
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
                        .foregroundStyle(BrandColors.accentText.color)
                        .frame(width: Spacing.step10, height: Spacing.step10)
                        .background(BrandColors.surface.color, in: Circle())
                        .contentShape(Circle())
                }
                .padding(Spacing.step4)
                .accessibilityLabel("Re-centre on the route")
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
                Text("Pace colours need a run recorded with time and distance, and a training plan's pace (VDOT).")
                    .font(StrideFont.body(TypeScale.small))
                    .foregroundStyle(BrandColors.textMuted.color)
                    .fixedSize(horizontal: false, vertical: true)
            } else {
                Text("Line colour")
                    .font(StrideFont.body(TypeScale.small, weight: .semiBold))
                    .foregroundStyle(BrandColors.text.color)
                    .accessibilityAddTraits(.isHeader)
                Picker("Line colour", selection: $style) {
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
            HStack(spacing: Spacing.step3) {
                RouteKey(color: RouteColors.start)
                Text("Start")
                RouteKey(color: RouteColors.finish)
                Text("Finish")
                if !layers.markers.isEmpty {
                    Text(RunsText.markersKey(units))
                        .foregroundStyle(BrandColors.textMuted.color)
                }
            }
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(BrandColors.text.color)
            .accessibilityElement(children: .combine)
        }
        .padding(.horizontal, Spacing.step5)
        .padding(.vertical, Spacing.step4)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(BrandColors.surface.color)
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
        .foregroundStyle(BrandColors.text.color)
        .accessibilityElement(children: .combine)
        .accessibilityLabel(RunsText.legendSummary(layers.bands))
    }
}

/// A pace band's colour from the brand tokens (`chart.<theme>.routeBands`), the line's own colour for an unknown id.
enum RouteBandColors {
    static func color(_ band: String) -> ColorToken {
        ChartColors.routeBands[band] ?? RouteColors.line
    }
}

/// The offline drawing: the plain or pace-coloured line, start and finish, and the markers, all projected by the
/// engine into this view's size (no tiles, no network).
struct RouteLayersDrawingView: View {
    let layers: RouteLayers
    let pace: Bool
    private let engine = StrideEngine.shared

    var body: some View {
        Canvas { [layers, pace, engine] context, size in
            let drawing = try? engine.routeLayersDrawing(
                layers, width: size.width, height: size.height, padding: Spacing.step8)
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
                context.fill(Path.dot(at: centre, radius: 10.5), with: .color(BrandColors.text.color))
                context.fill(Path.dot(at: centre, radius: 9), with: .color(RouteColors.ring.color))
                // `draw` takes a Text, so the canvas picks the Bold Text face itself.
                let labelFont = StrideFont.body(TypeScale.xSmall, weight: .semiBold)
                let label = Text(marker.label)
                    .font(labelFont.font(for: context.environment.legibilityWeight))
                    .foregroundStyle(BrandColors.text.color)
                context.draw(label, at: centre)
            }
        }
    }
}

/// The full-screen MapKit map (MAP-022): pans, zooms and rotates (no pitch), shows MapKit's compass once rotated, and
/// draws the engine's line or pace stretches, the ends and the markers as overlays and annotations. `recentre`
/// changing fits the camera back to the engine's bounds.
struct RouteInteractiveMap: UIViewRepresentable {
    let layers: RouteLayers
    let pace: Bool
    let recentre: Int
    var onShow: () -> Void
    var onFail: () -> Void

    func makeCoordinator() -> RouteInteractiveMapCoordinator {
        RouteInteractiveMapCoordinator()
    }

    func makeUIView(context: Context) -> RouteMapSurface {
        let map = RouteMapSurface()
        map.preferredConfiguration = MKStandardMapConfiguration(emphasisStyle: .muted)
        map.pointOfInterestFilter = .excludingAll
        map.isScrollEnabled = true
        map.isZoomEnabled = true
        map.isRotateEnabled = true
        map.isPitchEnabled = false
        map.showsCompass = true
        map.showsScale = false
        map.delegate = context.coordinator
        updateUIView(map, context: context)
        return map
    }

    func updateUIView(_ map: RouteMapSurface, context: Context) {
        let coordinator = context.coordinator
        coordinator.onShow = onShow
        coordinator.onFail = onFail
        coordinator.draw(RouteInteractiveMapCoordinator.Content(layers: layers, pace: pace), on: map)
        if coordinator.recentre != recentre {
            coordinator.recentre = recentre
            map.recentre()
        }
    }
}

/// A km or mile marker on the MapKit map: its engine label.
final class RouteMarkerAnnotation: MKPointAnnotation {
    let label: String

    init(_ marker: RouteMarker) {
        label = marker.label
        super.init()
        coordinate = CLLocationCoordinate2D(latitude: marker.point.lat, longitude: marker.point.lng)
    }
}

/// A pace stretch on the MapKit map: its band's id picks the colour.
final class RoutePacePolyline: MKPolyline {
    var band = ""
}

/// The full-screen map's delegate: draws the layers in the brand colours and reports the tile state.
@MainActor
final class RouteInteractiveMapCoordinator: NSObject, MKMapViewDelegate {
    struct Content: Equatable {
        let layers: RouteLayers
        let pace: Bool
    }

    var onShow: () -> Void = {}
    var onFail: () -> Void = {}
    var recentre = 0
    private var drawn: Content?
    private var startMarker: MKPointAnnotation?

    /// Puts `content` on `map`, replacing what was there; nothing when it is already drawn.
    func draw(_ content: Content, on map: RouteMapSurface) {
        let geometry = content.layers.geometry
        guard content != drawn, let start = geometry.start, let finish = geometry.finish else { return }
        let refit = drawn?.layers.geometry != geometry
        drawn = content
        map.removeOverlays(map.overlays)
        map.removeAnnotations(map.annotations)
        if content.pace {
            for segment in content.layers.segments {
                let coordinates = segment.points.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lng) }
                let line = RoutePacePolyline(coordinates: coordinates, count: coordinates.count)
                line.band = segment.band
                map.addOverlay(line, level: .aboveRoads)
            }
        } else {
            let coordinates = geometry.points.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lng) }
            map.addOverlay(MKPolyline(coordinates: coordinates, count: coordinates.count), level: .aboveRoads)
        }
        let startMarker = Self.end(at: start)
        self.startMarker = startMarker
        map.addAnnotations([startMarker, Self.end(at: finish)])
        map.addAnnotations(content.layers.markers.map(RouteMarkerAnnotation.init))
        // Only a new line moves the camera: switching colours keeps where the user panned to.
        if refit {
            let southWest = MKMapPoint(CLLocationCoordinate2D(latitude: geometry.south, longitude: geometry.west))
            let northEast = MKMapPoint(CLLocationCoordinate2D(latitude: geometry.north, longitude: geometry.east))
            map.fitRect = MKMapRect(origin: southWest, size: MKMapSize())
                .union(MKMapRect(origin: northEast, size: MKMapSize()))
            map.setNeedsLayout()
        }
    }

    private static func end(at point: RoutePoint) -> MKPointAnnotation {
        let marker = MKPointAnnotation()
        marker.coordinate = CLLocationCoordinate2D(latitude: point.lat, longitude: point.lng)
        return marker
    }

    func mapView(_ mapView: MKMapView, rendererFor overlay: any MKOverlay) -> MKOverlayRenderer {
        guard let line = overlay as? MKPolyline else { return MKOverlayRenderer(overlay: overlay) }
        let renderer = MKPolylineRenderer(polyline: line)
        let band = (line as? RoutePacePolyline)?.band
        renderer.strokeColor = band.map { RouteBandColors.color($0).uiColor } ?? RouteColors.line.uiColor
        renderer.lineWidth = 5
        renderer.lineCap = .round
        renderer.lineJoin = .round
        return renderer
    }

    func mapView(_ mapView: MKMapView, viewFor annotation: any MKAnnotation) -> MKAnnotationView? {
        let view = MKAnnotationView(annotation: annotation, reuseIdentifier: nil)
        view.canShowCallout = false
        view.isAccessibilityElement = false
        view.displayPriority = .required
        if let marker = annotation as? RouteMarkerAnnotation {
            Self.styleMarker(view, label: marker.label)
            view.zPriority = .defaultSelected
            return view
        }
        // On a loop the ends coincide: the larger start dot stays visible as a ring around the finish dot.
        let isStart = annotation === startMarker
        let dot = isStart ? RouteMapDot.start : RouteMapDot.finish
        dot.style(view)
        view.zPriority = isStart ? .defaultUnselected : .max
        return view
    }

    /// A marker: its label in a ring of the surface colour with a text-coloured edge, as the offline drawing has it.
    private static func styleMarker(_ view: MKAnnotationView, label: String) {
        let size: CGFloat = 21
        view.frame = CGRect(x: 0, y: 0, width: size, height: size)
        view.backgroundColor = RouteColors.ring.uiColor
        view.layer.cornerRadius = size / 2
        view.layer.borderWidth = 1.5
        view.layer.borderColor = BrandColors.text.uiColor.cgColor
        let text = UILabel(frame: view.bounds)
        text.text = label
        text.textAlignment = .center
        text.font = .systemFont(ofSize: 11, weight: .semibold)
        text.textColor = BrandColors.text.uiColor
        text.adjustsFontSizeToFitWidth = true
        text.isAccessibilityElement = false
        view.addSubview(text)
    }

    func mapViewDidFinishRenderingMap(_ mapView: MKMapView, fullyRendered: Bool) {
        if fullyRendered {
            onShow()
        }
    }

    func mapViewDidFailLoadingMap(_ mapView: MKMapView, withError error: any Error) {
        onFail()
    }
}
