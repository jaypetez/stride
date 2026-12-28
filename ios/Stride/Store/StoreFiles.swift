import Foundation

/// Which database is open: the user's own data or the demo season. They live
/// in separate files, as on Android (`stride.db` / `stride-demo.db`), so
/// switching modes never mixes rows.
enum StoreMode: Sendable, CaseIterable {
    case real
    case demo

    var fileName: String {
        switch self {
        case .real:
            "stride.sqlite"
        case .demo:
            "stride-demo.sqlite"
        }
    }
}

/// Where the database files live and how they are protected at rest
/// (ADR 0011, iOS note; ADR 0012 decision 5).
///
/// The app does not encrypt the file itself. It relies on iOS Data Protection
/// with `completeUntilFirstUserAuthentication`: the background Garmin refresh
/// (`BGAppRefreshTask`, IOS-032) must write while the device is locked, which
/// `complete` would forbid. The files are excluded from iCloud and device
/// backup (App Review 5.1.3: no personal health data in iCloud); a new device
/// re-syncs from Garmin.
enum StoreFiles {
    /// The Data Protection class of the directory and every database file.
    static var protection: FileProtectionType { .completeUntilFirstUserAuthentication }

    /// SQLite's sidecar files next to a database (rollback journal, WAL).
    static let sidecarSuffixes = ["-journal", "-wal", "-shm"]

    /// `Application Support/Store`, the app's database directory.
    static func defaultDirectory() throws -> URL {
        let support = try FileManager.default.url(
            for: .applicationSupportDirectory, in: .userDomainMask, appropriateFor: nil, create: true)
        return support.appending(component: "Store", directoryHint: .isDirectory)
    }

    /// Creates the directory with the protection class, excluded from backup.
    /// Files SQLite creates in it later (journals) inherit the class.
    static func prepareDirectory(_ directory: URL) throws {
        try FileManager.default.createDirectory(
            at: directory, withIntermediateDirectories: true, attributes: [.protectionKey: protection])
        try protect(directory)
    }

    /// Sets the protection class on a file or directory and excludes it from backup.
    static func protect(_ url: URL) throws {
        try FileManager.default.setAttributes(
            [.protectionKey: protection], ofItemAtPath: url.path(percentEncoded: false))
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        var target = url
        try target.setResourceValues(values)
    }

    /// Writes `text` to a file of its own next to the databases, protected as they are.
    static func write(_ text: String, to file: URL) throws {
        try prepareDirectory(file.deletingLastPathComponent())
        try Data(text.utf8).write(to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
        try protect(file)
    }

    /// Deletes `file` when there is one.
    static func removeFile(_ file: URL) throws {
        guard FileManager.default.fileExists(atPath: file.path(percentEncoded: false)) else { return }
        try FileManager.default.removeItem(at: file)
    }

    /// The database file for a mode in a directory.
    static func databaseURL(_ mode: StoreMode, in directory: URL) -> URL {
        directory.appending(component: mode.fileName, directoryHint: .notDirectory)
    }

    /// Deletes a mode's database file and its sidecars. Close the store first.
    static func remove(_ mode: StoreMode, in directory: URL) throws {
        for path in existing(mode, in: directory) {
            try FileManager.default.removeItem(atPath: path)
        }
    }

    /// Deletes both modes' files, for "Delete all data". Throws before the first one goes when any of them cannot be
    /// deleted.
    static func removeAll(in directory: URL) throws {
        try requireDeletable(in: directory)
        for mode in StoreMode.allCases {
            try remove(mode, in: directory)
        }
    }

    /// Throws when a database file is there and cannot be deleted.
    static func requireDeletable(in directory: URL) throws {
        let paths = StoreMode.allCases.flatMap { existing($0, in: directory) }
        guard paths.allSatisfy({ FileManager.default.isDeletableFile(atPath: $0) }) else {
            throw CocoaError(.fileWriteNoPermission)
        }
    }

    /// The mode's database file and sidecars that are there.
    private static func existing(_ mode: StoreMode, in directory: URL) -> [String] {
        let database = databaseURL(mode, in: directory).path(percentEncoded: false)
        return ([""] + sidecarSuffixes).map { database + $0 }.filter { FileManager.default.fileExists(atPath: $0) }
    }
}
