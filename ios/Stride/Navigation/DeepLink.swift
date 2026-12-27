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

/// `stride://` deep links (IOS-023, NAV-032, IOS-112; docs/design/progress.md §6). The paths are the ones Android opens
/// (`android/app/.../navigation/DeepLink.kt`) and the web uses after `#`:
///
/// | Link | Opens |
/// |---|---|
/// | `stride://today`, `today/checkin` | Today |
/// | `stride://today/readiness` | Today → Readiness |
/// | `stride://coach`, `coach/<activityId>` | Today → Coach (about that run) |
/// | `stride://coach/metric/<metricId>` | Today → Coach about that metric (NAV-033) |
/// | `stride://coach/session/<yyyy-MM-dd>` | Today → Coach about that day's session |
/// | `stride://plan` | Plan |
/// | `stride://plan/day/<yyyy-MM-dd>`, `plan/day/<yyyy-MM-dd>/<index>`, `plan/day/today` | Plan → that day's session |
/// | `stride://plan/week`, `plan/week/<yyyy-MM-dd>` | Plan → the week holding today / that day |
/// | `stride://plan/edit`, `plan/fuel`, `plan/strength`, `plan/strength/<sessionId>` | Plan → that page |
/// | `stride://plan/race`, `plan/race/day` (or `stride://race`, `race/day`) | Plan → Race / → Race → Race day |
/// | `stride://plan/methods`, `stride://plan/methods/<anchor>` | Plan → Methods |
/// | `stride://progress`, `progress/overview` | Progress, Overview |
/// | `stride://progress/metric/<metricId>` | Progress, Overview → that metric's page |
/// | `stride://progress/runs`, `progress/runs/<activityId>` | Progress, Runs / → that run |
/// | `stride://progress/records` | Progress, Records |
/// | `stride://you` (or `settings`) | You |
/// | `stride://you/profile`, `you/licences`, `you/garmin` | You → Edit profile, Licences, Connect Garmin |
/// | `stride://you/goal`, `you/appearance`, `you/notifications`, `you/data`, `you/about` | You → that page |
/// | `stride://you/connections`, `you/health` | You → Connections / → Connections → Apple Health |
/// | `stride://you/methods`, `you/methods/<anchor>` | You → Methods |
///
/// A page that has no screen yet (`Route.hasScreen`) is left out, so its link opens the tab it belongs to, never a
/// placeholder. The links of the five-tab app keep working: `stride://runs` → Progress, Runs; `runs/<activityId>` →
/// that run; `runs/races` → Progress, Records; `stride://fitness` → Progress, Overview. Anything else (another scheme,
/// an unknown host or path, a malformed id, date, metric or anchor) opens Today.
enum DeepLink {
    static let scheme = "stride"

    /// The anchors of the methods page the app links to (Android's `MethodsRoute`, IOS-048's `MethodsAnchor`).
    static let methodsAnchors: Set<String> = Set(MethodsAnchor.allCases.map(\.id))

    /// The engine's metric ids (`MetricId`), the only ones a metric link opens.
    static let metricIds: Set<String> = Set(MetricId.allCases.map(\.rawValue))

    /// Where `url` goes in this version of the app. `today` is the day `plan/day/today` means.
    static func target(for url: URL, today: String = AppServices.clock.today) -> NavigationTarget {
        var target = fullTarget(for: url, today: today) ?? .home
        target.path = target.path.withScreens
        return target
    }

    /// Where `url` goes once every page has its screen; nil for a link the app refuses.
    static func fullTarget(for url: URL, today: String) -> NavigationTarget? {
        guard
            let components = URLComponents(url: url, resolvingAgainstBaseURL: false),
            components.scheme?.lowercased() == scheme,
            let host = components.host?.lowercased(), !host.isEmpty
        else {
            return nil
        }
        let segments = components.path.split(separator: "/").map(String.init)
        return target(host: host, segments: segments, today: today)
    }

