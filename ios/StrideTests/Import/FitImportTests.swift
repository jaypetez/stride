import Foundation
import GRDB
import StrideEngine
import Testing

@testable import Stride

/// Importing FIT files (IOS-034) into a scratch database: a file adds its run once, with laps, streams and metrics;
/// importing it again, or syncing the same run from Garmin, does not duplicate it; a bad file changes nothing.
@MainActor
@Suite("FIT import")
struct FitImportTests {
    /// Every fixture starts at 2026-11-01T07:00:00Z, so an import of any of them is stored under this id.
    static let importId: Int64 = -1_793_516_400

    private func importer(_ harness: SyncHarness) -> FitImporter {
        FitImporter(holder: harness.holder, preferences: harness.preferences, clock: harness.clock, lock: harness.lock)
    }

    private func activity(_ harness: SyncHarness, _ id: Int64) throws -> ActivityRecord? {
        try harness.store.read { db in try ActivityRecord.fetchOne(db, key: id) }
    }

    @Test("A FIT file adds its run once, with laps, streams and metrics; importing it again changes nothing")
    func importOnce() throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let fit = try GarminFixtures.data("fit/easy-run-30min.fit")

        let report = try importer(harness).importData(fit).get()
        #expect(report == ImportReport(added: [Self.importId]))
        let row = try #require(try activity(harness, Self.importId))
        #expect(row.source == "FIT_IMPORT" && row.sport == "RUN" && row.hasStreams)
        #expect(row.localDate == "2026-11-01")
        #expect(row.durationSec > 0 && row.distanceM > 0)
        #expect(try harness.count(ActivityRecord.self) == 1)
        #expect(try harness.count(LapRecord.self) == 6)
        #expect(try harness.count(StreamRecord.self) == 1)
        // The sync's recompute ran: the run has metrics and the daily series covers it.
        #expect(try harness.count(ActivityMetricsRecord.self) == 1)
        #expect(try harness.count(DailyLoadRecord.self) > 0)

