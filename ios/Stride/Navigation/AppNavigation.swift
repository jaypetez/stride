import Foundation
import Observation

/// One window's navigation, as plain values: the selected destination, the path pushed on each destination's stack
/// and the Progress tab's view. It is what each window saves and restores (`NavigationStore`), so two iPad windows keep
/// two different screens across relaunches.
struct NavigationState: Equatable, Sendable {
    var selected: TopLevelDestination = .today
    var paths: [TopLevelDestination: [Route]] = [:]
    var progressSection: ProgressSection = .overview

    /// The JSON a scene stores, with sorted keys so the same state always gives the same bytes.
    func encoded() -> Data? {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        return try? encoder.encode(self)
    }

    /// The stored state, or nil if there is none or it no longer decodes (an unknown shape): the window then opens on
    /// Today. A state saved before NAV-032, with the Runs or Fitness tab, decodes into its Progress view.
    static func decoded(from data: Data?) -> NavigationState? {
        guard let data else { return nil }
        return try? JSONDecoder().decode(NavigationState.self, from: data)
    }
}

extension NavigationState: Codable {
    private enum CodingKeys: String, CodingKey {
        case selected
        case paths
        case progressSection
    }

    /// Reads the destinations as text, so the tabs NAV-032 removed (`runs`, `fitness`) still decode
    /// (`LegacyNavigation`). An unknown destination fails, as before.
    init(from decoder: any Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        let selected = try container.decode(String.self, forKey: .selected)
        let paths = try container.decode([String: [Route]].self, forKey: .paths)
        let section = try container.decodeIfPresent(ProgressSection.self, forKey: .progressSection)
        guard let state = LegacyNavigation.state(selected: selected, paths: paths, progressSection: section) else {
            throw DecodingError.dataCorruptedError(
                forKey: .selected, in: container, debugDescription: "Unknown destination \(selected)")
        }
        self = state
    }

    func encode(to encoder: any Encoder) throws {
        var container = encoder.container(keyedBy: CodingKeys.self)
        try container.encode(selected, forKey: .selected)
        try container.encode(paths, forKey: .paths)
        try container.encode(progressSection, forKey: .progressSection)
    }
}

/// A window saved before NAV-032 had five tabs: Today, Runs, Fitness, Plan, You. This maps one onto the four
/// (docs/design/progress.md §6): Runs becomes Progress with view Runs, its path kept, except that a pushed Races &
/// records screen becomes view Records; Fitness becomes Progress, Overview, its pushed metric pages kept. Progress has
/// one stack, so when both old tabs had a path, the selected one's wins, else Runs'.
enum LegacyNavigation {
    static let runs = "runs"
    static let fitness = "fitness"

    /// The state for a stored selection, paths and Progress view, or nil when the selection is no destination, old or
    /// new.
    static func state(
        selected: String, paths: [String: [Route]], progressSection: ProgressSection?
    ) -> NavigationState? {
        var state = NavigationState()
        for (key, path) in paths {
            if let destination = TopLevelDestination(rawValue: key) {
                state.paths[destination] = path
            }
        }
        if let destination = TopLevelDestination(rawValue: selected) {
            state.selected = destination
        } else if selected == runs || selected == fitness {
            state.selected = .progress
        } else {
            return nil
        }
        state.progressSection = progressSection ?? .overview
        guard state.paths[.progress] == nil, let migrated = progress(selected: selected, paths: paths) else {
            return state
        }
        if !migrated.path.isEmpty {
            state.paths[.progress] = migrated.path
        }
        if progressSection == nil {
            state.progressSection = migrated.section
        }
        return state
    }

    /// Progress's stack and view from the old Runs and Fitness stacks: the selected old tab's, else Runs' if it had
    /// one, else Fitness' if it had one, else nil.
    static func progress(selected: String, paths: [String: [Route]]) -> LegacyProgress? {
        let runsPath = paths[runs] ?? []
        let fitnessPath = paths[fitness] ?? []
        switch selected {
        case runs: return progress(runs: runsPath)
        case fitness: return progress(fitness: fitnessPath)
        default:
            if !runsPath.isEmpty { return progress(runs: runsPath) }
            if !fitnessPath.isEmpty { return progress(fitness: fitnessPath) }
            return nil
        }
    }

