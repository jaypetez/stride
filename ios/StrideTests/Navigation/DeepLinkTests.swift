import Foundation
import Testing

@testable import Stride

/// `stride://` deep links (IOS-023, NAV-032): each known link opens its screen, the links of the five-tab app redirect
/// to where their screens are now, and anything else opens Today. The paths are Android's (`DeepLinkTest.kt`).
@Suite("Deep links")
struct DeepLinkTests {
    private static func target(_ link: String) throws -> NavigationTarget {
        let url = try #require(URL(string: link))
        return DeepLink.target(for: url)
    }

    @Test("Each top-level link opens its destination with nothing pushed")
    func topLevel() throws {
        #expect(try Self.target("stride://today") == NavigationTarget(destination: .today))
        #expect(try Self.target("stride://plan") == NavigationTarget(destination: .plan))
        #expect(try Self.target("stride://progress") == .progress(.overview))
        #expect(try Self.target("stride://you") == NavigationTarget(destination: .you))
        #expect(try Self.target("stride://settings") == NavigationTarget(destination: .you))
        #expect(try Self.target("STRIDE://Plan/") == NavigationTarget(destination: .plan))
        #expect(try Self.target("STRIDE://Progress/") == .progress(.overview))
    }

    @Test("Progress links pick the view and push the metric or run")
    func progress() throws {
        #expect(try Self.target("stride://progress/overview") == .progress(.overview))
        #expect(try Self.target("stride://progress/runs") == .progress(.runs))
        #expect(try Self.target("stride://progress/records") == .progress(.records))
        #expect(
            try Self.target("stride://progress/runs/42") == .progress(.runs, path: [.activityDetail(activityId: 42)]))
        #expect(try Self.target("stride://progress/metric/form") == .progress(.overview, path: [.metric(id: "form")]))
        #expect(
            try Self.target("stride://progress/metric/loadRatio")
                == NavigationTarget(
                    destination: .progress, path: [.metric(id: "loadRatio")], progressSection: .overview))
    }

    @Test("The five-tab app's links land on the new places")
    func oldLinksRedirect() throws {
        #expect(try Self.target("stride://runs") == .progress(.runs))
        #expect(try Self.target("stride://runs/42") == .progress(.runs, path: [.activityDetail(activityId: 42)]))
        #expect(try Self.target("stride://runs/races") == .progress(.records))
        #expect(try Self.target("stride://progress/runs/races") == .progress(.records))
        #expect(try Self.target("stride://fitness") == .progress(.overview))
        #expect(
            try Self.target("stride://settings/profile") == NavigationTarget(destination: .you, path: [.profileEdit]))
    }

    @Test("Detail links push their screen on the right destination")
    func details() throws {
        #expect(try Self.target("stride://plan/methods").path == [.methods(anchor: nil)])
        #expect(try Self.target("stride://plan/methods/vdot").path == [.methods(anchor: "vdot")])
        #expect(try Self.target("stride://coach").destination == .today)
        #expect(try Self.target("stride://coach").path == [.coach(activityId: nil)])
        #expect(try Self.target("stride://coach/7").path == [.coach(activityId: 7)])
        #expect(
            try Self.target("stride://coach/metric/form")
                == NavigationTarget(destination: .today, path: [.coach(metric: "form")]))
        // The coach it opens explains form over the metric page's default range (NAV-033).
        #expect(CoachMetric(id: "form", range: nil) == CoachMetric(id: .form, range: .threeMonths))
        #expect(CoachMetric(id: "form", range: "1y") == CoachMetric(id: .form, range: .oneYear))
        #expect(CoachMetric(id: "unknown", range: "1y") == nil)
        #expect(CoachMetric(id: nil, range: nil) == nil)
        #expect(try Self.target("stride://you/profile").path == [.profileEdit])
        #expect(try Self.target("stride://you/licences").path == [.licences])
        #expect(try Self.target("stride://you/garmin").path == [.connectGarmin])
        #expect(
            try Self.target("stride://you/methods")
                == NavigationTarget(destination: .you, path: [.methods(anchor: nil)]))
        #expect(try Self.target("stride://you/methods/caps").path == [.methods(anchor: "caps")])
    }

    @Test("Links other than Progress's keep the current Progress view")
    func otherLinksKeepTheView() throws {
        #expect(try Self.target("stride://plan").progressSection == nil)
        #expect(try Self.target("stride://you/methods").progressSection == nil)
        #expect(try Self.target("stride://coach/metric/form").progressSection == nil)
        #expect(try Self.target("stride://nowhere").progressSection == nil)
    }

    @Test(
        "Unknown or malformed links open Today",
        arguments: [
            "stride://",
            "stride://nowhere",
            "stride://today/extra",
            "stride://fitness/extra",
            "stride://runs/0",
            "stride://runs/-3",
            "stride://runs/abc",
            "stride://runs/42/more",
            "stride://runs/races/more",
            "stride://progress/extra",
            "stride://progress/overview/extra",
            "stride://progress/metric",
            "stride://progress/metric/unknown",
            "stride://progress/metric/form/extra",
            "stride://progress/runs/0",
            "stride://progress/runs/abc",
            "stride://progress/records/extra",
            "stride://plan/day",
            "stride://plan/day/2026-1-14",
            "stride://plan/day/14-12-2026",
            "stride://plan/day/2026-12-14/extra",
            "stride://plan/day/2026-02-30",
            "stride://plan/day/2026-12-14/-1",
            "stride://plan/day/2026-12-14/100",
            "stride://plan/day/2026-12-14/1/extra",
            "stride://plan/day/tomorrow",
            "stride://plan/week/2026-13-01",
            "stride://plan/week/this",
            "stride://plan/week/2026-12-14/extra",
            "stride://plan/edit/extra",
            "stride://plan/fuel/extra",
            "stride://plan/strength/a%20b",
            "stride://plan/strength/%C3%A9",
            "stride://plan/strength/hips/extra",
            "stride://plan/race/night",
            "stride://plan/race/day/extra",
            "stride://race/night",
            "stride://plan/methods/unknown",
            "stride://plan/methods/vdot/extra",
            "stride://coach/x",
            "stride://coach/metric",
            "stride://coach/metric/unknown",
            "stride://coach/run/7",
            "stride://coach/session",
            "stride://coach/session/2026-02-30",
            "stride://today/readiness/extra",
            "stride://today/checkin/extra",
            "stride://you/goal/extra",
            "stride://you/health/extra",
            "stride://you/secrets",
            "stride://you/profile/extra",
            "stride://you/methods/unknown",
            "https://example.com/plan",
            "plan/day/2026-12-14",
        ]
    )
    func unknown(link: String) throws {
        #expect(try Self.target(link) == .home)
    }

    @Test("A strength session's id is 1 to 64 plain characters")
    func strengthIds() throws {
        let longest = String(repeating: "a", count: 64)
        let url = try #require(URL(string: "stride://plan/strength/\(longest)"))
        let tooLong = try #require(URL(string: "stride://plan/strength/\(longest)a"))
        #expect(DeepLink.fullTarget(for: url, today: "2026-12-17")?.path == [.strength(sessionId: longest)])
        #expect(DeepLink.fullTarget(for: tooLong, today: "2026-12-17") == nil)
    }

    @Test("A day is a real date, and its week starts on Monday")
    func days() {
        #expect(DeepLink.isDay("2026-12-14"))
        #expect(DeepLink.isDay("2028-02-29"))
        #expect(!DeepLink.isDay("2026-02-29"))
        #expect(!DeepLink.isDay("2026-00-10"))
        #expect(!DeepLink.isDay("2026-12-1"))
        #expect(!DeepLink.isDay("2026/12/14"))
        #expect(!DeepLink.isDay("２０２６-12-14"))
        #expect(DeepLink.monday(of: "2026-12-14") == "2026-12-14")
        #expect(DeepLink.monday(of: "2026-12-20") == "2026-12-14")
        #expect(DeepLink.monday(of: "2027-01-01") == "2026-12-28")
        #expect(DeepLink.monday(of: "2026-02-30") == nil)
    }

    @Test("Every engine metric has a Progress link")
    func everyMetricLinks() throws {
        for metric in DeepLink.metricIds.sorted() {
            let target = try Self.target("stride://progress/metric/\(metric)")
            #expect(target == .progress(.overview, path: [.metric(id: metric)]), "\(metric)")
        }
        #expect(DeepLink.metricIds.contains("form"))
    }
}