        let digest = try DatabaseDigest.sha256(harness.store)
        #expect(try importer(harness).importData(fit).get() == ImportReport(duplicates: [Self.importId]))
        // The same file inside Garmin's download archive is the same run.
        let zipped = try GarminFixtures.data("fixtures/activity-file.zip")
        #expect(try importer(harness).importData(zipped).get() == ImportReport(duplicates: [Self.importId]))
        #expect(try DatabaseDigest.sha256(harness.store) == digest, "importing the same run again changes nothing")
    }

    @Test("A GPS file stores its route")
    func importStoresRoute() throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        _ = try importer(harness).importData(try GarminFixtures.data("fit/gps-run-10min.fit")).get()
        #expect(try harness.store.route(activityId: Self.importId) != nil)
    }

    @Test("A run already synced from Garmin is not imported again")
    func garminRunIsNotImported() throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let fit = try GarminFixtures.data("fit/easy-run-30min.fit")
        // Learn the file's start and distance, then store a Garmin copy in a fresh database.
        let probe = try SyncHarness()
        defer { probe.remove() }
        _ = try importer(probe).importData(fit).get()
        let imported = try #require(try activity(probe, Self.importId))
        let garmin = Self.garminCopy(of: imported, id: 21_000_000_001)
        _ = try harness.store.upsertWindow([garmin], wellness: [], fallbackZone: .gmt)

        #expect(try importer(harness).importData(fit).get() == ImportReport(duplicates: [21_000_000_001]))
        #expect(try harness.count(ActivityRecord.self) == 1)
        #expect(try activity(harness, Self.importId) == nil)
    }

    @Test("A Garmin sync of an imported run replaces it, so the run is stored once")
    func syncReplacesImport() async throws {
        let harness = try SyncHarness(windowDays: 60)
        defer { harness.remove() }
        let fit = try GarminFixtures.data("fit/gps-run-10min.fit")
        _ = try importer(harness).importData(fit).get()
        let imported = try #require(try activity(harness, Self.importId))
        try harness.store.write { db in
            try RaceOverrideRecord(activityId: Self.importId, verdict: "confirmed", setAt: "2026-12-01T00:00:00Z")
                .save(db)
        }
        // Garmin's copy starts a few seconds later and measures a little further, as two recordings do.
        let garmin = Self.garminCopy(of: imported, id: 21_000_000_002, offsetSec: 5, extraMetres: 20)
        let client = StubGarminClient(activities: [garmin], wellness: [], fit: fit)
        let syncer = GarminSyncer(
            client: client, holder: harness.holder, preferences: harness.preferences, demo: harness.demo,
            clock: harness.clock, status: SyncStatus(), lock: SyncLock())

        #expect(await syncer.sync() == .success(newActivities: 1))
        #expect(try harness.count(ActivityRecord.self) == 1)
        #expect(try activity(harness, Self.importId) == nil, "the import gave way to Garmin's copy")
        let synced = try #require(try activity(harness, 21_000_000_002))
        #expect(synced.source == "GARMIN" && synced.hasStreams)
        // The user's race verdict belongs to the run, so it moved to the copy.
        #expect(try harness.store.raceVerdicts().map(\.activityId) == [21_000_000_002])
        // The import's laps, streams, route and metrics went with it.
        let leftovers = try harness.store.read { db in
            try Int.fetchOne(
                db, sql: "SELECT COUNT(*) FROM stream WHERE activity_id = ?", arguments: [Self.importId]) ?? -1
        }
        #expect(leftovers == 0)
        #expect(try harness.store.route(activityId: Self.importId) == nil)
        #expect(try harness.count(ActivityMetricsRecord.self) == 1)
        // Importing the file afterwards finds Garmin's copy.
        #expect(try importer(harness).importData(fit).get() == ImportReport(duplicates: [21_000_000_002]))
    }

    @Test(
        "A bad file shows a clear error and changes nothing",
        arguments: [
            ("empty", ImportFailure.notFit),
            ("text", ImportFailure.notFit),
            ("truncated", ImportFailure.unreadable),
            ("no timestamps", ImportFailure.unreadable),
            ("zip without a FIT file", ImportFailure.notFit),
        ])
    func badFile(name: String, expected: ImportFailure) throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        _ = try importer(harness).importData(try GarminFixtures.data("fit/easy-run-30min.fit")).get()
        let digest = try DatabaseDigest.sha256(harness.store)

        let result = importer(harness).importData(try Self.badFile(name))
        #expect(result == .failure(expected), "\(name)")
        let shown = ImportText.presentation(result)
        #expect(shown.alert?.title == ImportText.failedTitle)
        #expect(shown.alert?.message.localizedCaseInsensitiveContains("nothing was imported") == true)
        #expect(shown.open == nil)
        #expect(try DatabaseDigest.sha256(harness.store) == digest, "\(name) changed the database")
    }

    @Test("A ZIP of FIT files imports the readable ones and skips the rest")
    func zipOfFitFiles() throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let good = try GarminFixtures.data("fit/gps-dropouts-2min.fit")
        let broken = try GarminFixtures.data("fit/easy-run-30min.fit").prefix(2_000)
        let archive = StoredZip.archive([("readme.txt", Data("hi".utf8)), ("a.fit", good), ("b.FIT", Data(broken))])

        let report = try importer(harness).importData(archive).get()
        #expect(report == ImportReport(added: [Self.importId], unreadable: 1))
        #expect(try harness.count(ActivityRecord.self) == 1)
    }

    @Test("A ZIP made on a Mac imports its runs without counting the AppleDouble twins as unreadable (#933)")
    func macZipSkipsAppleDouble() throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let good = try GarminFixtures.data("fit/gps-dropouts-2min.fit")
        // Finder's twin of a file with extended attributes: metadata, not a FIT file.
        let twin = Data([0x00, 0x05, 0x16, 0x07, 0x00, 0x02, 0x00, 0x00] + [UInt8](repeating: 0, count: 74))
        let archive = StoredZip.archive([("runs/a.fit", good), ("__MACOSX/runs/._a.fit", twin), ("._b.fit", twin)])

        let report = try importer(harness).importData(archive).get()
        #expect(report == ImportReport(added: [Self.importId]))
        #expect(ImportText.presentation(.success(report)).alert == nil)
    }

    @Test("AppleDouble entries are not FIT files and don't count toward the cap; a capped archive says so (#933)")
    func archiveCapIsReported() throws {
        let fit = Data("fit".utf8)
        let twin = Data("twin".utf8)
        let mac = StoredZip.archive([("a.fit", fit), ("__MACOSX/._a.fit", twin), ("b.fit", fit), ("._b.fit", twin)])
        #expect(try FitArchive.fitFiles(from: mac, maxFiles: 2).get() == FitArchive.Files(files: [fit, fit]))
        let three = StoredZip.archive([("a.fit", fit), ("b.fit", fit), ("c.fit", fit)])
        let capped = try FitArchive.fitFiles(from: three, maxFiles: 2).get()
        #expect(capped == FitArchive.Files(files: [fit, fit], truncated: true))
        #expect(try FitArchive.fitFiles(from: three, maxFiles: 3).get().truncated == false)
        #expect(FitArchive.isAppleDouble("__MACOSX/runs/._a.fit"))
        #expect(FitArchive.isAppleDouble("runs/._a.fit"))
        #expect(!FitArchive.isAppleDouble("runs/a.fit"))
    }

    @Test("Demo mode imports nothing")
    func demoModeRefuses() throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        try harness.holder.switchTo(.demo)
        let result = importer(harness).importData(try GarminFixtures.data("fit/easy-run-30min.fit"))
        #expect(result == .failure(.demoMode))
    }

    @Test("A file opened while an import runs is imported too, and its Inbox copy is deleted (#932)")
    func fileOpenedDuringAnImport() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let documents = try #require(FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first)
        let inbox = documents.appending(component: "Inbox", directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: inbox, withIntermediateDirectories: true)
        let fit = try GarminFixtures.data("fit/easy-run-30min.fit")
        let first = inbox.appending(component: "first-\(UUID().uuidString).fit")
        let second = inbox.appending(component: "second-\(UUID().uuidString).fit")
        try fit.write(to: first)
        try fit.write(to: second)
        defer {
            try? FileManager.default.removeItem(at: first)
            try? FileManager.default.removeItem(at: second)
        }
        let center = ImportCenter(importer: importer(harness))
        let navigation = AppNavigation()

        // "Open in Stride" with two files: onOpenURL delivers them one at a time, the second during the first import.
        let running = Task { await center.importFiles([first], into: navigation) }
        for _ in 0..<1_000 where !center.isImporting {
            await Task.yield()
        }
        let joined = center.isImporting
        await center.importFiles([second], into: navigation)
        await running.value

        #expect(!center.isImporting)
        #expect(!FileManager.default.fileExists(atPath: first.path))
        #expect(!FileManager.default.fileExists(atPath: second.path))
        #expect(try harness.count(ActivityRecord.self) == 1)
        if joined {
            // The second file joined the running import: the same run, once added and once left as it was.
            #expect(center.alert?.title == "Run imported")
        }
    }

    @Test("An import while a sync holds the lock imports nothing, then works once the sync is done")
    func importWaitsForTheSync() throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let fit = try GarminFixtures.data("fit/easy-run-30min.fit")
        #expect(harness.lock.tryAcquire())
        #expect(importer(harness).importData(fit) == .failure(.syncing))
        #expect(try harness.count(ActivityRecord.self) == 0)
        harness.lock.release()

        #expect(try importer(harness).importData(fit).get() == ImportReport(added: [Self.importId]))
        #expect(!harness.lock.isHeld)
    }

    @Test("A failed save stores nothing and frees the lock")
    func failedSaveStoresNothing() throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        try harness.store.write { db in
            try db.execute(
                sql: "CREATE TEMP TRIGGER no_laps BEFORE INSERT ON lap BEGIN SELECT RAISE(ABORT, 'full'); END")
        }
        let result = importer(harness).importData(try GarminFixtures.data("fit/easy-run-30min.fit"))
        #expect(result == .failure(.storage))
        #expect(try harness.count(ActivityRecord.self) == 0)
        #expect(!harness.lock.isHeld)
    }

    @Test("A finished import is counted, so Runs reloads while it stays on screen (#922)")
    func finishedImportIsCounted() async throws {
        let harness = try SyncHarness()
        defer { harness.remove() }
        let center = ImportCenter(importer: importer(harness))
        #expect(center.finishedImports == 0)
        let file = GarminFixtures.resources.appendingPathComponent("fit/easy-run-30min.fit")
        await center.importFiles([file], into: AppNavigation())
        #expect(center.finishedImports == 1)
        #expect(try activity(harness, Self.importId) != nil)
        // A file already in Stride changes nothing stored, but the import still finished.
        await center.importFiles([file], into: AppNavigation())
        #expect(center.finishedImports == 2)
    }

    // MARK: - Helpers

    static func badFile(_ name: String) throws -> Data {
        switch name {
        case "text":
            Data("not a fit file at all, just some words".utf8)
        case "truncated":
            try GarminFixtures.data("fit/easy-run-30min.fit").prefix(2_000)
        case "no timestamps":
            try GarminFixtures.data("fit/no-timestamps.fit")
        case "zip without a FIT file":
            StoredZip.archive([("notes.txt", Data("no runs here".utf8))])
        default:
            Data()
        }
    }

    /// Garmin's summary of the run `row` holds, as the activity search returns it.
    static func garminCopy(of row: ActivityRecord, id: Int64, offsetSec: Int64 = 0, extraMetres: Double = 0)
        -> RecordedActivity
    {
        RecordedActivity(
            id: id, name: "Morning Run", sport: "RUN", startEpochSec: row.startEpochSec + offsetSec,
            timeZone: "Europe/London", durationSec: row.durationSec, movingTimeSec: row.movingTimeSec,
            distanceM: row.distanceM + extraMetres, elevationGainM: row.elevationGainM, avgHr: row.avgHr,
            maxHr: row.maxHr, avgSpeedMps: row.avgSpeedMps, maxSpeedMps: row.maxSpeedMps,
            avgCadenceSpm: row.avgCadenceSpm, calories: 300, source: "GARMIN", hasStreams: false, isRaceFlagged: false)
    }
}

