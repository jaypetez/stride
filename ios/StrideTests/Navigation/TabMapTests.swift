import Foundation
import Testing

@testable import Stride

/// The screen a target shows: the top of its stack, else Progress's view, else the destination's root.
private func screen(of target: NavigationTarget) -> Route {
    if let top = target.path.last { return top }
    if target.destination == .progress { return (target.progressSection ?? .overview).screen }
    return target.destination.route
}

/// The tab map (NAV-032, docs/design/progress.md §5): every screen of the five-tab app is reachable in the four-tab
/// one, at the place the map gives it.
@Suite("Tab map")
struct TabMapTests {
    /// A former screen, the link that opens it and the destination it now lives under.
    private struct Place: Sendable {
        let screen: Route
        let link: String
        let destination: TopLevelDestination
    }

    /// Every screen of the five-tab app.
    private static let map: [Place] = [
        Place(screen: .today, link: "stride://today", destination: .today),
        Place(screen: .coach(activityId: nil), link: "stride://coach", destination: .today),
        Place(screen: .coach(activityId: 7), link: "stride://coach/7", destination: .today),
        Place(screen: .fitness, link: "stride://progress/overview", destination: .progress),
        Place(screen: .metric(id: "form"), link: "stride://progress/metric/form", destination: .progress),
        Place(screen: .activities, link: "stride://progress/runs", destination: .progress),
        Place(screen: .activityDetail(activityId: 42), link: "stride://progress/runs/42", destination: .progress),
        Place(screen: .races, link: "stride://progress/records", destination: .progress),
        Place(screen: .plan, link: "stride://plan", destination: .plan),
        // A day link opens the plan itself: the session page has no screen yet (#928).
        Place(screen: .plan, link: "stride://plan/day/2026-12-14", destination: .plan),
        Place(screen: .methods(anchor: "paces"), link: "stride://plan/methods/paces", destination: .plan),
        Place(screen: .methods(anchor: nil), link: "stride://you/methods", destination: .you),
        Place(screen: .settings, link: "stride://you", destination: .you),
        Place(screen: .profileEdit, link: "stride://you/profile", destination: .you),
        Place(screen: .licences, link: "stride://you/licences", destination: .you),
        Place(screen: .connectGarmin, link: "stride://you/garmin", destination: .you),
    ]

    @Test("Four tabs: Today, Plan, Progress, You")
    func fourTabs() {
        #expect(TopLevelDestination.allCases == [.today, .plan, .progress, .you])
    }

    @Test("Every former screen opens where the tab map puts it")
    func everyScreenIsReachable() throws {
        for entry in Self.map {
            let url = try #require(URL(string: entry.link))
            let target = DeepLink.target(for: url)
            #expect(target.destination == entry.destination, "\(entry.link)")
            #expect(screen(of: target) == entry.screen, "\(entry.link)")
        }
    }

    @Test("Progress's views show the former Fitness, Runs and Races & records screens")
    func progressViews() {
        #expect(ProgressSection.allCases.map(\.screen) == [.fitness, .activities, .races])
        #expect(ProgressSection.allCases.map(\.screen.screenID) == ["screen.fitness", "screen.runs", "screen.races"])
    }

    @Test("The former tabs' links open the same screens in Progress")
    func oldTabLinks() throws {
        let old: [(link: String, screen: Route)] = [
            ("stride://runs", .activities),
            ("stride://runs/42", .activityDetail(activityId: 42)),
            ("stride://runs/races", .races),
            ("stride://fitness", .fitness),
        ]
        for entry in old {
            let url = try #require(URL(string: entry.link))
            let target = DeepLink.target(for: url)
            #expect(target.destination == .progress, "\(entry.link)")
            #expect(screen(of: target) == entry.screen, "\(entry.link)")
        }
    }
}

/// A window saved by the five-tab app (Today, Runs, Fitness, Plan, You) restores into the four tabs
/// (docs/design/progress.md §6, "Restored state after the update").
@Suite("Restoring a five-tab window")
struct LegacyNavigationTests {
    private static func decode(_ json: String) -> NavigationState? {
        NavigationState.decoded(from: Data(json.utf8))
    }

