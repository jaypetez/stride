import Foundation

/// Where each window's navigation is kept between launches (IOS-023). A scene keeps only its
/// window ID (`@SceneStorage`); the navigation itself is written to `UserDefaults` on every
/// change, keyed by that ID, so it never depends on the system saving the scene's state before
/// the app is killed. The last change in any window is kept too: a window whose ID was lost (the
/// system dropped the scene's state) or never saved opens there instead of on Today.
struct NavigationStore {
    /// The `UserDefaults` key of the stored record.
    static let key = "navigation"
    /// The most windows remembered; the least recently changed are dropped first.
    static let maxWindows = 16

    private struct Entry: Codable {
        var state: NavigationState
        var revision: Int
    }

    private struct Record: Codable {
        var last: NavigationState?
        var revision = 0
        var windows: [String: Entry] = [:]
    }

    let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    /// The window's own saved navigation, else the last one saved in any window, else nil.
    func load(window: String?) -> NavigationState? {
        let record = read()
        if let window, let entry = record.windows[window] {
            return entry.state
        }
        return record.last
    }

    /// Saves a window's navigation as its own and as the last one.
    func save(_ state: NavigationState, window: String) {
        var record = read()
        record.revision += 1
        record.last = state
        record.windows[window] = Entry(state: state, revision: record.revision)
        if record.windows.count > Self.maxWindows {
            let oldest = record.windows.sorted { $0.value.revision < $1.value.revision }
            for (id, _) in oldest.prefix(record.windows.count - Self.maxWindows) {
                record.windows[id] = nil
            }
        }
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.sortedKeys]
        if let data = try? encoder.encode(record) {
            defaults.set(data, forKey: Self.key)
        }
    }

    /// The stored record, or an empty one if there is none or it no longer decodes.
    private func read() -> Record {
        guard let data = defaults.data(forKey: Self.key),
            let record = try? JSONDecoder().decode(Record.self, from: data)
        else { return Record() }
        return record
    }
}
