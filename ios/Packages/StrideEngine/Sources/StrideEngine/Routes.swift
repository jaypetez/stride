internal import StrideEngineKt

/// A route point in decimal degrees (`polyline.ts#LatLng`).
public struct RoutePoint: Codable, Sendable, Equatable {
    public let lat: Double
    public let lng: Double

    public init(lat: Double, lng: Double) {
        self.lat = lat
        self.lng = lng
    }
}

/// One choice of the "Hide start and finish" privacy trim (`polyline.ts#RouteTrimOption`, MAP-003): metres hidden
/// at each end of every drawn route, and the label every app shows.
public struct RouteTrimOption: Codable, Sendable, Equatable, Identifiable {
    public let metres: Int
    public let label: String

    public var id: Int { metres }
}

extension StrideEngine {
    /// The privacy trim setting's title (`ROUTE_TRIM_SETTING_LABEL`), the same on web and Android.
    public var routeTrimSettingLabel: String {
        Bridge.kotlin.routeTrimSettingLabel()
    }

    /// The privacy trim setting's choices in order: Off, 200 m, 500 m, 1 km (`ROUTE_TRIM_OPTIONS`).
    public var routeTrimOptions: [RouteTrimOption] {
        Bridge.kotlin.routeTrimOptions().map { RouteTrimOption(metres: Int($0.metres), label: $0.label) }
    }

    /// The setting's value for a stored number: one of ``routeTrimOptions``, else Off (`routeTrimSetting`).
    public func routeTrimSetting(_ value: Int) -> Int {
        Int(Bridge.kotlin.routeTrimSetting(value: Int32(clamping: value)))
    }

    /// `points` with everything within `metres` (along the line) of either end removed, for drawing
    /// (`trimRoute`, MAP-003). Off (`metres` <= 0) returns the points; empty means nothing is left to draw.
    public func trimRoute(_ points: [RoutePoint], metres: Double) throws -> [RoutePoint] {
        let json = try Bridge.json(points.map { [$0.lat, $0.lng] })
        return try Bridge.call { try Bridge.kotlin.trimRoute(pointsJson: json, metres: metres) }
            .map { RoutePoint(lat: $0.lat, lng: $0.lng) }
    }
}
