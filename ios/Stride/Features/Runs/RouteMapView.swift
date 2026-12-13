import MapKit
import StrideEngine
import SwiftUI

/// Whether the route card may load MapKit tiles (MAP-021). Never in the unit-test host (snapshots draw the offline
/// fallback) nor with `-StrideNoMapTiles` (the UI tests pass it), so no test touches the network.
enum RouteMapTiles {
    static let disableArgument = "-StrideNoMapTiles"

    static let enabled = allowed(arguments: ProcessInfo.processInfo.arguments, isTestHost: AppServices.isTestHost)

    static func allowed(arguments: [String], isTestHost: Bool) -> Bool {
        !isTestHost && !arguments.contains(disableArgument)
    }
}

extension EnvironmentValues {
    /// Whether route cards show MapKit tiles; tests set false.
    @Entry var routeMapTiles: Bool = RouteMapTiles.enabled
}

/// Where the tiled map is: loading (the offline drawing covers it), shown, or failed (the drawing stays).
enum RouteMapPhase: Equatable {
    case loading
    case shown
    case failed
}

/// The tiled route map (MAP-021, Android's `RouteTileMap`): MapKit's muted standard map, which follows light and
/// dark and shows Apple's own attribution, with the engine's trimmed line, start and finish dots, and the camera
/// fitted to the engine's bounds. Still inside the scrolling page: no pan, zoom, rotate or pitch. MapKit does the
/// projection; this view does no route maths. It reports when the tiles have rendered or failed to load.
struct RouteMapView: UIViewRepresentable {
    let geometry: RouteMapGeometry
    var onShow: () -> Void
    var onFail: () -> Void

    func makeCoordinator() -> RouteMapCoordinator {
        RouteMapCoordinator()
    }

    func makeUIView(context: Context) -> RouteMapSurface {
        let map = RouteMapSurface()
        map.preferredConfiguration = MKStandardMapConfiguration(emphasisStyle: .muted)
        map.pointOfInterestFilter = .excludingAll
        map.isScrollEnabled = false
        map.isZoomEnabled = false
        map.isRotateEnabled = false
        map.isPitchEnabled = false
        map.showsCompass = false
        map.showsScale = false
        // Decorative: the card's own accessibility element describes the route.
        map.accessibilityElementsHidden = true
        map.delegate = context.coordinator
        updateUIView(map, context: context)
        return map
    }

    func updateUIView(_ map: RouteMapSurface, context: Context) {
        context.coordinator.onShow = onShow
        context.coordinator.onFail = onFail
        context.coordinator.draw(geometry, on: map)
    }
}

/// The map view: fits its camera to the route's bounds whenever its size changes (it has none when made).
final class RouteMapSurface: MKMapView {
    /// The route's bounds as a map rect; set by the coordinator.
    var fitRect: MKMapRect? {
        didSet { fittedSize = .zero }
    }
    private var fittedSize = CGSize.zero
    private static let edgePadding = UIEdgeInsets(
        top: Spacing.step5, left: Spacing.step5, bottom: Spacing.step5, right: Spacing.step5)

    override func layoutSubviews() {
        super.layoutSubviews()
        guard let fitRect, bounds.size != fittedSize, !bounds.isEmpty else { return }
        fittedSize = bounds.size
        setVisibleMapRect(fitRect, edgePadding: Self.edgePadding, animated: false)
    }

    /// Back to the route, north up (the full-screen map's re-centre button, MAP-022).
    func recentre() {
        guard let fitRect else { return }
        let north = MKMapCamera(
            lookingAtCenter: camera.centerCoordinate, fromDistance: camera.centerCoordinateDistance, pitch: 0,
            heading: 0)
        setCamera(north, animated: false)
        setVisibleMapRect(fitRect, edgePadding: Self.edgePadding, animated: true)
    }
}

