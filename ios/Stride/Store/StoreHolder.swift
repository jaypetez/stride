import Foundation
import Synchronization

/// Owns the open database: the real one or the demo one, each in its own file
/// (Android `DatabaseHolder`). Switching modes opens the other file, so demo
/// and real rows never mix.
final class StoreHolder: Sendable {
    private let directory: URL
    private let state: Mutex<StrideStore>

    /// Opens the database for `mode` in `directory` (default: `Application Support/Store`).
    init(mode: StoreMode, directory: URL? = nil) throws {
        let directory = try directory ?? StoreFiles.defaultDirectory()
        let store = try StrideStore.open(mode, in: directory)
        self.directory = directory
        state = Mutex(store)
    }

    /// The open store. Read it for each operation: a mode switch replaces it.
    var current: StrideStore {
        state.withLock { $0 }
    }

    var mode: StoreMode {
        current.mode
    }

    /// Opens the other mode's database if `mode` is not the open one.
    func switchTo(_ mode: StoreMode) throws {
        try state.withLock { store in
            guard store.mode != mode else { return }
            store = try StrideStore.open(mode, in: directory)
        }
    }

    /// Leaves demo mode and deletes the demo database, as Android does when demo
    /// mode is exited (MVP-020). The real database is untouched.
    func discardDemo() throws {
        let demo = try state.withLock { store -> StrideStore? in
            guard store.mode == .demo else { return nil }
            let old = store
            store = try StrideStore.open(.real, in: directory)
            return old
        }
        try demo?.close()
        try StoreFiles.remove(.demo, in: directory)
    }

    /// "Delete all data" (IOS-050, Android `DataEraser.wipeEverything`): closes the open database, deletes both
    /// modes' files and their sidecars, and opens a new, empty real database. When a file cannot be deleted it throws
    /// first and the open database stays open. Hold the sync lock while it runs.
    func wipe() throws {
        try state.withLock { store in
            try StoreFiles.requireDeletable(in: directory)
            try store.close()
            try StoreFiles.removeAll(in: directory)
            store = try StrideStore.open(.real, in: directory)
        }
    }
}
