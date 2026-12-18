import Foundation

/// Where to go: a top-level destination and the routes pushed on its stack.
struct NavigationTarget: Equatable, Sendable {
    var destination: TopLevelDestination
    var path: [Route] = []

    /// Today with nothing pushed: where an unknown link lands.
    static let home = NavigationTarget(destination: .today)
}

/// `stride://` deep links (IOS-023). Each one names a top-level destination and,
/// optionally, a screen on its stack:
///
/// | Link | Opens |
/// |---|---|
/// | `stride://today` | Today |
/// | `stride://coach`, `stride://coach/<activityId>` | Today → Coach |
/// | `stride://runs` | Runs |
/// | `stride://runs/<activityId>` | Runs → the run |
/// | `stride://runs/races` | Runs → Races & records |
/// | `stride://fitness` | Fitness |
/// | `stride://plan` | Plan |
/// | `stride://plan/day/<yyyy-MM-dd>` | Plan, at this week (no plan-day screen yet, #928) |
/// | `stride://plan/methods`, `stride://plan/methods/<anchor>` | Plan → Methods |
/// | `stride://you` (or `settings`) | You |
/// | `stride://you/profile`, `you/licences`, `you/garmin` | You → Edit profile, Licences, Connect Garmin |
///
/// Anything else (another scheme, an unknown host or path, a malformed id or date) opens Today.
enum DeepLink {
    static let scheme = "stride"

    /// The anchors of the methods page the app links to (Android's `MethodsRoute`, IOS-048's `MethodsAnchor`).
    static let methodsAnchors: Set<String> = Set(MethodsAnchor.allCases.map(\.id))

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
        case "runs":
            return runs(segments)
        case "fitness":
            return segments.isEmpty ? NavigationTarget(destination: .fitness) : nil
        case "plan":
            return plan(segments)
        case "you", "settings":
            return you(segments)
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
        default:
            return nil
        }
    }

    private static func runs(_ segments: [String]) -> NavigationTarget? {
        guard let first = segments.first else {
            return NavigationTarget(destination: .runs)
        }
        guard segments.count == 1 else { return nil }
        if first == "races" {
            return NavigationTarget(destination: .runs, path: [.races])
        }
        guard let id = activityID(first) else { return nil }
        return NavigationTarget(destination: .runs, path: [.activityDetail(activityId: id)])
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
            if segments.count == 1 {
                return NavigationTarget(destination: .plan, path: [.methods(anchor: nil)])
            }
            guard segments.count == 2, methodsAnchors.contains(segments[1]) else { return nil }
            return NavigationTarget(destination: .plan, path: [.methods(anchor: segments[1])])
        default:
            return nil
        }
    }

    private static func you(_ segments: [String]) -> NavigationTarget? {
        guard let first = segments.first else {
            return NavigationTarget(destination: .you)
        }
        guard segments.count == 1 else { return nil }
        switch first {
        case "profile": return NavigationTarget(destination: .you, path: [.profileEdit])
        case "licences": return NavigationTarget(destination: .you, path: [.licences])
        case "garmin": return NavigationTarget(destination: .you, path: [.connectGarmin])
        default: return nil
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