/// The map's delegate: draws the line and the start/finish dots in the brand colours and reports the tile state.
@MainActor
final class RouteMapCoordinator: NSObject, MKMapViewDelegate {
    var onShow: () -> Void = {}
    var onFail: () -> Void = {}
    private var drawn: RouteMapGeometry?
    private var startMarker: MKPointAnnotation?

    /// Puts `geometry` on `map`, replacing what was there; nothing when it is already drawn.
    func draw(_ geometry: RouteMapGeometry, on map: RouteMapSurface) {
        guard geometry != drawn, let start = geometry.start, let finish = geometry.finish else { return }
        drawn = geometry
        map.removeOverlays(map.overlays)
        map.removeAnnotations(map.annotations)
        let coordinates = geometry.points.map { CLLocationCoordinate2D(latitude: $0.lat, longitude: $0.lng) }
        map.addOverlay(MKPolyline(coordinates: coordinates, count: coordinates.count), level: .aboveRoads)
        let startMarker = Self.marker(at: start)
        self.startMarker = startMarker
        map.addAnnotations([startMarker, Self.marker(at: finish)])
        // The engine's bounds, corner to corner, as MapKit's own map rect: MapKit projects them.
        let southWest = MKMapPoint(CLLocationCoordinate2D(latitude: geometry.south, longitude: geometry.west))
        let northEast = MKMapPoint(CLLocationCoordinate2D(latitude: geometry.north, longitude: geometry.east))
        map.fitRect = MKMapRect(origin: southWest, size: MKMapSize())
            .union(MKMapRect(origin: northEast, size: MKMapSize()))
        map.setNeedsLayout()
    }

    private static func marker(at point: RoutePoint) -> MKPointAnnotation {
        let marker = MKPointAnnotation()
        marker.coordinate = CLLocationCoordinate2D(latitude: point.lat, longitude: point.lng)
        return marker
    }

    func mapView(_ mapView: MKMapView, rendererFor overlay: any MKOverlay) -> MKOverlayRenderer {
        guard let line = overlay as? MKPolyline else { return MKOverlayRenderer(overlay: overlay) }
        let renderer = MKPolylineRenderer(polyline: line)
        renderer.strokeColor = RouteColors.line.uiColor
        renderer.lineWidth = 4
        renderer.lineCap = .round
        renderer.lineJoin = .round
        return renderer
    }

    func mapView(_ mapView: MKMapView, viewFor annotation: any MKAnnotation) -> MKAnnotationView? {
        // On a loop the ends coincide: the larger start dot stays visible as a ring around the finish dot.
        let isStart = annotation === startMarker
        let view = MKAnnotationView(annotation: annotation, reuseIdentifier: nil)
        let dot = isStart ? RouteMapDot.start : RouteMapDot.finish
        dot.style(view)
        view.zPriority = isStart ? .defaultUnselected : .max
        view.displayPriority = .required
        view.canShowCallout = false
        view.isAccessibilityElement = false
        return view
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

/// A start or finish dot: a filled circle in a ring of the card's surface colour, the sizes the offline drawing
/// uses. Dynamic colours, so they follow light and dark.
struct RouteMapDot {
    let diameter: CGFloat
    let ring: CGFloat
    let color: ColorToken

    static let start = RouteMapDot(diameter: 14, ring: 2, color: RouteColors.start)
    static let finish = RouteMapDot(diameter: 7, ring: 1, color: RouteColors.finish)

    @MainActor
    func style(_ view: MKAnnotationView) {
        let outer = diameter + ring + ring
        view.frame = CGRect(x: 0, y: 0, width: outer, height: outer)
        view.backgroundColor = RouteColors.ring.uiColor
        view.layer.cornerRadius = outer / 2
        let fill = UIView(frame: CGRect(x: ring, y: ring, width: diameter, height: diameter))
        fill.backgroundColor = color.uiColor
        fill.layer.cornerRadius = diameter / 2
        fill.isUserInteractionEnabled = false
        view.addSubview(fill)
    }
}
