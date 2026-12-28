import MapKit
import StrideEngine
import SwiftUI

/// Whether a run's route may load MapKit tiles (MAP-021). Never in the unit-test host (snapshots draw the offline
/// fallback) nor with `-StrideNoMapTiles` (the UI tests pass it), so no test touches the network.
enum RouteMapTiles {
    static let disableArgument = "-StrideNoMapTiles"

    static let enabled = allowed(arguments: ProcessInfo.processInfo.arguments, isTestHost: AppServices.isTestHost)

    static func allowed(arguments: [String], isTestHost: Bool) -> Bool {
        !isTestHost && !arguments.contains(disableArgument)
    }
}

extension EnvironmentValues {
    /// Whether a run's route shows MapKit tiles; tests set false.
    @Entry var routeMapTiles: Bool = RouteMapTiles.enabled
}

/// Where the tiled map is: loading (the offline drawing covers it), shown, or failed (the drawing stays).
enum RouteMapPhase: Equatable {
    case loading
    case shown
    case failed
}

/// The map view: fits its camera to the route's bounds whenever its size changes (it has none when made).
final class RouteMapSurface: MKMapView {
    /// The route's bounds as a map rect; set by the coordinator.
    var fitRect: MKMapRect? {
        didSet { fittedSize = .zero }
    }
    private var fittedSize = CGSize.zero
    private static let edgePadding = UIEdgeInsets(
        top: Spacing.step8, left: Spacing.step8, bottom: Spacing.step8, right: Spacing.step8)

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

/// A dot on the MapKit map: a filled circle in a ring of the surface colour, the sizes the offline drawing uses. Dynamic
/// colours, so they follow light and dark.
struct RouteMapDot {
    let diameter: CGFloat
    let ring: CGFloat
    let color: ColorToken

    static let start = RouteMapDot(diameter: 14, ring: 2, color: RouteColors.start)
    static let finish = RouteMapDot(diameter: 7, ring: 1, color: RouteColors.finish)
    /// Where the runner was at the picked moment.
    static let spot = RouteMapDot(diameter: 14, ring: 3, color: RouteColors.spot)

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

/// The route's colours: the line in the accent, start in the positive green, finish in the warning amber.
enum RouteColors {
    static let line = BrandColors.accent
    static let start = BrandColors.accent2Text
    static let finish = BrandColors.warnText
    static let ring = FloodlitColors.surface
    static let spot = FloodlitColors.text
}

/// A pace band's colour from the brand tokens (`chart.<theme>.routeBands`), the line's own colour for an unknown id.
enum RouteBandColors {
    static func color(_ band: String) -> ColorToken {
        ChartColors.routeBands[band] ?? RouteColors.line
    }
}

/// A small round key for the legend.
struct RouteKey: View {
    let color: ColorToken

    var body: some View {
        Circle()
            .fill(color.color)
            .frame(width: Spacing.step3, height: Spacing.step3)
            .accessibilityHidden(true)
    }
}

extension RouteDrawing {
    /// The drawn points in view coordinates.
    var points: [CGPoint] {
        zip(xs, ys).map { CGPoint(x: $0, y: $1) }
    }
}

extension Path {
    /// A filled circle of `radius` around `center`.
    static func dot(at center: CGPoint, radius: CGFloat) -> Path {
        Path(ellipseIn: CGRect(x: center.x - radius, y: center.y - radius, width: radius * 2, height: radius * 2))
    }
}