    /// The old Runs stack as Progress's: a pushed Races & records screen is the Records view now.
    static func progress(runs path: [Route]) -> LegacyProgress {
        let hadRaces = path.contains(.races)
        let kept = path.filter { $0 != .races && !isRoot($0) }
        return LegacyProgress(path: kept, section: hadRaces ? .records : .runs)
    }

    /// The old Fitness stack as Progress's: its metric pages stay, on the Overview.
    static func progress(fitness path: [Route]) -> LegacyProgress {
        LegacyProgress(path: path.filter { !isRoot($0) }, section: .overview)
    }

    /// A destination's root route, never pushed on a stack.
    private static func isRoot(_ route: Route) -> Bool {
        switch route {
        case .today, .activities, .fitness, .plan, .settings, .progress: true
        default: false
        }
    }
}

/// Progress's stack and view, migrated from a five-tab window.
struct LegacyProgress: Equatable {
    var path: [Route]
    var section: ProgressSection
}

/// The live navigation of one window (IOS-023). The shell binds the tab bar or sidebar to
/// `selected` and each destination's `NavigationStack(path:)` to `path(for:)`; deep links
/// and restoration both go through `open(_:)` and `restore(_:)`. Each window owns its own.
@MainActor
@Observable
final class AppNavigation {
    var selected: TopLevelDestination
    /// The Progress tab's view (Overview, Runs or Records), kept while the other tabs are shown.
    var progressSection: ProgressSection
    /// The runs list's filter (IOS-131), kept while another view or tab is shown; a new window starts with all runs.
    var runsFilter = RunsFilterModel.everything
    private var paths: [TopLevelDestination: [Route]]
    /// "How did it feel?" of this window's runs. It is not part of ``state``: nothing typed there is stored.
    let runFeel = RunFeelSheets()
    /// The forms of race week, for the same reason.
    let raceWeek = RaceWeekSheets()

    init(state: NavigationState = NavigationState()) {
        selected = state.selected
        paths = state.paths.mapValues(\.withScreens)
        progressSection = state.progressSection
    }

    /// The current state, for the scene to save.
    var state: NavigationState {
        NavigationState(
            selected: selected, paths: paths.filter { !$0.value.isEmpty }, progressSection: progressSection)
    }

    func path(for destination: TopLevelDestination) -> [Route] {
        paths[destination] ?? []
    }

    /// Routes without a screen are left out (``Route/hasScreen``), here and wherever else a path comes in.
    func setPath(_ path: [Route], for destination: TopLevelDestination) {
        paths[destination] = path.withScreens
    }

    /// Opens `route` on top of a destination's path, from what is not a link.
    func push(_ route: Route, on destination: TopLevelDestination) {
        setPath(path(for: destination) + [route], for: destination)
    }

    /// A destination's path, for `NavigationStack(path:)` through a key path binding.
    subscript(path destination: TopLevelDestination) -> [Route] {
        get { path(for: destination) }
        set { setPath(newValue, for: destination) }
    }

    /// The sidebar's selection: there is always one, so clearing it is ignored.
    var sidebarSelection: TopLevelDestination? {
        get { selected }
        set {
            if let newValue {
                selected = newValue
            }
        }
    }

    /// Shows `target`: selects its destination, replaces that destination's path and, for a Progress target, picks
    /// its view. The other destinations keep their paths.
    func open(_ target: NavigationTarget) {
        selected = target.destination
        setPath(target.path, for: target.destination)
        if let section = target.progressSection {
            progressSection = section
        }
    }

    /// Opens a `stride://` link; an unknown link opens Today.
    func open(url: URL) {
        open(DeepLink.target(for: url))
    }

    /// Replaces everything with a saved state, without the routes that have no screen: the plan day an older version
    /// saved (#928), or a page of a newer version.
    func restore(_ state: NavigationState) {
        selected = state.selected
        paths = state.paths.mapValues(\.withScreens)
        progressSection = state.progressSection
    }
}
