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

    /// `work` on the real database, which is opened for it alone while the demo's is open.
    func withReal<T>(_ work: (StrideStore) throws -> T) throws -> T {
        let open = current
        if open.mode == .real { return try work(open) }
        let real = try StrideStore.open(.real, in: directory)
        defer { try? real.close() }
        return try work(real)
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
    /// modes' files and their sidecars, and opens a new, empty real database. Hold the sync lock while it runs.
    func wipe() throws {
        try state.withLock { store in
            try store.close()
            for mode in StoreMode.allCases {
                try StoreFiles.remove(mode, in: directory)
            }
            store = try StrideStore.open(.real, in: directory)
        }
    }
}
