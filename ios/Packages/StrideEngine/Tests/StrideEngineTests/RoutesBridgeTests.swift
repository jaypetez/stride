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

    @Test func storedValuesFallBackToOff() {
        #expect(engine.routeTrimSetting(500) == 500)
        #expect(engine.routeTrimSetting(300) == 0)
        #expect(engine.routeTrimOptions.map(\.label) == ["Off", "200 m", "500 m", "1 km"])
    }
}