    @Test("A selected Runs tab opens Progress on Runs, its run kept")
    func runsTab() {
        #expect(
            Self.decode(#"{"paths":{},"selected":"runs"}"#)
                == NavigationState(selected: .progress, progressSection: .runs))
        let state = Self.decode(#"{"paths":{"runs":[{"activityDetail":{"activityId":3}}]},"selected":"runs"}"#)
        #expect(
            state
                == NavigationState(
                    selected: .progress, paths: [.progress: [.activityDetail(activityId: 3)]], progressSection: .runs))
    }

    @Test("A pushed Races & records screen becomes the Records view")
    func racesBecomeRecords() {
        let races = Self.decode(#"{"paths":{"runs":[{"races":{}}]},"selected":"runs"}"#)
        #expect(races == NavigationState(selected: .progress, progressSection: .records))
        let record = Self.decode(
            #"{"paths":{"runs":[{"races":{}},{"activityDetail":{"activityId":5}}]},"selected":"runs"}"#)
        #expect(
            record
                == NavigationState(
                    selected: .progress, paths: [.progress: [.activityDetail(activityId: 5)]],
                    progressSection: .records))
    }

    @Test("A selected Fitness tab opens Progress on Overview, its metric page kept")
    func fitnessTab() {
        #expect(Self.decode(#"{"paths":{},"selected":"fitness"}"#) == NavigationState(selected: .progress))
        let state = Self.decode(#"{"paths":{"fitness":[{"metric":{"id":"form"}}]},"selected":"fitness"}"#)
        #expect(
            state
                == NavigationState(
                    selected: .progress, paths: [.progress: [.metric(id: "form")]], progressSection: .overview)
        )
    }

    @Test("The selected old tab's stack wins; else Runs'; the other tabs keep theirs")
    func oneProgressStack() {
        let paths =
            #"{"fitness":[{"metric":{"id":"vdot"}}],"plan":[{"planDay":{"date":"2026-12-14"}}],"#
            + #""runs":[{"activityDetail":{"activityId":3}}]}"#
        let onPlan = Self.decode(#"{"paths":"# + paths + #","selected":"plan"}"#)
        #expect(onPlan?.selected == .plan)
        #expect(onPlan?.paths[.plan] == [.planDay(date: "2026-12-14")])
        #expect(onPlan?.paths[.progress] == [.activityDetail(activityId: 3)])
        #expect(onPlan?.progressSection == .runs)

        let onFitness = Self.decode(#"{"paths":"# + paths + #","selected":"fitness"}"#)
        #expect(onFitness?.selected == .progress)
        #expect(onFitness?.paths[.progress] == [.metric(id: "vdot")])
        #expect(onFitness?.progressSection == .overview)

        let onToday = Self.decode(#"{"paths":{"fitness":[{"metric":{"id":"vdot"}}]},"selected":"today"}"#)
        #expect(onToday?.selected == .today)
        #expect(onToday?.paths[.progress] == [.metric(id: "vdot")])
        #expect(onToday?.progressSection == .overview)
    }

    @Test("Today, Plan and You restore as they were")
    func unchangedTabs() {
        #expect(Self.decode(#"{"paths":{},"selected":"plan"}"#) == NavigationState(selected: .plan))
        let you = Self.decode(#"{"paths":{"you":[{"licences":{}}]},"selected":"you"}"#)
        #expect(you == NavigationState(selected: .you, paths: [.you: [.licences]]))
    }

    @Test("An unknown destination still opens Today")
    func unknownDestination() {
        #expect(Self.decode(#"{"paths":{},"selected":"nowhere"}"#) == nil)
        #expect(Self.decode(#"{"selected":"plan"}"#) == nil)
    }

    @Test("A window record saved by the five-tab app restores through the navigation store")
    func throughTheStore() throws {
        let suite = "LegacyNavigationTests.\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defaults.removePersistentDomain(forName: suite)
        let old = #"{"paths":{"runs":[{"races":{}}]},"selected":"runs"}"#
        let record = #"{"last":"# + old + #","revision":1,"windows":{"a":{"revision":1,"state":"# + old + "}}}"
        defaults.set(Data(record.utf8), forKey: NavigationStore.key)
        let store = NavigationStore(defaults: defaults)
        #expect(store.load(window: "a") == NavigationState(selected: .progress, progressSection: .records))
        #expect(store.load(window: "lost") == NavigationState(selected: .progress, progressSection: .records))
    }
}
