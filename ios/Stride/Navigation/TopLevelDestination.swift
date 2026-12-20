import Foundation

/// The four destinations in the tab bar (compact width) or the sidebar (regular width), in Android's order and with
/// its labels and Phosphor icons (`TopLevelDestination.kt`, NAV-021/NAV-032): the fill weight when selected, the
/// regular weight otherwise. Runs and Fitness were tabs until NAV-032; they are Progress's Runs and Overview views now
/// (`ProgressSection`), and a window saved with them still restores (`NavigationState`'s decoding).
enum TopLevelDestination: String, CaseIterable, Codable, CodingKeyRepresentable, Sendable {
    case today
    case plan
    case progress
    case you

    /// The route at the root of this destination's navigation stack.
    var route: Route {
        switch self {
        case .today: .today
        case .plan: .plan
        case .progress: .progress
        case .you: .settings
        }
    }

    /// The label under the tab or in the sidebar, also its VoiceOver label.
    var label: String { route.title }

    var icon: StrideIcon {
        switch self {
        case .today: .sun
        case .plan: .calendar
        case .progress: .heartbeat
        case .you: .user
        }
    }

    var selectedIcon: StrideIcon {
        switch self {
        case .today: .sunFill
        case .plan: .calendarFill
        case .progress: .heartbeatFill
        case .you: .userFill
        }
    }

    /// The key that opens it with ⌘ on a hardware keyboard (IOS-060): ⌘1 Today to ⌘4 You, in the sidebar's order.
    var shortcutKey: Character {
        switch self {
        case .today: "1"
        case .plan: "2"
        case .progress: "3"
        case .you: "4"
        }
    }

    /// A stable accessibility identifier for the tab or sidebar row: `nav.<name>`.
    var navigationID: String { "nav.\(rawValue)" }
}

/// The Progress tab's three views (docs/design/progress.md §4, Android's `ProgressView`): Overview (the metric hub),
/// Runs (the runs list) and Records (races and personal records). The chosen view is part of the window's navigation,
/// so it survives switching tabs and a relaunch. Named so it can't be mistaken for SwiftUI's `ProgressView`.
enum ProgressSection: String, CaseIterable, Codable, Sendable {
    case overview
    case runs
    case records

    /// The segment's accessibility identifier: `progress.segment.<name>`.
    var segmentID: String { "progress.segment.\(rawValue)" }

    /// The screen the view shows: the five-tab app's Fitness, Runs and Races & records screens, whose screen
    /// identifiers (`screen.fitness`, `screen.runs`, `screen.races`) the views keep.
    var screen: Route {
        switch self {
        case .overview: .fitness
        case .runs: .activities
        case .records: .races
        }
    }
}