/// One window's navigation model (IOS-023, NAV-032).
@MainActor
@Suite("App navigation")
struct AppNavigationTests {
    @Test("A new window opens on Today with empty stacks and Progress on Overview")
    func initialState() {
        let navigation = AppNavigation()
        #expect(navigation.selected == .today)
        #expect(navigation.progressSection == .overview)
        #expect(TopLevelDestination.allCases.allSatisfy { navigation.path(for: $0).isEmpty })
        #expect(navigation.state == NavigationState())
    }

    @Test("Opening a link selects its destination and keeps the other stacks")
    func openKeepsOtherStacks() throws {
        let navigation = AppNavigation()
        navigation.setPath([.activityDetail(activityId: 4)], for: .progress)
        let dayLink = try #require(URL(string: "stride://plan/day/2026-12-14"))
        let unknownLink = try #require(URL(string: "stride://unknown"))
        navigation.setPath([.methods(anchor: "caps")], for: .plan)
        navigation.open(url: dayLink)
        #expect(navigation.selected == .plan)
        #expect(navigation.path(for: .plan) == [.session(date: "2026-12-14", index: 0)])
        #expect(navigation.path(for: .progress) == [.activityDetail(activityId: 4)])

        navigation.open(NavigationTarget(destination: .plan, path: [.methods(anchor: "vdot")]))
        navigation.open(url: unknownLink)
        #expect(navigation.selected == .today)
        #expect(navigation.path(for: .plan) == [.methods(anchor: "vdot")])
    }

