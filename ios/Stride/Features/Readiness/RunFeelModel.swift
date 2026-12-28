import Foundation
import Observation
import StrideEngine

extension RunFeel {
    init(_ record: RunFeelRecord) {
        self.init(
            activityId: record.activityId, effort: record.effort, note: record.note, updatedAt: record.updatedAt)
    }

    /// `note` as far as it is kept, so that nothing typed after it is lost without a word.
    static func limited(_ note: String) -> String {
        guard note.utf16.count > noteLimit else { return note }
        var length = 0
        let kept = note.unicodeScalars.prefix { scalar in
            length += UTF16.width(scalar)
            return length <= noteLimit
        }
        return String(String.UnicodeScalarView(kept))
    }
}

/// How one run felt, read from and written to the store (Android `RunFeelRepository`). Blocking. It changes no engine
/// number, and the note never leaves the phone but in the export the runner makes.
struct RunFeelStore: Sendable {
    let store: @Sendable () -> StrideStore?
    let clock: StrideClock
    var engine: StrideEngine = .shared

    /// The answer in words, nil before there is one. `isRun` is false for an activity that is not a run, or is gone.
    func read(_ activityId: Int64) throws -> (isRun: Bool, feel: RunFeelView?) {
        guard let store = store() else { throw TodayLoader.NoDatabase() }
        guard let activity = try store.read({ db in try ActivityRecord.fetchOne(db, key: activityId) }),
            engine.isRun(sport: activity.sport)
        else { return (false, nil) }
        return (true, try store.runFeel(activityId: activityId).map { try engine.runFeelView(RunFeel($0)) })
    }

    /// Replaces what was there; an answer with neither effort nor note removes it.
    func save(_ activityId: Int64, effort: Int?, note: String?) throws {
        guard let store = store() else { throw TodayLoader.NoDatabase() }
        let given = RunFeel(activityId: activityId, effort: effort, note: note, updatedAt: clock.nowISO)
        guard let entry = try engine.runFeelEntry(given) else {
            return try store.deleteRunFeel(activityId: activityId)
        }
        try store.saveRunFeel(
            RunFeelRecord(
                activityId: entry.activityId, effort: entry.effort, note: entry.note, updatedAt: entry.updatedAt))
    }
}

/// The state of "How did it feel?" on a run's page.
@MainActor
@Observable
final class RunFeelModel {
    /// Nothing is asked before the stored answer is read: an invitation in its place could overwrite it.
    private(set) var isReady = false
    private(set) var feel: RunFeelView?
    private(set) var failed = false
    private let store: RunFeelStore

    init(store: RunFeelStore) {
        self.store = store
    }

    func load(_ activityId: Int64) async {
        let store = store
        let read = await Task.detached { try? store.read(activityId) }.value
        isReady = read?.isRun == true
        feel = read?.feel
    }

    /// True once the answer is stored, or removed without an effort and a note.
    func save(_ activityId: Int64, effort: Int?, note: String?) async -> Bool {
        let store = store
        let saved = await Task.detached { (try? store.save(activityId, effort: effort, note: note)) != nil }.value
        failed = !saved
        if saved { await load(activityId) }
        return saved
    }

    /// The sheet opens again: what went wrong before is over.
    func opened() {
        failed = false
    }
}
