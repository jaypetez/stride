import Foundation
import Testing

@testable import Stride

/// Android's routes and links on iOS (IOS-112): the same pages behind the same paths, and nothing that opens a page
/// before its screen is built.
@Suite("Routes shared with Android")
struct RouteParityTests {
    private static let today = "2026-12-17"

    /// An Android route key (`StrideRoutes.kt`), its twin here, and the link that opens it on both.
    private struct Twin: Sendable {
        let android: String
        let route: Route
        let links: [String]
        /// Why there is no link: Android has none either.
        var noLink: String?
    }

    private static let twins: [Twin] = [
        Twin(android: "TodayRoute", route: .today, links: ["today", "today/checkin"]),
        Twin(android: "ActivitiesRoute", route: .activities, links: ["progress/runs", "runs"]),
        Twin(android: "FitnessRoute", route: .fitness, links: ["progress", "progress/overview", "fitness"]),
        Twin(android: "PlanRoute", route: .plan, links: ["plan"]),
        Twin(android: "SettingsRoute", route: .settings, links: ["you", "settings"]),
        Twin(
            android: "ActivityDetailRoute", route: .activityDetail(activityId: 42),
            links: ["progress/runs/42", "runs/42"]),
        Twin(android: "ConnectGarminRoute", route: .connectGarmin, links: ["you/garmin"]),
        Twin(android: "OnboardingRoute", route: .onboarding, links: [], noLink: "Setup is shown until it is done."),
        Twin(android: "CoachRoute", route: .coach(), links: ["coach"]),
        Twin(android: "CoachRoute", route: .coach(activityId: 42), links: ["coach/42"]),
        Twin(android: "CoachRoute", route: .coach(metric: "form"), links: ["coach/metric/form"]),
        Twin(android: "CoachRoute", route: .coach(sessionDate: "2026-12-17"), links: ["coach/session/2026-12-17"]),
        Twin(android: "CoachRoute", route: .coach(plan: true), links: [], noLink: "Only opened from the Plan tab."),
        Twin(android: "LicencesRoute", route: .licences, links: ["you/licences"]),
        Twin(android: "RacesRoute", route: .races, links: ["progress/records", "runs/races"]),
        Twin(android: "MethodsRoute", route: .methods(anchor: nil), links: ["plan/methods", "you/methods"]),
        Twin(
            android: "MethodsRoute", route: .methods(anchor: "caps"), links: ["plan/methods/caps", "you/methods/caps"]),
        Twin(android: "ProfileEditRoute", route: .profileEdit, links: ["you/profile", "settings/profile"]),
        Twin(android: "GoalRoute", route: .goal, links: ["you/goal"]),
        Twin(android: "AppearanceRoute", route: .appearance, links: ["you/appearance"]),
        Twin(android: "NotificationsRoute", route: .notifications, links: ["you/notifications"]),
        Twin(android: "ConnectionsRoute", route: .connections, links: ["you/connections"]),
        Twin(android: "ConnectHealthRoute", route: .connectHealth, links: ["you/health"]),
        Twin(android: "DataPrivacyRoute", route: .dataPrivacy, links: ["you/data"]),
        Twin(android: "AboutRoute", route: .about, links: ["you/about"]),
        Twin(android: "MetricDetailRoute", route: .metric(id: "form"), links: ["progress/metric/form"]),
        Twin(android: "MetricDetailRoute", route: .metric(id: "runningLoad"), links: ["progress/metric/runningLoad"]),
        Twin(android: "MetricDetailRoute", route: .metric(id: "durability"), links: ["progress/metric/durability"]),
        Twin(
            android: "SessionRoute", route: .session(date: "2026-12-17", index: 0),
            links: ["plan/day/2026-12-17", "plan/day/2026-12-17/0", "plan/day/today"]),
        Twin(android: "SessionRoute", route: .session(date: "2026-12-17", index: 1), links: ["plan/day/2026-12-17/1"]),
        Twin(android: "WeekRoute", route: .week(), links: ["plan/week"]),
        Twin(
            android: "WeekRoute", route: .week(weekStart: "2026-12-14"),
            links: ["plan/week/2026-12-17", "plan/week/2026-12-14"]),
        Twin(android: "RaceRoute", route: .race, links: ["plan/race", "race"]),
        Twin(android: "RaceDayRoute", route: .raceDay, links: ["plan/race/day", "race/day"]),
        Twin(android: "RacePacingRoute", route: .racePacing, links: [], noLink: "Only opened from the race pages."),
        Twin(android: "PlanEditRoute", route: .planEdit, links: ["plan/edit"]),
        Twin(android: "FuelRoute", route: .fuel, links: ["plan/fuel"]),
        Twin(android: "StrengthRoute", route: .strength(), links: ["plan/strength"]),
        Twin(android: "StrengthRoute", route: .strength(sessionId: "hips-a"), links: ["plan/strength/hips-a"]),
        Twin(android: "ReadinessRoute", route: .readiness, links: ["today/readiness"]),
        Twin(android: "ShoesRoute", route: .shoes, links: [], noLink: "Only opened from You and a run."),
    ]

