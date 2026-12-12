import Foundation
import StrideEngine
import Testing

/// route-trim.json through the facade (MAP-003): the privacy trim and the setting's choices.
@Suite struct RoutesBridgeTests {
    let engine = StrideEngine.shared

    private struct Setting: Encodable {
        let label: String
        let options: [RouteTrimOption]
    }

    @Test func routeTrimGoldenMatches() throws {
        try Golden.replay(
            "route-trim.json",
            [
                "trimRoute": { c in
                    let points = try c.decode([[Double]].self, "points").map { RoutePoint(lat: $0[0], lng: $0[1]) }
                    let out = try engine.trimRoute(points, metres: try #require(c.double("metres")))
                    return try Golden.tree(out.map { [$0.lat, $0.lng] })
                },
                "routeTrimOptions": { _ in
                    try Golden.tree(Setting(label: engine.routeTrimSettingLabel, options: engine.routeTrimOptions))
                },
            ],
            only: ["trimRoute", "routeTrimOptions"])
    }

    @Test func decodesAStoredPolyline() throws {
        // The example from Google's encoded polyline format documentation.
        let points = try engine.decodeRoute("_p~iF~ps|U_ulLnnqC_mqNvxq`@")
        let expected = [
            RoutePoint(lat: 38.5, lng: -120.2),
            RoutePoint(lat: 40.7, lng: -120.95),
            RoutePoint(lat: 43.252, lng: -126.453),
        ]
        #expect(points == expected)
        #expect(try engine.decodeRoute("").isEmpty)
    }

    @Test func routesWithMissingSamplesAreEqual() {
        func route(time: [Double], distance: [Double]?) -> ActivityRoute {
            ActivityRoute(activityId: 1, polyline: "??", pointCount: 2, timeSec: time, distanceM: distance)
        }
        #expect(route(time: [0, 1], distance: [.nan, 3]) == route(time: [0, 1], distance: [.nan, 3]))
        #expect(route(time: [0, 1], distance: [.nan, 3]) != route(time: [0, 1], distance: nil))
        #expect(route(time: [0, 1], distance: [.nan, 3]) != route(time: [0, 2], distance: [.nan, 3]))
        #expect(route(time: [0, 1], distance: [3, 3]) != route(time: [0, 1], distance: [3]))
    }

    @Test func storedValuesFallBackToOff() {
        #expect(engine.routeTrimSetting(500) == 500)
        #expect(engine.routeTrimSetting(300) == 0)
        #expect(engine.routeTrimOptions.map(\.label) == ["Off", "200 m", "500 m", "1 km"])
    }
}
