import Foundation

/// The five destinations in the tab bar (compact width) or the sidebar (regular width),
/// in Android's order and with its labels and Phosphor icons (`TopLevelDestination.kt`):
/// the fill weight when selected, the regular weight otherwise.
enum TopLevelDestination: String, CaseIterable, Codable, CodingKeyRepresentable, Sendable {
    case today
    case runs
    case fitness
    case plan
    case you

    /// The route at the root of this destination's navigation stack.
    var route: Route {
        switch self {
        case .today: .today
        case .runs: .activities
        case .fitness: .fitness
        case .plan: .plan
        case .you: .settings
        }
    }

    /// The label under the tab or in the sidebar, also its VoiceOver label.
    var label: String { route.title }

    var icon: StrideIcon {
        switch self {
        case .today: .sun
        case .runs: .personSimpleRun
        case .fitness: .heartbeat
        case .plan: .calendar
        case .you: .user
        }
    }

    var selectedIcon: StrideIcon {
        switch self {
        case .today: .sunFill
        case .runs: .personSimpleRunFill
        case .fitness: .heartbeatFill
        case .plan: .calendarFill
        case .you: .userFill
        }
    }

    /// The key that opens it with ⌘ on a hardware keyboard (IOS-060): ⌘1 Today to ⌘5 You, in the sidebar's order.
    var shortcutKey: Character {
        switch self {
        case .today: "1"
        case .runs: "2"
        case .fitness: "3"
        case .plan: "4"
        case .you: "5"
        }
    }

    /// A stable accessibility identifier for the tab or sidebar row: `nav.<name>`.
    var navigationID: String { "nav.\(rawValue)" }
}