    /// Android's routes without a twin, and why.
    private static let notOnIOS: [String: String] = [
        "ActivityRouteMapRoute": "The run's full-screen map covers the run page here; it is not a page of its own."
    ]

    /// Routes only iOS has, and why.
    private static let onlyOnIOS: [String: String] = [
        "progress": "The Progress tab's root; Android uses the shown view's own route.",
        "planDay": "Saved by older versions of this app; the session page took its place.",
    ]

    private static func url(_ path: String) throws -> URL { try #require(URL(string: "stride://\(path)")) }

    private static func name(_ route: Route) -> String {
        String(String(describing: route).prefix { $0 != "(" })
    }

    /// The page a target ends on: the top of its stack, else Progress's view, else the tab's root.
    private static func page(of target: NavigationTarget) -> Route {
        if let top = target.path.last { return top }
        if target.destination == .progress { return (target.progressSection ?? .overview).screen }
        return target.destination.route
    }

    private static func repo(_ path: String) -> URL {
        var root = URL(fileURLWithPath: #filePath)
        for _ in 0..<4 { root.deleteLastPathComponent() }
        return root.appending(path: path)
    }

    @Test("Every Android route has its twin here, or a reason why not")
    func everyAndroidRoute() throws {
        let source = try String(
            contentsOf: Self.repo("android/core/navigation/src/main/kotlin/org/stride/core/navigation/StrideRoutes.kt"),
            encoding: .utf8)
        let keys = source.matches(of: #/data (?:object|class) (\w+Route)(?:\([^)]*\))? : NavKey/#).map {
            String($0.output.1)
        }
        #expect(keys.count > 25)
        let known = Set(Self.twins.map(\.android)).union(Self.notOnIOS.keys)
        #expect(Set(keys) == known)
    }

    @Test("Every route here is Android's, or has a reason why not")
    func everyRouteHere() {
        let twins = Set(Self.twins.map { Self.name($0.route) })
        let here = Set(RouteTests.oneOfEach.map(Self.name))
        #expect(here == twins.union(Self.onlyOnIOS.keys))
    }

    @Test("Android's link paths open the same pages here")
    func links() throws {
        for twin in Self.twins {
            #expect(twin.links.isEmpty == (twin.noLink != nil), "\(twin.route)")
            for link in twin.links {
                let target = DeepLink.fullTarget(for: try Self.url(link), today: Self.today)
                let page = target.map(Self.page(of:))
                #expect(page == twin.route, "\(link)")
            }
        }
    }

    @Test("Race day and Apple Health open over their parent, so back returns to it")
    func parents() throws {
        let race = DeepLink.fullTarget(for: try Self.url("race/day"), today: Self.today)
        #expect(race == NavigationTarget(destination: .plan, path: [.race, .raceDay]))
        let health = DeepLink.fullTarget(for: try Self.url("you/health"), today: Self.today)
        #expect(health == NavigationTarget(destination: .you, path: [.connections, .connectHealth]))
    }

    @Test("A link to a page without a screen opens its tab, never a placeholder")
    func unbuiltPagesOpenTheirTab() throws {
        let tabs: [String: TopLevelDestination] = [
            "today": .today, "coach": .today, "you": .you, "progress": .progress,
        ]
        for link in Self.twins.flatMap(\.links) {
            let url = try Self.url(link)
            let full = try #require(DeepLink.fullTarget(for: url, today: Self.today))
            let target = DeepLink.target(for: url, today: Self.today)
            #expect(target.destination == full.destination, "\(link)")
            #expect(target.progressSection == full.progressSection, "\(link)")
            let built = full.path.filter { $0.hasScreen }
            #expect(target.path == built, "\(link)")
            if let host = url.host(), let tab = tabs[host] {
                #expect(target.destination == tab, "\(link)")
            }
        }
        // A calendar event's link (#928).
        let day = DeepLink.target(for: try Self.url("plan/day/2026-12-17"), today: Self.today)
        #expect(day.destination == .plan)
        #expect(day.path.allSatisfy { $0.hasScreen })
    }

    /// The navigation's own files, which list every route.
    private static let navigationFiles: Set<String> = ["DestinationScreen.swift", "PlaceholderScreen.swift"]

    /// The unbuilt pages `text` opens: `Route.race`, `path: [.race]`, `NavigationLink(value: .race)`, or
    /// `path: [.progress, .race]` on several lines.
    private static func opens(_ text: String, _ unbuilt: Set<String>) -> [String] {
        let named = text.matches(of: #/\bRoute\.(\w+)/#).map { String($0.output.1) }
        let direct = text.matches(of: #/(?:value|route):\s*\.(\w+)/#).map { String($0.output.1) }
        let paths = text.matches(of: #/(?:path:\s*|setPath\(\s*)\[([^\]]*)\]/#).flatMap { path in
            String(path.output.1).matches(of: #/(?:^|[\s,])\.(\w+)/#).map { String($0.output.1) }
        }
        return (named + direct + paths).filter(unbuilt.contains)
    }

    @Test("Nothing in the app names a page without a screen outside the navigation itself")
    func noLinksToUnbuiltPages() throws {
        let unbuilt = Set(RouteTests.oneOfEach.filter { !$0.hasScreen }.map(Self.name)).subtracting(["onboarding"])
        let folders = [
            "ios/Stride/App", "ios/Stride/Features", "ios/Stride/Import", "ios/Stride/Sync", "ios/Stride/Intents",
            "ios/StrideWidgets",
        ]
        var read = 0
        for folder in folders {
            let files = FileManager.default.enumerator(at: Self.repo(folder), includingPropertiesForKeys: nil)
            for case let file as URL in try #require(files) where file.pathExtension == "swift" {
                guard !Self.navigationFiles.contains(file.lastPathComponent) else { continue }
                let text = try String(contentsOf: file, encoding: .utf8)
                read += 1
                #expect(Self.opens(text, unbuilt).isEmpty, "\(file.lastPathComponent)")
            }
        }
        #expect(read > 50)
    }

    @Test("The search for such links finds each way to write one")
    func findsEveryWayToWriteALink() {
        let unbuilt: Set<String> = ["race", "shoes"]
        #expect(Self.opens("NavigationLink(value: Route.race)", unbuilt) == ["race"])
        #expect(Self.opens("NavigationTarget(destination: .plan, path: [.race])", unbuilt) == ["race"])
        #expect(Self.opens("open(path: [\n    .methods(anchor: nil),\n    .shoes,\n])", unbuilt) == ["shoes"])
        #expect(Self.opens("navigation.setPath([.race], for: .plan)", unbuilt) == ["race"])
        #expect(Self.opens("NavigationLink(value: .shoes)", unbuilt) == ["shoes"])
        #expect(Self.opens("label.race; Tab(value: destination); path: [.plan]", unbuilt).isEmpty)
    }
}

/// A window's stacks never hold a page without a screen (IOS-112).
@MainActor
@Suite("Pages without a screen")
struct UnbuiltPageTests {
    private static let unbuilt = RouteTests.allRoutes.filter { !$0.hasScreen }

    @Test("None can be pushed, opened or restored")
    func neverOnAStack() {
        for route in Self.unbuilt {
            let navigation = AppNavigation()
            navigation.setPath([.methods(anchor: nil), route], for: .plan)
            #expect(navigation.path(for: .plan) == [.methods(anchor: nil)], "\(route)")
            navigation.open(NavigationTarget(destination: .plan, path: [route]))
            #expect(navigation.selected == .plan)
            #expect(navigation.path(for: .plan).isEmpty, "\(route)")

            let saved = NavigationState(selected: .you, paths: [.you: [.licences, route]])
            navigation.restore(saved)
            #expect(navigation.state == NavigationState(selected: .you, paths: [.you: [.licences]]), "\(route)")
            #expect(AppNavigation(state: saved).path(for: .you) == [.licences], "\(route)")
        }
    }

    @Test("What the version before this one saved opens as it was")
    func restoresTheVersionBefore() throws {
        // Every route that version could save, as it wrote them.
        let today = #"[{"coach":{}},{"coach":{"activityId":7}},{"coach":{"metric":"form","range":"4w"}}]"#
        let plan = #"[{"methods":{"anchor":"caps"}},{"methods":{}}]"#
        let progress = #"[{"activityDetail":{"activityId":42}},{"metric":{"id":"form"}}]"#
        let you = #"[{"profileEdit":{}},{"licences":{}},{"connectGarmin":{}}]"#
        let paths = #"{"plan":\#(plan),"progress":\#(progress),"today":\#(today),"you":\#(you)}"#
        let state = #"{"paths":\#(paths),"progressSection":"records","selected":"progress"}"#
        let record = #"{"last":\#(state),"revision":4,"windows":{"a":{"revision":4,"state":\#(state)}}}"#

        let suite = "UnbuiltPageTests.\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defer { defaults.removePersistentDomain(forName: suite) }
        defaults.set(Data(record.utf8), forKey: NavigationStore.key)
        let saved = try #require(NavigationStore(defaults: defaults).load(window: "a"))
        let navigation = AppNavigation()
        navigation.restore(saved)

        #expect(navigation.selected == .progress)
        #expect(navigation.progressSection == .records)
        #expect(
            navigation.path(for: .today)
                == [.coach(), .coach(activityId: 7), .coach(metric: "form", range: "4w")])
        #expect(navigation.path(for: .plan) == [.methods(anchor: "caps"), .methods(anchor: nil)])
        #expect(navigation.path(for: .progress) == [.activityDetail(activityId: 42), .metric(id: "form")])
        #expect(navigation.path(for: .you) == [.profileEdit, .licences, .connectGarmin])
        #expect(navigation.state.encoded() == Data(state.utf8))
    }
}
