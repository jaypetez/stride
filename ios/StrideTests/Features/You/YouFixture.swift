import BackgroundTasks
import Foundation
import GRDB
import StrideEngine

@testable import Stride

/// Counts "cancel every background request" instead of calling `BGTaskScheduler`.
final class YouCancellingScheduler: BackgroundTaskSubmitting, @unchecked Sendable {
    private let lock = NSLock()
    private var cancelled = 0

    var cancelCount: Int { lock.withLock { cancelled } }

    func submit(_ request: BGTaskRequest) throws {}

    func cancelAll() {
        lock.withLock { cancelled += 1 }
    }
}

/// You's services on a scratch directory, a `UserDefaults` suite and (unless a test passes the Keychain) an
/// in-memory secret store, with the clock pinned to the Runs fixture's day.
struct YouHarness {
    static let today = "2026-12-10"

    let directory: URL
    let suiteName: String
    let defaults: UserDefaults
    let holder: StoreHolder
    let scheduler = YouCancellingScheduler()
    let watch = FakeWatchScheduler(.authorized)
    let services: YouServices

    init(secrets: any SecretStore = InMemorySecretStore()) throws {
        directory = FileManager.default.temporaryDirectory.appending(
            component: "YouTests-\(UUID().uuidString)", directoryHint: .isDirectory)
        suiteName = "YouTests-\(UUID().uuidString)"
        guard let defaults = UserDefaults(suiteName: suiteName) else { throw YouFixtureError.noDefaults }
        self.defaults = defaults
        holder = try StoreHolder(mode: .real, directory: directory)
        let clock = StrideClock.pinned(at: Date(timeIntervalSince1970: 1_796_904_000), zone: .gmt)
        services = YouServices(
            holder: holder, defaults: defaults, defaultsDomain: suiteName, secrets: secrets, clock: clock,
            scheduler: scheduler, lock: SyncLock(), checkIns: CheckInStore(), watch: watch)
    }

    /// The demo season's rows in the real database, as a sync would have stored them.
    func fillRealStore() throws {
        try DemoMode.load(into: holder.current, today: Self.today, fallbackZone: .gmt)
        try MetricsRecomputer(store: holder.current, preferences: services.syncPreferences, clock: services.clock)
            .recompute(changed: nil, from: nil)
    }

    /// Rows in every table of the open database.
    func rowCounts() throws -> [String: Int] {
        try holder.current.read { db in
            let tables = try String.fetchAll(
                db,
                sql: """
                    SELECT name FROM sqlite_master WHERE type = 'table'
                    AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'grdb_%'
                    """)
            var counts: [String: Int] = [:]
            for table in tables {
                counts[table] = try Int.fetchOne(db, sql: "SELECT COUNT(*) FROM \"\(table)\"") ?? 0
            }
            return counts
        }
    }

    /// The files left in the database directory.
    func files() throws -> Set<String> {
        Set(try FileManager.default.contentsOfDirectory(atPath: directory.path(percentEncoded: false)))
    }

    func remove() {
        defaults.removePersistentDomain(forName: suiteName)
        try? FileManager.default.removeItem(at: directory)
    }
}

enum YouFixtureError: Error {
    case noDefaults
}
