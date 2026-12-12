import StrideEngine
import SwiftUI

/// The run's GPS route (RACE-006, Android's `RouteCard`), drawn offline from the engine's projected points: no
/// tiles, no network. The stored line is decoded, trimmed by "Hide start and finish" (MAP-003) and projected into
/// the card by the engine; the view only strokes the points it gets. The tiled MapKit map, the full-screen map and
/// the runs-list thumbnails are MAP-021 and MAP-022.
struct RouteCard: View {
    let route: RouteModel

    var body: some View {
        StrideCard(title: "Route", subtitle: "GPS track · drawn offline") {
            RouteDrawingView(route: route)
                .frame(height: 200)
                .background(BrandColors.surfaceRaised.color, in: RoundedRectangle(cornerRadius: Radius.large))
                .clipShape(RoundedRectangle(cornerRadius: Radius.large))
                .accessibilityElement(children: .ignore)
                .accessibilityLabel("Route map of this run, with start and finish marked")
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
        }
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
