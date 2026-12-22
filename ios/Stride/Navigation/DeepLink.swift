import Foundation
import StrideEngine

/// Where to go: a top-level destination, the routes pushed on its stack and, for Progress, the view to show.
struct NavigationTarget: Equatable, Sendable {
    var destination: TopLevelDestination
    var path: [Route] = []
    /// The Progress view to show; nil keeps the current one (every non-Progress target).
    var progressSection: ProgressSection?

    /// Today with nothing pushed: where an unknown link lands.
    static let home = NavigationTarget(destination: .today)

    /// Progress on `section`, with `path` pushed.
    static func progress(_ section: ProgressSection, path: [Route] = []) -> NavigationTarget {
        NavigationTarget(destination: .progress, path: path, progressSection: section)
    }
}

/// `stride://` deep links (IOS-023, NAV-032; docs/design/progress.md §6). The paths are the ones Android opens
/// (`android/app/.../navigation/DeepLink.kt`) and the web uses after `#`:
///
/// | Link | Opens |
/// |---|---|
/// | `stride://today` | Today |
/// | `stride://coach`, `coach/<activityId>` | Today → Coach (about that run) |
/// | `stride://coach/metric/<metricId>` | Today → Coach about that metric (NAV-033) |
/// | `stride://plan` | Plan |
/// | `stride://plan/day/<yyyy-MM-dd>` | Plan, at this week (no plan-day screen yet, #928) |
/// | `stride://plan/methods`, `stride://plan/methods/<anchor>` | Plan → Methods |
/// | `stride://progress`, `progress/overview` | Progress, Overview |
/// | `stride://progress/metric/<metricId>` | Progress, Overview → that metric's page |
/// | `stride://progress/runs`, `progress/runs/<activityId>` | Progress, Runs / → that run |
/// | `stride://progress/records` | Progress, Records |
/// | `stride://you` (or `settings`) | You |
/// | `stride://you/profile`, `you/licences`, `you/garmin` | You → Edit profile, Licences, Connect Garmin |
/// | `stride://you/methods`, `you/methods/<anchor>` | You → Methods |
///
/// The links of the five-tab app keep working: `stride://runs` → Progress, Runs; `runs/<activityId>` → that run;
/// `runs/races` → Progress, Records; `stride://fitness` → Progress, Overview. Anything else (another scheme, an
/// unknown host or path, a malformed id, date, metric or anchor) opens Today.
enum DeepLink {
    static let scheme = "stride"

    /// The anchors of the methods page the app links to (Android's `MethodsRoute`, IOS-048's `MethodsAnchor`).
    static let methodsAnchors: Set<String> = Set(MethodsAnchor.allCases.map(\.id))

    /// The engine's metric ids (`MetricId`), the only ones a metric link opens.
    static let metricIds: Set<String> = Set(MetricId.allCases.map(\.rawValue))

    static func target(for url: URL) -> NavigationTarget {
        guard
            let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
            components.scheme?.lowercased() == scheme,
            let host = components.host?.lowercased(), !host.isEmpty
        else {
            return .home
        }
        let segments = components.path.split(separator: "/").map(String.init)
        return target(host: host, segments: segments) ?? .home
    }

    private static func target(host: String, segments: [String]) -> NavigationTarget? {
        switch host {
        case "today":
            return segments.isEmpty ? NavigationTarget(destination: .today) : nil
        case "coach":
            return coach(segments)
        case "plan":
            return plan(segments)
        case "progress":
            return progress(segments)
        case "you", "settings":
            return you(segments)
        // The Runs and Fitness tabs of the five-tab app (before NAV-032).
        case "runs":
            return runs(segments)
        case "fitness":
            return segments.isEmpty ? .progress(.overview) : nil
        default:
            return nil
        }
    }

    private static func coach(_ segments: [String]) -> NavigationTarget? {
        switch segments.count {
        case 0:
            return NavigationTarget(destination: .today, path: [.coach(activityId: nil)])
        case 1:
            guard let id = activityID(segments[0]) else { return nil }
            return NavigationTarget(destination: .today, path: [.coach(activityId: id)])
        case 2:
            // The coach about one Progress metric, with that metric's engine facts (NAV-033, Android NAV-022), over
            // the metric page's default range.
            guard segments[0] == "metric", metricIds.contains(segments[1]) else { return nil }
            return NavigationTarget(destination: .today, path: [.coach(metric: segments[1])])
        default:
            return nil
        }
    }

    private static func plan(_ segments: [String]) -> NavigationTarget? {
        switch segments.first {
        case nil:
            return NavigationTarget(destination: .plan)
        case "day":
            guard segments.count == 2, isDayKey(segments[1]) else { return nil }
            // The links on the calendar events Stride adds. There is no plan-day screen yet, so the day opens the
            // plan itself rather than a placeholder (#928).
            return NavigationTarget(destination: .plan)
        case "methods":
            return methods(Array(segments.dropFirst())).map { NavigationTarget(destination: .plan, path: [$0]) }
        default:
            return nil
        }
    }

    private static func progress(_ segments: [String]) -> NavigationTarget? {
        switch segments.first {
        case nil:
            return .progress(.overview)
        case "overview":
            return segments.count == 1 ? .progress(.overview) : nil
        case "metric":
            guard segments.count == 2, metricIds.contains(segments[1]) else { return nil }
            return .progress(.overview, path: [.metric(id: segments[1])])
        case "runs":
            return runs(Array(segments.dropFirst()))
        case "records":
            return segments.count == 1 ? .progress(.records) : nil
        default:
            return nil
        }
    }

    /// `progress/runs[/<id>]`, and the old `runs[/<id>|/races]`.
    private static func runs(_ segments: [String]) -> NavigationTarget? {
        guard let first = segments.first else {
            return .progress(.runs)
        }
        guard segments.count == 1 else { return nil }
        if first == "races" {
            return .progress(.records)
        }
        guard let id = activityID(first) else { return nil }
        return .progress(.runs, path: [.activityDetail(activityId: id)])
    }

    private static func you(_ segments: [String]) -> NavigationTarget? {
        guard let first = segments.first else {
            return NavigationTarget(destination: .you)
        }
        let route: Route?
        switch first {
        case "profile": route = segments.count == 1 ? .profileEdit : nil
        case "licences": route = segments.count == 1 ? .licences : nil
        case "garmin": route = segments.count == 1 ? .connectGarmin : nil
        case "methods": route = methods(Array(segments.dropFirst()))
        default: route = nil
        }
        return route.map { NavigationTarget(destination: .you, path: [$0]) }
    }

    /// The methods page with no anchor, or at one of the anchors the app links to.
    private static func methods(_ anchor: [String]) -> Route? {
        switch anchor.count {
        case 0:
            return .methods(anchor: nil)
        case 1:
            guard methodsAnchors.contains(anchor[0]) else { return nil }
            return .methods(anchor: anchor[0])
        default:
            return nil
        }
    }

    /// A positive activity id made of digits only.
    private static func activityID(_ text: String) -> Int64? {
        guard !text.isEmpty, text.allSatisfy(isDigit), let id = Int64(text), id > 0 else { return nil }
        return id
    }

    private static func isDigit(_ character: Character) -> Bool {
        character.isASCII && character.isNumber
    }

    /// The shape of the engine's day key, `yyyy-MM-dd`. Only the shape is checked here: the
    /// plan screen asks the engine about the day itself.
    static func isDayKey(_ text: String) -> Bool {
        let characters = Array(text)
        guard characters.count == 10 else { return false }
        return characters.enumerated().allSatisfy { index, character in
            index == 4 || index == 7 ? character == "-" : isDigit(character)
        }
    }
}
