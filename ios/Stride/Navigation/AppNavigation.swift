import Foundation
import Observation

/// One window's navigation, as plain values: the selected destination and the path pushed on
/// each destination's stack. It is what each window saves and restores (`NavigationStore`), so two
/// iPad windows keep two different screens across relaunches.
struct NavigationState: Codable, Equatable, Sendable {
    var selected: TopLevelDestination = .today
    var paths: [TopLevelDestination: [Route]] = [:]

    /// The JSON a scene stores, with sorted keys so the same state always gives the same bytes.
    func encoded() -> Data? {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        return try? encoder.encode(self)
    }

    /// The stored state, or nil if there is none or it no longer decodes (an older shape):
    /// the window then opens on Today.
    static func decoded(from data: Data?) -> NavigationState? {
        guard let data else { return nil }
        return try? JSONDecoder().decode(NavigationState.self, from: data)
    }
}

/// The live navigation of one window (IOS-023). The shell binds the tab bar or sidebar to
/// `selected` and each destination's `NavigationStack(path:)` to `path(for:)`; deep links
/// and restoration both go through `open(_:)` and `restore(_:)`. Each window owns its own.
@MainActor
@Observable
final class AppNavigation {
    var selected: TopLevelDestination
    private var paths: [TopLevelDestination: [Route]]

    init(state: NavigationState = NavigationState()) {
        selected = state.selected
        paths = state.paths
    }

    /// The current state, for the scene to save.
    var state: NavigationState {
        NavigationState(selected: selected, paths: paths.filter { !$0.value.isEmpty })
    }

    func path(for destination: TopLevelDestination) -> [Route] {
        paths[destination] ?? []
    }

    func setPath(_ path: [Route], for destination: TopLevelDestination) {
        paths[destination] = path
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

    /// Shows `target`: selects its destination and replaces that destination's path. The other
    /// destinations keep their paths.
    func open(_ target: NavigationTarget) {
        selected = target.destination
        paths[target.destination] = target.path
    }

    /// Opens a `stride://` link; an unknown link opens Today.
    func open(url: URL) {
        open(DeepLink.target(for: url))
    }

    /// Replaces everything with a saved state. A plan-day route saved before a day link opened the plan (#928) is
    /// dropped: it has no screen, only a placeholder.
    func restore(_ state: NavigationState) {
        selected = state.selected
        paths = state.paths.mapValues { path in path.filter { !$0.isPlanDay } }
    }
}