    @Test("A plan-day route saved by an older version is not restored as a placeholder (#928)")
    func restoreDropsPlanDay() {
        let navigation = AppNavigation()
        let saved = NavigationState(
            selected: .plan,
            paths: [.plan: [.planDay(date: "2026-12-14")], .progress: [.activityDetail(activityId: 3)]])
        navigation.restore(saved)
        #expect(navigation.selected == .plan)
        #expect(navigation.path(for: .plan).isEmpty)
        #expect(navigation.path(for: .progress) == [.activityDetail(activityId: 3)])
        #expect(
            navigation.state == NavigationState(selected: .plan, paths: [.progress: [.activityDetail(activityId: 3)]]))
    }

    @Test("A Progress link picks the view; other links keep it")
    func progressLinksPickTheView() throws {
        let navigation = AppNavigation()
        navigation.open(url: try #require(URL(string: "stride://runs/races")))
        #expect(navigation.selected == .progress)
        #expect(navigation.progressSection == .records)
        #expect(navigation.path(for: .progress).isEmpty)

        navigation.open(url: try #require(URL(string: "stride://plan")))
        #expect(navigation.progressSection == .records)

        navigation.open(url: try #require(URL(string: "stride://runs/42")))
        #expect(navigation.selected == .progress)
        #expect(navigation.progressSection == .runs)
        #expect(navigation.path(for: .progress) == [.activityDetail(activityId: 42)])

        navigation.open(url: try #require(URL(string: "stride://fitness")))
        #expect(navigation.progressSection == .overview)
        #expect(navigation.path(for: .progress).isEmpty)
    }

    @Test("The Progress view survives switching tabs and is saved with the window")
    func progressViewIsKept() throws {
        let navigation = AppNavigation()
        navigation.selected = .progress
        navigation.progressSection = .runs
        navigation.selected = .plan
        navigation.selected = .progress
        #expect(navigation.progressSection == .runs)

        let data = try #require(navigation.state.encoded())
        let restored = AppNavigation()
        let saved = try #require(NavigationState.decoded(from: data))
        restored.restore(saved)
        #expect(restored.selected == .progress)
        #expect(restored.progressSection == .runs)
    }

    @Test("A saved state restores the same screen, and empty stacks are not saved")
    func saveAndRestore() throws {
        let first = AppNavigation()
        first.open(.progress(.runs, path: [.activityDetail(activityId: 3)]))
        first.setPath([], for: .plan)
        let data = try #require(first.state.encoded())

        let restored = AppNavigation()
        let saved = try #require(NavigationState.decoded(from: data))
        restored.restore(saved)
        #expect(restored.state == first.state)
        #expect(restored.selected == .progress)
        #expect(restored.progressSection == .runs)
        #expect(restored.path(for: .progress) == [.activityDetail(activityId: 3)])
        #expect(Array(first.state.paths.keys) == [.progress])
    }

    @Test("Two windows navigate independently")
    func windowsAreIndependent() {
        let left = AppNavigation()
        let right = AppNavigation()
        left.open(NavigationTarget(destination: .plan, path: [.methods(anchor: "caps")]))
        right.open(.progress(.records))
        #expect(left.selected == .plan)
        #expect(left.progressSection == .overview)
        #expect(right.selected == .progress)
        #expect(right.progressSection == .records)
        #expect(right.path(for: .plan).isEmpty)
        #expect(left.state != right.state)
    }
}
