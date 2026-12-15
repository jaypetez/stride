import StrideEngine
import SwiftUI

/// The run's GPS route (RACE-006, MAP-021, Android's `RouteCard`). With tiles allowed it is a MapKit map of the
/// engine's trimmed line, start and finish, fitted to the engine's bounds, still inside the scrolling page. Until
/// the tiles have rendered, offline, or when they fail, the route is drawn offline instead from the engine's
/// projected points on a plain background: no network, no error. The detail shows this card only when the run has
/// a GPS route; no route means no card. "Full-screen map" opens the full-screen map (MAP-022) when `onOpenMap` is set.
struct RouteCard: View {
    let route: RouteModel
    var onOpenMap: (() -> Void)?
    @Environment(\.routeMapTiles) private var tiles
    @State private var phase = RouteMapPhase.loading

    /// Whether the MapKit map is on the card (loading or shown): tiles allowed and not failed.
    private var showMap: Bool { tiles && phase != .failed }
    /// Whether the map has rendered, so it replaces the offline drawing.
    private var mapShown: Bool { showMap && phase == .shown }

    var body: some View {
        let subtitle = mapShown ? "GPS track · map by Apple Maps" : "GPS track · drawn offline"
        StrideCard(title: "Route", subtitle: subtitle) {
            ZStack {
                if showMap {
                    RouteMapView(
                        geometry: route.map, onShow: { phase = .shown }, onFail: { phase = .failed })
                }
                // Over the map until it has rendered, so loading never shows a blank (or world-wide) frame.
                if !mapShown {
                    RouteDrawingView(route: route)
                        .background(BrandColors.surfaceRaised.color)
                }
            }
            .frame(height: 200)
            .background(BrandColors.surfaceRaised.color, in: RoundedRectangle(cornerRadius: Radius.large))
            .clipShape(RoundedRectangle(cornerRadius: Radius.large))
            // The map surface is decorative: one element reads the route's summary.
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(route.summary)
            .accessibilityAddTraits(.isImage)
            .accessibilityIdentifier(RunDetailID.route)
            HStack(spacing: Spacing.step3) {
                RouteKey(color: RouteColors.start)
                Text("Start")
                RouteKey(color: RouteColors.finish)
                Text("Finish")
            }
            .font(StrideFont.body(TypeScale.small))
            .foregroundStyle(BrandColors.text.color)
            .accessibilityElement(children: .combine)
            if let onOpenMap {
                Button(action: onOpenMap) {
                    Label {
                        Text("Full-screen map")
                    } icon: {
                        StrideIcon.path.image
                    }
                    .frame(maxWidth: .infinity, minHeight: Spacing.step10)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.strideOutlined)
                .accessibilityIdentifier(RunDetailID.openMap)
            }
        }
        .onChange(of: route) { phase = .loading }
    }
}

/// The route's colours: the line in the accent, start in the positive green, finish in the warning amber.
enum RouteColors {
    static let line = BrandColors.accent
    static let start = BrandColors.accent2Text
    static let finish = BrandColors.warnText
    static let ring = BrandColors.surface
}

/// The drawing: the engine projects the route into this view's size, the view strokes it and marks the ends.
struct RouteDrawingView: View {
    let route: RouteModel
    private let engine = StrideEngine.shared

    var body: some View {
        Canvas { [route, engine] context, size in
            let drawing = try? engine.routeDrawing(
                polyline: route.polyline, trimMetres: route.trimMetres, width: size.width, height: size.height,
                padding: Spacing.step5)
            guard let drawing, let start = drawing.points.first, let finish = drawing.points.last else { return }
            var line = Path()
            line.addLines(drawing.points)
            context.stroke(
                line, with: .color(RouteColors.line.color),
                style: StrokeStyle(lineWidth: 4, lineCap: .round, lineJoin: .round))
            // On a loop the ends coincide: the larger start dot stays visible as a ring around the finish dot.
            context.fill(Path.dot(at: start, radius: 9), with: .color(RouteColors.ring.color))
            context.fill(Path.dot(at: start, radius: 7), with: .color(RouteColors.start.color))
            context.fill(Path.dot(at: finish, radius: 4.5), with: .color(RouteColors.ring.color))
            context.fill(Path.dot(at: finish, radius: 3.5), with: .color(RouteColors.finish.color))
        }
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
