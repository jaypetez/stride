import MapKit
import StrideEngine
import SwiftUI

/// The route on a MapKit map (MAP-021, MAP-022): Apple's muted standard map with its own attribution, the engine's line
/// or pace stretches, the ends and the markers as overlays and annotations, fitted to the engine's bounds. The full
/// screen one pans, zooms and rotates (no pitch) and shows MapKit's compass once rotated; `recentre` changing fits it
/// back. A still one, at the top of a run's page, takes no touches. `spot` is where the runner was at the picked moment.
struct RouteTileMap: UIViewRepresentable {
    let layers: RouteLayers
    let pace: Bool
    var isStill = false
    var recentre = 0
    var spot: RoutePoint?
    var onShow: () -> Void
    var onFail: () -> Void

    func makeCoordinator() -> RouteTileMapCoordinator {
        RouteTileMapCoordinator()
    }

    func makeUIView(context: Context) -> RouteMapSurface {
        let map = RouteMapSurface()
        map.preferredConfiguration = MKStandardMapConfiguration(emphasisStyle: .muted)
        map.pointOfInterestFilter = .excludingAll
        map.isUserInteractionEnabled = !isStill
        map.isScrollEnabled = !isStill
        map.isZoomEnabled = !isStill
        map.isRotateEnabled = !isStill
        map.isPitchEnabled = false
        if isStill {
            // MapKit keeps its logo and Legal link inside these: off the rounded corners of the page's top.
            let clear = FloodlitRadius.xxLarge
            map.layoutMargins = UIEdgeInsets(top: 0, left: clear, bottom: clear, right: clear)
        }
        map.showsCompass = !isStill
        map.showsScale = false
        // The element around the map describes the route.
        map.accessibilityElementsHidden = isStill
        map.delegate = context.coordinator
        updateUIView(map, context: context)
        return map
    }

    func updateUIView(_ map: RouteMapSurface, context: Context) {
        let coordinator = context.coordinator
        coordinator.onShow = onShow
        coordinator.onFail = onFail
        coordinator.draw(RouteTileMapCoordinator.Content(layers: layers, pace: pace), on: map)
        coordinator.mark(spot, on: map)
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

/// The map's delegate: draws the layers in the brand colours and reports the tile state.
@MainActor
final class RouteTileMapCoordinator: NSObject, MKMapViewDelegate {
    struct Content: Equatable {
        let layers: RouteLayers
        let pace: Bool
    }

    var onShow: () -> Void = {}
    var onFail: () -> Void = {}
    var recentre = 0
    private var drawn: Content?
    private var startMarker: MKPointAnnotation?
    private let spotMarker = MKPointAnnotation()
    private var spot: RoutePoint?

    /// Moves the picked moment's dot to `place`, or takes it away.
    func mark(_ place: RoutePoint?, on map: RouteMapSurface) {
        guard place != spot else { return }
        if let place {
            spotMarker.coordinate = CLLocationCoordinate2D(latitude: place.lat, longitude: place.lng)
            if spot == nil { map.addAnnotation(spotMarker) }
        } else {
            map.removeAnnotation(spotMarker)
        }
        spot = place
    }

    /// Puts `content` on `map`, replacing what was there; nothing when it is already drawn.
    func draw(_ content: Content, on map: RouteMapSurface) {
        let geometry = content.layers.geometry
        guard content != drawn, let start = geometry.start, let finish = geometry.finish else { return }
        let refit = drawn?.layers.geometry != geometry
        drawn = content
        map.removeOverlays(map.overlays)
        map.removeAnnotations(map.annotations)
        spot = nil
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
        if annotation === spotMarker {
            RouteMapDot.spot.style(view)
            view.zPriority = .max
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
        view.layer.borderColor = FloodlitColors.text.uiColor.cgColor
        let text = UILabel(frame: view.bounds)
        text.text = label
        text.textAlignment = .center
        text.font = .systemFont(ofSize: 11, weight: .semibold)
        text.textColor = FloodlitColors.text.uiColor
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