    private static func target(host: String, segments: [String], today day: String) -> NavigationTarget? {
        switch host {
        case "today":
            return today(segments)
        case "coach":
            return coach(segments)
        case "plan":
            return plan(segments, today: day)
        case "race":
            return race(segments)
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

    private static func today(_ segments: [String]) -> NavigationTarget? {
        switch segments {
        // The check-in is on Today itself.
        case [], ["checkin"]: NavigationTarget(destination: .today)
        case ["readiness"]: NavigationTarget(destination: .today, path: [.readiness])
        default: nil
        }
    }

    private static func coach(_ segments: [String]) -> NavigationTarget? {
        let route: Route?
        switch (segments.count, segments.first) {
        case (0, _):
            route = .coach()
        case (1, let id?):
            route = activityID(id).map { .coach(activityId: $0) }
        case (2, "metric"):
            // The coach about one Progress metric, with that metric's engine facts (NAV-033, Android NAV-022), over
            // the metric page's default range.
            route = metricIds.contains(segments[1]) ? .coach(metric: segments[1]) : nil
        case (2, "session"):
            route = isDay(segments[1]) ? .coach(sessionDate: segments[1]) : nil
        default:
            route = nil
        }
        return route.map { NavigationTarget(destination: .today, path: [$0]) }
    }

    private static func plan(_ segments: [String], today: String) -> NavigationTarget? {
        guard let page = segments.first else {
            return NavigationTarget(destination: .plan)
        }
        let rest = Array(segments.dropFirst())
        if page == "race" {
            return race(rest)
        }
        return planPage(page, rest, today: today).map { NavigationTarget(destination: .plan, path: [$0]) }
    }

    private static func planPage(_ page: String, _ rest: [String], today: String) -> Route? {
        switch page {
        case "day": session(rest, today: today)
        case "week": week(rest)
        case "edit": rest.isEmpty ? .planEdit : nil
        case "fuel": rest.isEmpty ? .fuel : nil
        case "strength": strength(rest)
        case "methods": methods(rest)
        default: nil
        }
    }

    /// `day/<date>[/<index>]`, the links on the calendar events Stride adds; `today` is today's session.
    private static func session(_ segments: [String], today: String) -> Route? {
        guard let first = segments.first, segments.count <= 2 else { return nil }
        let day = first == "today" ? today : first
        guard isDay(day) else { return nil }
        guard segments.count == 2 else { return .session(date: day, index: 0) }
        return sessionIndex(segments[1]).map { .session(date: day, index: $0) }
    }

    /// `week[/<date>]`: the week holding today, or the one holding that date.
    private static func week(_ segments: [String]) -> Route? {
        switch segments.count {
        case 0: .week()
        case 1: monday(of: segments[0]).map { .week(weekStart: $0) }
        default: nil
        }
    }

    private static func strength(_ segments: [String]) -> Route? {
        switch segments.count {
        case 0: .strength()
        case 1: isStrengthID(segments[0]) ? .strength(sessionId: segments[0]) : nil
        default: nil
        }
    }

    /// `race`, and race day on top of it, so back returns to the race.
    private static func race(_ segments: [String]) -> NavigationTarget? {
        switch segments {
        case []: NavigationTarget(destination: .plan, path: [.race])
        case ["day"]: NavigationTarget(destination: .plan, path: [.race, .raceDay])
        default: nil
        }
    }

    private static func progress(_ segments: [String]) -> NavigationTarget? {
        switch segments.first {
        case nil:
            return .progress(.overview)
        case "overview":
            return segments.count == 1 ? .progress(.overview) : nil
        case "metric":
            guard segments.count == 2, metricIds.union(Route.extraMetricPages).contains(segments[1]) else {
                return nil
            }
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
        let path: [Route]?
        if first == "methods" {
            path = methods(Array(segments.dropFirst())).map { [$0] }
        } else {
            path = segments.count == 1 ? youPages[first] : nil
        }
        return path.map { NavigationTarget(destination: .you, path: $0) }
    }

    /// The pages under You that take nothing more.
    private static let youPages: [String: [Route]] = [
        "profile": [.profileEdit],
        "licences": [.licences],
        "garmin": [.connectGarmin],
        "goal": [.goal],
        "appearance": [.appearance],
        "notifications": [.notifications],
        "connections": [.connections],
        "health": [.connections, .connectHealth],
        "data": [.dataPrivacy],
        "about": [.about],
    ]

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

    /// A session's place in its day: one or two digits.
    private static func sessionIndex(_ text: String) -> Int? {
        (1...2).contains(text.count) && text.allSatisfy(isDigit) ? Int(text) : nil
    }

    /// A strength session's id: 1 to 64 letters, digits, dots, dashes and underscores.
    private static func isStrengthID(_ text: String) -> Bool {
        (1...64).contains(text.count)
            && text.allSatisfy { $0.isASCII && ($0.isLetter || $0.isNumber || "._-".contains($0)) }
    }

    /// Whether `text` is the engine's day key (`yyyy-MM-dd`) of a day that exists: 30 February is refused.
    static func isDay(_ text: String) -> Bool { date(of: text) != nil }

    /// The Monday of the week holding `day`, or nil when it is no day.
    static func monday(of day: String) -> String? {
        guard let date = date(of: day), let week = calendar.dateInterval(of: .weekOfYear, for: date) else { return nil }
        return StoreDates.day(of: week.start, in: calendar.timeZone)
    }

    /// Weeks start on Monday; days are read in UTC, so no clock change moves them.
    private static let calendar: Calendar = {
        var calendar = Calendar(identifier: .iso8601)
        calendar.timeZone = .gmt
        return calendar
    }()

    private static func date(of text: String) -> Date? {
        guard isDayKey(text) else { return nil }
        let parts = text.split(separator: "-").compactMap { Int($0) }
        let components = DateComponents(calendar: calendar, year: parts[0], month: parts[1], day: parts[2])
        return components.isValidDate ? components.date : nil
    }

    /// The shape of the engine's day key, `yyyy-MM-dd`.
    private static func isDayKey(_ text: String) -> Bool {
        let characters = Array(text)
        guard characters.count == 10 else { return false }
        return characters.enumerated().allSatisfy { index, character in
            index == 4 || index == 7 ? character == "-" : isDigit(character)
        }
    }
}
