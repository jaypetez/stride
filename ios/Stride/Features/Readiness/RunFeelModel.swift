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

/// What came of saving how a run felt.
struct RunFeelSaved: Sendable {
    var screen = RunNoteScreen.clear
    /// To ask, with training stopped already; nil when there is nothing to ask.
    var asking: SignQuestion?
    /// False: the note, or the stop for it, could not be saved. The stop holds all the same until the app closes.
    var saved = false
    /// Training is stopped already, when the run is an older one that stops nothing itself.
    var isStopped = false

    /// What to say when there is nothing to ask.
    var notice: RunNoteNotice? {
        guard asking == nil else { return nil }
        switch screen {
        case .clear: return nil
        case .stops: return .stopped
        // "Your training does not change" would be wrong beside a stop.
        case .older: return isStopped ? .stopped : .older
        }
    }
}

/// An effort and a note as they were typed.
struct RunFeelDraft: Equatable, Sendable {
    var effort: Int?
    var note: String?
}

/// How one run felt, read from and written to the store (Android `RunFeelCheckIn`). Blocking. It changes no engine
/// number, and the note never leaves the phone but in the export the runner makes.
struct RunFeelStore: Sendable {
    let store: @Sendable () -> StrideStore?
    let clock: StrideClock
    var engine: StrideEngine = .shared
    /// Where a warning sign in the note stops training (#1313).
    var checkIns: CheckInStore = .app

    /// The answer in words, nil before there is one. `isRun` is false for an activity that is not a run, or is gone.
    func read(_ activityId: Int64) throws -> (isRun: Bool, feel: RunFeelView?) {
        guard let store = store() else { throw TodayLoader.NoDatabase() }
        guard let activity = try run(activityId, in: store) else { return (false, nil) }
        return (true, try store.runFeel(activityId: activity.id).map { try engine.runFeelView(RunFeel($0)) })
    }

    /// Replaces what was there; an answer with neither effort nor note removes it. A warning sign in the note of a
    /// recent run stops training before the note is kept, and a note whose stop could not be saved is not kept either,
    /// so saving it again screens it again. A run that cannot be read counts as a recent one. What failed is never
    /// logged: it could say what the note held.
    func save(_ activityId: Int64, effort: Int?, note: String?) -> RunFeelSaved {
        var result = RunFeelSaved()
        guard let store = store() else { return result }
        do {
            let known = Result {
                (run: try run(activityId, in: store), feel: try store.runFeel(activityId: activityId))
            }
            // Gone, or of the other side, demo or real.
            if case .success(let known) = known, known.run == nil { return result }
            let before = try? known.get()
            let given = RunFeel(activityId: activityId, effort: effort, note: note, updatedAt: clock.nowISO)
            // First of all: an effort off the scale must not hide what the note says.
            result.screen = try engine.screenRunNote(
                note, before: before?.feel?.note, runDate: before?.run?.localDate ?? clock.today, today: clock.today)
            result.isStopped = result.screen == .older && checkIns.summary(store.mode, clock: clock).stopped
            if result.screen == .stops, let note {
                defer { result.asking = checkIns.question(note: note, store.mode) }
                try checkIns.stop(forRunNote: note, store.mode, clock: clock)
            }
            _ = try known.get()
            try keep(given, in: store)
            result.saved = true
        } catch {
            result.saved = false
        }
        return result
    }

    /// The "no" to the question about the note. Returns whether something still stops training, "severe pain" in the
    /// same note among it; throws when it could not be saved, and then the stop and its question stay.
    func deny() throws -> Bool {
        guard let store = store() else { throw TodayLoader.NoDatabase() }
        try checkIns.denyOnRun(store.mode)
        return checkIns.summary(store.mode, clock: clock).stopped
    }

    /// The "yes": training is stopped, also when something ended the stop while the question about the `note` was
    /// open. A stop that cannot be saved holds all the same until the app closes.
    func confirm(_ activityId: Int64, note: String) {
        guard let store = store() else { return }
        // Not on the other side, demo or real. A run that cannot be read stops all the same.
        if case .success(nil) = Result(catching: { try run(activityId, in: store) }) { return }
        try? checkIns.stop(forRunNote: note, store.mode, clock: clock)
    }

    private func run(_ activityId: Int64, in store: StrideStore) throws -> ActivityRecord? {
        guard let activity = try store.read({ db in try ActivityRecord.fetchOne(db, key: activityId) }),
            engine.isRun(sport: activity.sport)
        else { return nil }
        return activity
    }

    private func keep(_ given: RunFeel, in store: StrideStore) throws {
        guard let entry = try engine.runFeelEntry(given) else {
            return try store.deleteRunFeel(activityId: given.activityId)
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
    /// What could not be saved, to try again with; in memory only.
    private(set) var unsaved: RunFeelDraft?
    /// The question about a warning sign in the note. Training is stopped until it is answered with "no".
    private(set) var asking: SignQuestion?
    private(set) var isAnswering = false
    /// The "no" could not be saved: training is still stopped, and it is asked again.
    private(set) var signFailed = false
    /// What a warning sign in the note led to, when there is nothing to ask.
    private(set) var notice: RunNoteNotice?
    /// The run and the note ``asking`` is about.
    @ObservationIgnored private var asked: (run: Int64, note: String)?
    /// The last save: they are kept in the order of the taps.
    @ObservationIgnored private var last: Task<RunFeelSaved, Never>?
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

    /// True once the answer is stored, or removed without an effort and a note, and there is nothing to ask or to say
    /// about it: the sheet can close. A later save without a question of its own leaves an open one where it is.
    func save(_ activityId: Int64, effort: Int?, note: String?) async -> Bool {
        let store = store
        let before = last
        let saving = Task.detached {
            _ = await before?.value
            return store.save(activityId, effort: effort, note: note)
        }
        last = saving
        let result = await saving.value
        failed = !result.saved
        unsaved = result.saved ? nil : RunFeelDraft(effort: effort, note: note)
        if let question = result.asking {
            asking = question
            asked = (activityId, note ?? "")
            signFailed = false
            notice = nil
        } else if asking == nil, let said = result.notice {
            notice = said
        }
        if result.saved { await load(activityId) }
        return result.saved && asking == nil && notice == nil
    }

    /// The answer to the question. Only a "no" that is saved ends the stop; a "yes" keeps it once more. True when there
    /// is nothing left to show.
    func answerSign(had: Bool) async -> Bool {
        guard let question = asking, !isAnswering else { return false }
        isAnswering = true
        signFailed = false
        let store = store
        if had {
            if let asked { await Task.detached { store.confirm(asked.run, note: asked.note) }.value }
            isAnswering = false
            guard asking == question else { return false }
            asking = nil
            notice = .stopped
            return false
        }
        let stopped = await Task.detached { try? store.deny() }.value
        isAnswering = false
        // The sheet was closed meanwhile.
        guard asking == question else { return false }
        guard let stopped else {
            signFailed = true
            return false
        }
        asking = nil
        notice = stopped ? .stopped : nil
        return !stopped && unsaved == nil
    }

    /// The sheet opens: what went wrong before is over, but what could not be saved is there to go on from.
    func opened() {
        failed = false
        closed()
    }

    /// The sheet is gone: without an answer the stop stays.
    func closed() {
        asking = nil
        asked = nil
        signFailed = false
        notice = nil
    }
}