/// A ZIP archive of stored (uncompressed) entries, built in memory for the import tests.
enum StoredZip {
    static func archive(_ entries: [(name: String, data: Data)]) -> Data {
        var body: [UInt8] = []
        var directory: [UInt8] = []
        for entry in entries {
            let name = Array(entry.name.utf8)
            let bytes = [UInt8](entry.data)
            let crc = CRC32.checksum(bytes)
            let offset = UInt32(body.count)
            body += le32(0x0403_4b50) + le16(20) + le16(0) + le16(0) + le16(0) + le16(0)
            body += le32(crc) + le32(UInt32(bytes.count)) + le32(UInt32(bytes.count))
            body += le16(UInt16(name.count)) + le16(0) + name + bytes
            directory += le32(0x0201_4b50) + le16(20) + le16(20) + le16(0) + le16(0) + le16(0) + le16(0)
            directory += le32(crc) + le32(UInt32(bytes.count)) + le32(UInt32(bytes.count))
            directory += le16(UInt16(name.count)) + le16(0) + le16(0) + le16(0) + le16(0) + le32(0) + le32(offset)
            directory += name
        }
        let end =
            le32(0x0605_4b50) + le16(0) + le16(0) + le16(UInt16(entries.count)) + le16(UInt16(entries.count))
            + le32(UInt32(directory.count)) + le32(UInt32(body.count)) + le16(0)
        return Data(body + directory + end)
    }

    private static func le16(_ value: UInt16) -> [UInt8] {
        [UInt8(value & 0xFF), UInt8(value >> 8)]
    }

    private static func le32(_ value: UInt32) -> [UInt8] {
        (0..<4).map { UInt8((value >> (8 * $0)) & 0xFF) }
    }
}
