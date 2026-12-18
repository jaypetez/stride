import Foundation
import Testing

@testable import Stride

/// The navigation store (IOS-023): each window's navigation is written to `UserDefaults` on
/// every change, so a relaunch restores it even when the system never saved the scene's state.
@Suite("Navigation store")
struct NavigationStoreTests {
    /// A store on its own empty `UserDefaults` suite.
    private static func makeStore() throws -> NavigationStore {
        let suite = "NavigationStoreTests.\(UUID().uuidString)"
        let defaults = try #require(UserDefaults(suiteName: suite))
        defaults.removePersistentDomain(forName: suite)
        return NavigationStore(defaults: defaults)
    }

    @Test("An empty store has nothing to restore, so the window opens on Today")
    func emptyStore() throws {
        let store = try Self.makeStore()
        #expect(store.load(window: "a") == nil)
        #expect(store.load(window: nil) == nil)
    }

    @Test("A saved selection and path come back for the same window after a relaunch")
    func restoresTheSameWindow() throws {
        let store = try Self.makeStore()
        let state = NavigationState(selected: .plan, paths: [.plan: [.planDay(date: "2026-12-14")]])
        store.save(state, window: "a")
        // A relaunch reads the same defaults through a new store.
        let relaunched = NavigationStore(defaults: store.defaults)
        #expect(relaunched.load(window: "a") == state)
    }

    @Test("Two windows keep two different screens")
    func windowsAreSeparate() throws {
        let store = try Self.makeStore()
        store.save(NavigationState(selected: .plan), window: "a")
        store.save(NavigationState(selected: .progress), window: "b")
        #expect(store.load(window: "a")?.selected == .plan)
        #expect(store.load(window: "b")?.selected == .progress)
    }

    @Test("A window whose ID was lost opens on the last screen shown in any window")
    func unknownWindowGetsTheLastState() throws {
        let store = try Self.makeStore()
        store.save(NavigationState(selected: .progress), window: "a")
        store.save(NavigationState(selected: .plan), window: "a")
        #expect(store.load(window: "new")?.selected == .plan)
        #expect(store.load(window: nil)?.selected == .plan)
    }

    @Test("Only the most recently changed windows are remembered")
    func prunesTheOldestWindows() throws {
        let store = try Self.makeStore()
        let count = NavigationStore.maxWindows + 2
        for index in 0..<count {
            store.save(NavigationState(selected: .progress), window: "w\(index)")
        }
        store.save(NavigationState(selected: .plan), window: "w0")
        // w0 changed last, so w1 and w2 are the oldest and are dropped (they fall back to last).
        #expect(store.load(window: "w0")?.selected == .plan)
        #expect(store.load(window: "w1")?.selected == .plan)
        #expect(store.load(window: "w2")?.selected == .plan)
        #expect(store.load(window: "w3")?.selected == .progress)
        #expect(store.load(window: "w\(count - 1)")?.selected == .progress)
    }

    @Test("An unreadable record is ignored")
    func unreadableRecord() throws {
        let store = try Self.makeStore()
        store.defaults.set(Data("not json".utf8), forKey: NavigationStore.key)
        #expect(store.load(window: "a") == nil)
        store.save(NavigationState(selected: .you), window: "a")
        #expect(store.load(window: "a")?.selected == .you)
    }
}
