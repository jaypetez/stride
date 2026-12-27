import Foundation
import GRDB
import StrideEngine
import Synchronization
import Testing

@testable import Stride

/// "Delete all data" when something is wrong with the database files (#1284): it deletes them, or says that nothing was
/// deleted; it never empties the settings and leaves the runs behind.
@MainActor
@Suite("You: delete all data without a working database")
struct YouEraserTests {
    /// Counts "close and open Stride again".
    private final class Restarts: Sendable {
        let count = Mutex(0)
        var asked: Int { count.withLock { $0 } }
    }

    /// The services after a launch at which the database could not be opened (#1284).
    private static func withoutDatabase(_ harness: YouHarness, _ restarts: Restarts) -> YouServices {
        var services = harness.services
        services.askForRestart = { restarts.count.withLock { $0 += 1 } }
        services.holder = nil
        let directory = harness.directory
        services.databaseDirectory = { directory }
        return services
    }

    @Test("A database that could not be opened at launch is deleted too, sidecars and the demo's included")
    func deleteWithoutOpenDatabase() async throws {
        let restarts = Restarts()
        let secrets = InMemorySecretStore([.garminAPIKey: try #require(Secret("key"))])
        let harness = try YouHarness(secrets: secrets)
        defer { harness.remove() }
        try harness.holder.current.close()
        for mode in StoreMode.allCases {
            for suffix in [""] + StoreFiles.sidecarSuffixes {
                try Data("runs".utf8).write(to: harness.directory.appending(component: mode.fileName + suffix))
            }
        }
        #expect(try harness.files().count == 8)

        let model = YouModel(services: Self.withoutDatabase(harness, restarts))
        await model.deleteEverything()
        #expect(model.message == nil)
        #expect(try harness.files().isEmpty)
        #expect(secrets.secret(for: .garminAPIKey) == nil)
        #expect(harness.scheduler.cancelCount == 1)
        #expect(restarts.asked == 1, "the runner is told to open Stride again")
        // The next launch: a new, empty database.
        let next = try StoreHolder(mode: .real, directory: harness.directory)
        #expect(try next.current.read { db in try ActivityRecord.fetchCount(db) } == 0)
    }

    @Test("When a database file cannot be deleted it says so and deletes nothing", arguments: [true, false])
    func deleteRefused(opened: Bool) async throws {
        let restarts = Restarts()
        let secrets = InMemorySecretStore([.garminAPIKey: try #require(Secret("key"))])
        let harness = try YouHarness(secrets: secrets)
        defer { harness.remove() }
        try harness.fillRealStore()
        harness.defaults.set(true, forKey: PreferenceKey.onboardingComplete)
        var services = opened ? harness.services : Self.withoutDatabase(harness, restarts)
        services.checkIns = CheckInStore()
        try services.checkIns.answer(.cardiac, .real, clock: services.clock)
        let runs = try harness.rowCounts()["activity"]
        // Nothing in a folder that cannot be written to can be deleted.
        let path = harness.directory.path(percentEncoded: false)
        try FileManager.default.setAttributes([.posixPermissions: 0o555], ofItemAtPath: path)
        defer { try? FileManager.default.setAttributes([.posixPermissions: 0o755], ofItemAtPath: path) }

        let model = YouModel(services: services)
        await model.deleteEverything()
        #expect(model.message == YouText.notDeleted)
        #expect(try harness.rowCounts()["activity"] == runs, "the open database stays open")
        #expect(secrets.secret(for: .garminAPIKey) != nil)
        #expect(harness.defaults.bool(forKey: PreferenceKey.onboardingComplete))
        #expect(services.checkIns.text(.real) != nil)
        #expect(harness.scheduler.cancelCount == 0 && restarts.asked == 0)
    }
}
