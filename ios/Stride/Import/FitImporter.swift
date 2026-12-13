import Foundation
import StrideEngine
import os

/// Why an import changed nothing (IOS-034). Each has a clear message (``ImportText``).
enum ImportFailure: Error, Equatable, Sendable {
    /// Neither a FIT file nor a ZIP archive holding one.
    case notFit
    /// A FIT file that is truncated, fails its CRC or has no timestamped record.
    case unreadable
    /// Over the size an activity file can be.
    case tooLarge
    /// The file could not be opened.
    case unopenable
    /// Demo mode is on: imports only go into the runner's own data.
    case demoMode
    /// The database could not be read or written.
    case storage
}

/// What an import did. A ZIP archive may hold several FIT files: the readable ones are imported, the rest counted.
struct ImportReport: Equatable, Sendable {
    /// Ids of the runs it added, in file order.
    var added: [Int64] = []
    /// Ids of the stored runs that files duplicated (imported before, or synced from Garmin); nothing changed.
    var duplicates: [Int64] = []
    /// FIT files in an archive that could not be read and were skipped.
    var unreadable = 0
}

/// Imports FIT files from the Files app, the share sheet or "Open in Stride" (IOS-034).
///
/// Platform I/O only, as Garmin sync: ``FitArchive`` unpacks a ZIP, ``FitReader`` reads the messages with the FIT
/// SDK, and the engine turns them into the activity, laps, streams and route to store (`FitImport.read`) and decides
/// whether a file is a run already stored (`FitImport.duplicateOf`). A new run is written in one transaction and
/// then the sync's recompute (IOS-032) gives it its metrics and re-matches the plan. Importing a file again, or one
/// Garmin already synced, adds nothing; a later Garmin sync of an imported run replaces it (``GarminSyncer``).
struct FitImporter: Sendable {
    /// The largest file read: a ZIP of a few hundred activities. One FIT file is capped by ``FitArchive``.
    static let maxFileBytes = 200 * 1_024 * 1_024

    let holder: StoreHolder
    let preferences: SyncPreferences
    let clock: StrideClock
    var engine: StrideEngine = .shared

    private static var log: Logger { Logger(subsystem: "org.stride.app", category: "import") }

    init(holder: StoreHolder, preferences: SyncPreferences, clock: StrideClock, engine: StrideEngine = .shared) {
        self.holder = holder
        self.preferences = preferences
        self.clock = clock
        self.engine = engine
    }

    /// Imports the file at `url` (a security-scoped URL from the file picker, or a copy in the app's Inbox).
    func importFile(at url: URL) -> Result<ImportReport, ImportFailure> {
        let scoped = url.startAccessingSecurityScopedResource()
        defer {
            if scoped { url.stopAccessingSecurityScopedResource() }
        }
        let size = (try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? 0
        if size > Self.maxFileBytes { return .failure(.tooLarge) }
        guard let data = try? Data(contentsOf: url, options: .mappedIfSafe) else { return .failure(.unopenable) }
        return importData(data)
    }

    /// Imports one FIT file, or every FIT file of a ZIP archive. On failure nothing is stored.
    func importData(_ data: Data) -> Result<ImportReport, ImportFailure> {
        let store = holder.current
        guard store.mode == .real else { return .failure(.demoMode) }
        let files: [Data]
        switch FitArchive.fitFiles(from: data) {
        case .success(let found):
            files = found
        case .failure(let error):
            return .failure(error == FitArchive.tooLarge ? .tooLarge : .notFit)
        }
        let runs = files.compactMap(decode)
        if runs.isEmpty { return .failure(.unreadable) }
        do {
            let report = try save(runs, skipped: files.count - runs.count, in: store)
            return .success(report)
        } catch {
            Self.log.warning("import failed: \(String(describing: type(of: error)), privacy: .public)")
            return .failure(.storage)
        }
    }

    /// The run a FIT file is stored as; nil when it can't be read.
    private func decode(_ file: Data) -> FitImportedRun? {
        guard case .success(let messages) = FitReader.read(file) else { return nil }
        return try? engine.fitImport(messages)
    }

    private func save(_ runs: [FitImportedRun], skipped: Int, in store: StrideStore) throws -> ImportReport {
        var report = ImportReport(unreadable: skipped)
        var stored = try store.activitiesChronological().map(RecordedActivity.init)
        var earliest: String?
        for run in runs {
            if let existing = try engine.fitImportDuplicate(of: run.activity, among: stored) {
                report.duplicates.append(existing)
                continue
            }
            try store.saveImport(run, fallbackZone: clock.zone)
            stored.append(run.activity)
            report.added.append(run.activity.id)
            let day = StoreDates.localDate(
                startEpochSec: run.activity.startEpochSec, timeZone: run.activity.timeZone, fallback: clock.zone)
            earliest = min(earliest ?? day, day)
        }
        guard let earliest else { return report }
        // The sync's recompute: the new runs' metrics, the daily load from their first day, races and best efforts,
        // then the plan's progress. Best effort, as after a sync: the runs are stored either way, and the next sync
        // or import computes what failed here.
        do {
            try MetricsRecomputer(store: store, preferences: preferences, clock: clock, engine: engine)
                .recompute(changed: Set(report.added), from: earliest)
            try PlanProgressRefresher(store: store, preferences: preferences, clock: clock, engine: engine).refresh()
        } catch {
            Self.log.warning("recompute after an import failed")
        }
        return report
    }
}
