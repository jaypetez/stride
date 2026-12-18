import Foundation
import Testing

@testable import Stride

/// `stride://` deep links (IOS-023): each known link opens its screen; anything else opens Today.
@Suite("Deep links")
struct DeepLinkTests {
    private static func target(_ link: String) throws -> NavigationTarget {
        let url = try #require(URL(string: link))
        return DeepLink.target(for: url)
    }

    @Test("Each top-level link opens its destination with nothing pushed")
    func topLevel() throws {
        #expect(try Self.target("stride://today") == NavigationTarget(destination: .today))
        #expect(try Self.target("stride://runs") == NavigationTarget(destination: .runs))
        #expect(try Self.target("stride://fitness") == NavigationTarget(destination: .fitness))
        #expect(try Self.target("stride://plan") == NavigationTarget(destination: .plan))
        #expect(try Self.target("stride://you") == NavigationTarget(destination: .you))
        #expect(try Self.target("stride://settings") == NavigationTarget(destination: .you))
        #expect(try Self.target("STRIDE://Plan/") == NavigationTarget(destination: .plan))
    }

    @Test("A plan day link opens the plan, not a placeholder (#928)")
    func planDay() throws {
        let target = try Self.target("stride://plan/day/2026-12-14")
        #expect(target == NavigationTarget(destination: .plan))
        #expect(!target.path.contains { $0.isPlanDay })
    }

    @Test("Detail links push their screen on the right destination")
    func details() throws {
        #expect(try Self.target("stride://runs/42").path == [.activityDetail(activityId: 42)])
        #expect(try Self.target("stride://runs/races") == NavigationTarget(destination: .runs, path: [.races]))
        #expect(try Self.target("stride://plan/methods").path == [.methods(anchor: nil)])
        #expect(try Self.target("stride://plan/methods/vdot").path == [.methods(anchor: "vdot")])
        #expect(try Self.target("stride://coach").destination == .today)
        #expect(try Self.target("stride://coach").path == [.coach(activityId: nil)])
        #expect(try Self.target("stride://coach/7").path == [.coach(activityId: 7)])
        #expect(try Self.target("stride://you/profile").path == [.profileEdit])
        #expect(try Self.target("stride://you/licences").path == [.licences])
        #expect(try Self.target("stride://you/garmin").path == [.connectGarmin])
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
            "stride://plan/day",
            "stride://plan/day/2026-1-14",
            "stride://plan/day/14-12-2026",
            "stride://plan/day/2026-12-14/extra",
            "stride://plan/methods/unknown",
            "stride://plan/week",
            "stride://coach/x",
            "stride://you/secrets",
            "https://example.com/plan",
            "plan/day/2026-12-14",
        ]
    )
    func unknown(link: String) throws {
        #expect(try Self.target(link) == .home)
    }

    @Test("Day keys are checked for shape only")
    func dayKeys() {
        #expect(DeepLink.isDayKey("2026-12-14"))
        #expect(!DeepLink.isDayKey("2026-12-1"))
        #expect(!DeepLink.isDayKey("2026/12/14"))
        #expect(!DeepLink.isDayKey("２０２６-12-14"))
    }
}

/// One window's navigation model (IOS-023).
@MainActor
@Suite("App navigation")
struct AppNavigationTests {
    @Test("A new window opens on Today with empty stacks")
    func initialState() {
        let navigation = AppNavigation()
        #expect(navigation.selected == .today)
        #expect(TopLevelDestination.allCases.allSatisfy { navigation.path(for: $0).isEmpty })
        #expect(navigation.state == NavigationState())
    }

    @Test("Opening a link selects its destination and keeps the other stacks")
    func openKeepsOtherStacks() throws {
        let navigation = AppNavigation()
        navigation.setPath([.races], for: .runs)
        let dayLink = try #require(URL(string: "stride://plan/day/2026-12-14"))
        let unknownLink = try #require(URL(string: "stride://unknown"))
        navigation.setPath([.methods(anchor: "caps")], for: .plan)
        navigation.open(url: dayLink)
        #expect(navigation.selected == .plan)
        #expect(navigation.path(for: .plan).isEmpty)
        #expect(navigation.path(for: .runs) == [.races])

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
            paths: [.plan: [.planDay(date: "2026-12-14")], .runs: [.activityDetail(activityId: 3)]])
        navigation.restore(saved)
        #expect(navigation.selected == .plan)
        #expect(navigation.path(for: .plan).isEmpty)
        #expect(navigation.path(for: .runs) == [.activityDetail(activityId: 3)])
        #expect(navigation.state == NavigationState(selected: .plan, paths: [.runs: [.activityDetail(activityId: 3)]]))
    }

    @Test("A saved state restores the same screen, and empty stacks are not saved")
    func saveAndRestore() throws {
        let first = AppNavigation()
        first.open(NavigationTarget(destination: .runs, path: [.activityDetail(activityId: 3)]))
        first.setPath([], for: .plan)
        let data = try #require(first.state.encoded())

        let restored = AppNavigation()
        let saved = try #require(NavigationState.decoded(from: data))
        restored.restore(saved)
        #expect(restored.state == first.state)
        #expect(restored.selected == .runs)
        #expect(restored.path(for: .runs) == [.activityDetail(activityId: 3)])
        #expect(Array(first.state.paths.keys) == [.runs])
    }

    @Test("Two windows navigate independently")
    func windowsAreIndependent() {
        let left = AppNavigation()
        let right = AppNavigation()
        left.open(NavigationTarget(destination: .plan, path: [.methods(anchor: "caps")]))
        right.open(NavigationTarget(destination: .fitness))
        #expect(left.selected == .plan)
        #expect(right.selected == .fitness)
        #expect(right.path(for: .plan).isEmpty)
        #expect(left.state != right.state)
    }
}
