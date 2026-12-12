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

/// An activity's stored GPS route (MAP-010, MAP-020; the engine's `ActivityRoute`): the line cleaned, simplified and
/// encoded by the engine, with each point's own record time and distance. The app stores and loads it unchanged.
public struct ActivityRoute: Sendable, Equatable {
    public let activityId: Int64
    /// Google encoded polyline, precision 5; draw it through ``StrideEngine/decodeRoute(_:)``.
    public let polyline: String
    /// The number of points `polyline` decodes to.
    public let pointCount: Int
    /// Per point, seconds since the activity's first record; nil when the route has no timing.
    public let timeSec: [Double]?
    /// Per point, the device's cumulative distance in metres (NaN where a record had none); nil without a distance
    /// channel.
    public let distanceM: [Double]?

    public init(activityId: Int64, polyline: String, pointCount: Int, timeSec: [Double]?, distanceM: [Double]?) {
        self.activityId = activityId
        self.polyline = polyline
        self.pointCount = pointCount
        self.timeSec = timeSec
        self.distanceM = distanceM
    }

    /// Equal when every field matches; a missing distance (NaN) equals a missing distance, as the stored bytes do.
    public static func == (lhs: Self, rhs: Self) -> Bool {
        lhs.activityId == rhs.activityId && lhs.polyline == rhs.polyline && lhs.pointCount == rhs.pointCount
            && sameSamples(lhs.timeSec, rhs.timeSec) && sameSamples(lhs.distanceM, rhs.distanceM)
    }

    private static func sameSamples(_ lhs: [Double]?, _ rhs: [Double]?) -> Bool {
        guard let lhs, let rhs else { return lhs == nil && rhs == nil }
        return lhs.count == rhs.count && zip(lhs, rhs).allSatisfy { $0 == $1 || ($0.isNaN && $1.isNaN) }
    }
}

extension StrideEngine {
    /// The points of a stored route's encoded polyline, in order (`Polyline.decode`, precision 5).
    public func decodeRoute(_ polyline: String) throws -> [RoutePoint] {
        try Bridge.call { try Bridge.kotlin.decodePolyline(polyline: polyline) }
            .map { RoutePoint(lat: $0.lat, lng: $0.lng) }
    }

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
