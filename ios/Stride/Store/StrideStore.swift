import Foundation
import GRDB
import Synchronization

/// The on-device database (IOS-024): GRDB on SQLite with the tables of
/// Android's Room schema (``StoreSchema``), migrated on open.
///
/// It only loads and saves rows. Every number in it (metrics, daily load,
/// races, best efforts, plan progress, routes) is computed by the shared
/// engine and stored unchanged; queries never aggregate (ADR 0012).
final class StrideStore: Sendable {
    /// Which data this store holds.
    let mode: StoreMode
    /// The database file, or nil for an in-memory store (tests, previews).
    let url: URL?
    private let writer: any DatabaseWriter
    private let written = Mutex(0)

    private init(mode: StoreMode, url: URL?, writer: any DatabaseWriter) throws {
        self.mode = mode
        self.url = url
        self.writer = writer
        try StoreSchema.migrator().migrate(writer)
    }

    /// Opens (creating and migrating if needed) a mode's database file in a
    /// directory, with the file protection class and excluded from backup.
    static func open(_ mode: StoreMode, in directory: URL) throws -> StrideStore {
        try StoreFiles.prepareDirectory(directory)
        let url = StoreFiles.databaseURL(mode, in: directory)
        let queue = try DatabaseQueue(path: url.path(percentEncoded: false))
        try StoreFiles.protect(url)
        return try StrideStore(mode: mode, url: url, writer: queue)
    }

    /// A migrated in-memory store.
    static func inMemory(_ mode: StoreMode = .real) throws -> StrideStore {
        try StrideStore(mode: mode, url: nil, writer: DatabaseQueue())
    }

    /// Reads in one transaction.
    func read<T>(_ body: (Database) throws -> T) throws -> T {
        try writer.read(body)
    }

    /// Writes in one transaction.
    func write<T>(_ body: (Database) throws -> T) throws -> T {
        defer { written.withLock { $0 += 1 } }
        return try writer.write(body)
    }

    /// Goes up after every write: two equal counts mean that no row changed between them.
    var writes: Int {
        written.withLock { $0 }
    }

    /// Closes the connection; later reads and writes fail.
    func close() throws {
        try writer.close()
    }
}

// MARK: - Saved plan

/// The saved plan and one previous revision, as `PlanRepository` keeps them on
/// Android. The plan is the engine's JSON; validating it is the engine's job.
extension StrideStore {
    /// The saved plan, if any.
    func savedPlan() throws -> SavedPlanRecord? {
        try read { db in try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.current) }
    }

    /// The revision kept for a single undo, if any.
    func previousPlan() throws -> SavedPlanRecord? {
        try read { db in try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.previous) }
    }

    /// What ``deletePlan(keeping:)`` kept of the plan deleted last, until another one is saved.
    func deletedPlan() throws -> SavedPlanRecord? {
        try read { db in try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.deleted) }
    }

    /// Saves a plan as the current revision, with the adaptation `state` the
    /// engine gave for it. With `keepingPrevious` the plan it replaces becomes
    /// the previous revision (a re-plan); otherwise any previous revision is
    /// dropped (a new plan). Progress and overrides of other plans are deleted,
    /// as Android's `clearExcept` does.
    func savePlan(id planId: String, json: String, state: String? = nil, keepingPrevious: Bool) throws {
        try write { db in
            let replaced = try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.current)
            try SavedPlanRecord.deleteOne(db, key: SavedPlanRecord.Slot.previous)
            try SavedPlanRecord.deleteOne(db, key: SavedPlanRecord.Slot.deleted)
            if keepingPrevious, var replaced {
                replaced.slot = .previous
                try replaced.insert(db)
            }
            try SavedPlanRecord(slot: .current, planId: planId, planJson: json, stateJson: state).save(db)
            try Self.clearProgress(db, except: planId)
        }
    }

    /// Stores a new adaptation state with the current revision (the plan
    /// itself unchanged).
    func savePlanState(_ state: String) throws {
        try write { db in
            guard var current = try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.current) else { return }
            current.stateJson = state
            try current.update(db)
        }
    }

    /// Makes the previous revision current again (one level: it has no previous
    /// of its own). `json` and `state` are what the engine's undo gave for it
    /// (nil keeps the previous revision's own). Returns it, or nil when there is
    /// nothing to restore.
    @discardableResult
    func restorePreviousPlan(json: String? = nil, state: String? = nil) throws -> SavedPlanRecord? {
        try write { db in
            guard var previous = try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.previous) else {
                return nil
            }
            try SavedPlanRecord.deleteOne(db, key: SavedPlanRecord.Slot.previous)
            previous.slot = .current
            previous.planJson = json ?? previous.planJson
            previous.stateJson = state ?? previous.stateJson
            try previous.save(db)
            try Self.clearProgress(db, except: previous.planId)
            return previous
        }
    }

    /// Deletes the saved plan, its previous revision, and all plan progress. `json` is what the engine leaves of it for
    /// the next new plan (its longer long runs, #1219).
    func deletePlan(keeping json: String? = nil) throws {
        try write { db in
            let current = try SavedPlanRecord.fetchOne(db, key: SavedPlanRecord.Slot.current)
            _ = try SavedPlanRecord.deleteAll(db)
            if let json, let current {
                try SavedPlanRecord(slot: .deleted, planId: current.planId, planJson: json, stateJson: nil).insert(db)
            }
            _ = try PlanProgressRecord.deleteAll(db)
            _ = try PlanProgressOverrideRecord.deleteAll(db)
        }
    }

    private static func clearProgress(_ db: Database, except planId: String) throws {
        let planColumn = Column("plan_id")
        _ = try PlanProgressRecord.filter(planColumn != planId).deleteAll(db)
        _ = try PlanProgressOverrideRecord.filter(planColumn != planId).deleteAll(db)
    }
}
