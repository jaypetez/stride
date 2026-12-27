import Foundation
import Testing

@testable import Stride

/// Route encoding (IOS-023): routes and navigation states are stored per scene, so their JSON
/// must round-trip and keep its shape.
@Suite("Routes")
struct RouteTests {
    /// One route per case.
    static let oneOfEach: [Route] = [
        .today,
        .activities,
        .fitness,
        .plan,
        .settings,
        .progress,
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
        .session(date: "2026-12-17", index: 0),
        .week(),
        .race,
        .raceDay,
        .racePacing,
        .planEdit,
        .fuel,
        .strength(),
        .readiness,
        .shoes,
        .goal,
        .appearance,
        .notifications,
        .connections,
        .connectHealth,
        .dataPrivacy,
        .about,
    ]

    static let allRoutes: [Route] =
        oneOfEach + [
            .coach(activityId: 7), .coach(metric: "form", range: "4w"), .coach(sessionDate: "2026-12-17"),
            .coach(plan: true), .methods(anchor: "vdot"), .metric(id: "runningLoad"), .week(weekStart: "2026-12-14"),
            .strength(sessionId: "hips-a"),
        ]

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
        #expect(try Self.json(Route.coach(metric: "form", range: "4w")) == #"{"coach":{"metric":"form","range":"4w"}}"#)
        // A coach saved before NAV-033 still decodes.
        let saved = Data(#"{"coach":{"activityId":7}}"#.utf8)
        #expect(try JSONDecoder().decode(Route.self, from: saved) == .coach(activityId: 7))
        #expect(try Self.json(Route.methods(anchor: "caps")) == #"{"methods":{"anchor":"caps"}}"#)
        #expect(try Self.json(Route.planDay(date: "2026-12-14")) == #"{"planDay":{"date":"2026-12-14"}}"#)
        #expect(try Self.json(Route.metric(id: "loadRatio")) == #"{"metric":{"id":"loadRatio"}}"#)
        #expect(try Self.json(Route.progress) == #"{"progress":{}}"#)
        // The five-tab app's roots keep their shape, so a window saved with them still decodes.
        #expect(try Self.json(Route.activities) == #"{"activities":{}}"#)
        #expect(try Self.json(Route.fitness) == #"{"fitness":{}}"#)
        #expect(try Self.json(Route.races) == #"{"races":{}}"#)
    }

    @Test("The stored shape of the redesign's routes is stable")
    func stableRedesignShape() throws {
        #expect(
            try Self.json(Route.session(date: "2026-12-17", index: 1))
                == #"{"session":{"date":"2026-12-17","index":1}}"#)
        #expect(try Self.json(Route.week()) == #"{"week":{}}"#)
        #expect(try Self.json(Route.week(weekStart: "2026-12-14")) == #"{"week":{"weekStart":"2026-12-14"}}"#)
        #expect(try Self.json(Route.strength(sessionId: "hips-a")) == #"{"strength":{"sessionId":"hips-a"}}"#)
        #expect(try Self.json(Route.coach(sessionDate: "2026-12-17")) == #"{"coach":{"sessionDate":"2026-12-17"}}"#)
        #expect(try Self.json(Route.coach(plan: true)) == #"{"coach":{"plan":true}}"#)
        #expect(try Self.json(Route.raceDay) == #"{"raceDay":{}}"#)
    }

    @Test("The redesign's pages carry the tags of TESTTAGS.md")
    func pageTags() {
        #expect(Route.session(date: "2026-12-17", index: 0).screenID == "session.page")
        #expect(Route.readiness.screenID == "readiness.page")
        #expect(Route.planEdit.screenID == "plan.edit.screen")
        #expect(Route.shoes.screenID == "shoes.page")
    }

    @Test("Every route has a title and a distinct screen identifier")
    func titlesAndIdentifiers() {
        let routes = Self.oneOfEach
        #expect(routes.allSatisfy { !$0.title.isEmpty })
        #expect(Set(routes.map(\.screenID)).count == routes.count)
    }

    @Test("The four destinations match Android's order, labels, icons and identifiers")
    func destinations() {
        let destinations = TopLevelDestination.allCases
        #expect(destinations.map(\.label) == ["Today", "Plan", "Progress", "You"])
        #expect(destinations.map(\.route) == [.today, .plan, .progress, .settings])
        #expect(destinations.map(\.icon) == [.sun, .calendar, .heartbeat, .user])
        #expect(destinations.map(\.selectedIcon) == [.sunFill, .calendarFill, .heartbeatFill, .userFill])
        #expect(destinations.map(\.navigationID) == ["nav.today", "nav.plan", "nav.progress", "nav.you"])
        #expect(destinations.map(\.route.screenID) == ["screen.today", "screen.plan", "screen.progress", "screen.you"])
    }

    @Test("Progress has three views, in the switch's order, with stable identifiers")
    func progressSections() {
        let sections = ProgressSection.allCases
        #expect(sections == [.overview, .runs, .records])
        #expect(
            sections.map(\.segmentID) == [
                "progress.segment.overview", "progress.segment.runs", "progress.segment.records",
            ])
    }

    @Test("A navigation state round-trips, keyed by destination, with the Progress view")
    func stateRoundTrip() throws {
        let paths: [TopLevelDestination: [Route]] = [
            .plan: [.planDay(date: "2026-12-14")],
            .progress: [.activityDetail(activityId: 9), .coach(activityId: 9)],
        ]
        let state = NavigationState(selected: .plan, paths: paths, progressSection: .runs)
        let data = try #require(state.encoded())
        let plan = #""plan":[{"planDay":{"date":"2026-12-14"}}]"#
        let progress = #""progress":[{"activityDetail":{"activityId":9}},{"coach":{"activityId":9}}]"#
        let expected = #"{"paths":{"# + plan + "," + progress + #"},"progressSection":"runs","selected":"plan"}"#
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
