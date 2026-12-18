import Foundation
import Testing

@testable import Stride

/// Route encoding (IOS-023): routes and navigation states are stored per scene, so their JSON
/// must round-trip and keep its shape.
@Suite("Routes")
struct RouteTests {
    /// One route per case.
    private static let oneOfEach: [Route] = [
        .today,
        .activities,
        .fitness,
        .plan,
        .settings,
        .activityDetail(activityId: 42),
        .connectGarmin,
        .onboarding,
        .coach(activityId: nil),
        .licences,
        .races,
        .methods(anchor: nil),
        .profileEdit,
        .planDay(date: "2026-12-14"),
        .metric(id: "form"),
    ]

    static let allRoutes: [Route] = oneOfEach + [.coach(activityId: 7), .methods(anchor: "vdot")]

    private static func json(_ value: some Encodable) throws -> String? {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        let data = try encoder.encode(value)
        return String(bytes: data, encoding: .utf8)
    }

    @Test("Every route survives an encode and decode", arguments: RouteTests.allRoutes)
    func roundTrip(route: Route) throws {
        let data = try JSONEncoder().encode(route)
        #expect(try JSONDecoder().decode(Route.self, from: data) == route)
    }

    @Test("The stored shape of routes is stable")
    func stableShape() throws {
        #expect(try Self.json(Route.today) == #"{"today":{}}"#)
        #expect(try Self.json(Route.activityDetail(activityId: 42)) == #"{"activityDetail":{"activityId":42}}"#)
        #expect(try Self.json(Route.coach(activityId: nil)) == #"{"coach":{}}"#)
        #expect(try Self.json(Route.methods(anchor: "caps")) == #"{"methods":{"anchor":"caps"}}"#)
        #expect(try Self.json(Route.planDay(date: "2026-12-14")) == #"{"planDay":{"date":"2026-12-14"}}"#)
        #expect(try Self.json(Route.metric(id: "loadRatio")) == #"{"metric":{"id":"loadRatio"}}"#)
    }

    @Test("Every route has a title and a distinct screen identifier")
    func titlesAndIdentifiers() {
        let routes = Self.oneOfEach
        #expect(routes.allSatisfy { !$0.title.isEmpty })
        #expect(Set(routes.map(\.screenID)).count == routes.count)
    }

    @Test("The five destinations match Android's order, labels and icons")
    func destinations() {
        let destinations = TopLevelDestination.allCases
        let selectedIcons: [StrideIcon] = [.sunFill, .personSimpleRunFill, .heartbeatFill, .calendarFill, .userFill]
        #expect(destinations.map(\.label) == ["Today", "Runs", "Fitness", "Plan", "You"])
        #expect(destinations.map(\.route) == [.today, .activities, .fitness, .plan, .settings])
        #expect(destinations.map(\.icon) == [.sun, .personSimpleRun, .heartbeat, .calendar, .user])
        #expect(destinations.map(\.selectedIcon) == selectedIcons)
    }

    @Test("A navigation state round-trips, keyed by destination")
    func stateRoundTrip() throws {
        let paths: [TopLevelDestination: [Route]] = [
            .plan: [.planDay(date: "2026-12-14")],
            .runs: [.activityDetail(activityId: 9), .races],
        ]
        let state = NavigationState(selected: .plan, paths: paths)
        let data = try #require(state.encoded())
        let plan = #""plan":[{"planDay":{"date":"2026-12-14"}}]"#
        let runs = #""runs":[{"activityDetail":{"activityId":9}},{"races":{}}]"#
        let expected = #"{"paths":{"# + plan + "," + runs + #"},"selected":"plan"}"#
        #expect(NavigationState.decoded(from: data) == state)
        #expect(String(bytes: data, encoding: .utf8) == expected)
    }

    @Test("Missing or unreadable saved state gives nil, so the window opens on Today")
    func unreadableState() {
        #expect(NavigationState.decoded(from: nil) == nil)
        #expect(NavigationState.decoded(from: Data("not json".utf8)) == nil)
        #expect(NavigationState.decoded(from: Data(#"{"selected":"nowhere","paths":{}}"#.utf8)) == nil)
    }
}
