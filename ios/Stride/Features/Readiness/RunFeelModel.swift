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
    /// False: the note, or the stop for it, could not be saved.
    var saved = false
    /// The stop could not be saved: it holds all the same until the app closes.
    var stopUnsaved = false
    /// Whose stop it is, the demo's or the runner's.
    var mode: StoreMode?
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

/// What is stored of how a run felt.
struct RunFeelStored: Sendable {
    /// False for an activity that is not a run, or is gone.
    var isRun = false
    var feel: RunFeelView?
}

/// What the answer to the question about the note came to.
enum RunFeelAnswered: Equatable, Sendable {
    case ended
    /// Something stops training. `saved`: also once the app was closed.
    case stopped(saved: Bool)
    /// The app is on the other side now, demo or real: the question was not about these answers.
    case otherSide
}

/// How one run felt, read from and written to the store (Android `RunFeelCheckIn`). Blocking. It changes no engine
/// number, and the note never leaves the phone but in the export the runner makes.
struct RunFeelStore: Sendable {
    let store: @Sendable () -> StrideStore?
    let clock: StrideClock
    var engine: StrideEngine = .shared
    /// Where a warning sign in the note stops training (#1313).
    var checkIns: CheckInStore = .app

    /// The answer in words, nil before there is one.
    func read(_ activityId: Int64) throws -> RunFeelStored {
        guard let store = store() else { throw TodayLoader.NoDatabase() }
        guard let activity = try run(activityId, in: store) else { return RunFeelStored() }
        let feel = try store.runFeel(activityId: activity.id).map { try engine.runFeelView(RunFeel($0)) }
        return RunFeelStored(isRun: true, feel: feel)
    }

    /// Replaces what was there; an answer with neither effort nor note removes it. A warning sign in the note of a
    /// recent run stops training before the note is kept, and a note whose stop could not be saved is not kept either,
    /// so saving it again screens it again. A run that cannot be read counts as a recent one. What failed is never
    /// logged: it could say what the note held.
    func save(_ activityId: Int64, effort: Int?, note: String?) -> RunFeelSaved {
        var result = RunFeelSaved()
        guard let store = store() else { return result }
        result.mode = store.mode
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
                do {
                    try checkIns.stop(forRunNote: note, store.mode, clock: clock)
                } catch {
                    result.stopUnsaved = !checkIns.isStopSaved(store.mode, clock: clock)
                    throw error
                }
            }
            _ = try known.get()
            try keep(given, in: store)
            result.saved = true
        } catch {
            result.saved = false
        }
        return result
    }

    /// The "no" to the question about a note kept in `mode`. Something can still stop training, "severe pain" in the same
    /// note among it; throws when the "no" could not be saved, and then the stop and its question stay.
    func deny(_ mode: StoreMode) throws -> RunFeelAnswered {
        guard store()?.mode == mode else { return .otherSide }
        try checkIns.denyOnRun(mode)
        return checkIns.summary(mode, clock: clock).stopped ? .stopped(saved: true) : .ended
    }

    /// The "yes": training is stopped, also when something ended the stop while the question about the `note` was open, and
    /// when the run is gone since. A stop that cannot be saved holds all the same until the app closes.
    func confirm(note: String, _ mode: StoreMode) -> RunFeelAnswered {
        guard store()?.mode == mode else { return .otherSide }
        do {
            try checkIns.confirm(runNote: note, mode, clock: clock)
            return .stopped(saved: true)
        } catch {
            // The stop of the note itself can be on file already.
            return .stopped(saved: checkIns.isStopSaved(mode, clock: clock))
        }
    }

    /// "Try again": saves the stop that could not be saved. False: it still ends when the app closes.
    func saveStop() -> Bool {
        guard let mode = store()?.mode else { return false }
        try? checkIns.saveAnswers(mode)
        return !checkIns.summary(mode, clock: clock).stopped || checkIns.isStopSaved(mode, clock: clock)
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
    /// What the open sheet holds. It is kept here so that turning the phone or resizing the window loses nothing typed.
    var draft = RunFeelDraft()
    /// The question about a warning sign in the note. Training is stopped until it is answered with "no".
    private(set) var asking: SignQuestion?
    private(set) var isAnswering = false
    /// The "no" could not be saved: training is still stopped, and it is asked again.
    private(set) var signFailed = false
    /// What a warning sign in the note led to, when there is nothing to ask.
    private(set) var notice: RunNoteNotice?
    /// The stop holds only until the app closes: it could not be saved.
    private(set) var stopUnsaved = false
    private(set) var isSavingStop = false
    /// Goes up with everything new to show in place of the form.
    private(set) var news = 0
    /// There is a question to answer or something to read.
    var hasNews: Bool { asking != nil || notice != nil }
    /// The note ``asking`` is about, and whose it is.
    @ObservationIgnored private var asked: (note: String, mode: StoreMode)?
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
        // What could not be saved belongs to a run that is still there.
        if read?.isRun == false { unsaved = nil }
    }

    /// True once the answer is stored, or removed without an effort and a note, and there is nothing to ask or to say
    /// about it: the sheet can close. A later save without a question of its own leaves an open one where it is.
    func save(_ activityId: Int64, effort: Int?, note: String?) async -> Bool {
        failed = false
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
        if let question = result.asking, let mode = result.mode {
            asking = question
            asked = (note ?? "", mode)
            signFailed = false
            notice = nil
            stopUnsaved = result.stopUnsaved
            news += 1
        } else if asking == nil, let said = result.notice {
            notice = said
            stopUnsaved = result.stopUnsaved
            news += 1
        }
        if result.saved { await load(activityId) }
        return result.saved && !hasNews
    }

    /// The answer to the question. Only a "no" that is saved ends the stop; a "yes" keeps it once more. True when there
    /// is nothing left to show.
    func answerSign(had: Bool) async -> Bool {
        guard let question = asking, let asked, !isAnswering else { return false }
        isAnswering = true
        signFailed = false
        let store = store
        let answered = await Task.detached { () -> RunFeelAnswered? in
            had ? store.confirm(note: asked.note, asked.mode) : try? store.deny(asked.mode)
        }.value
        isAnswering = false
        // The sheet was closed meanwhile.
        guard asking == question else { return false }
        switch answered {
        case nil:
            signFailed = true
            news += 1
            return false
        case .ended:
            asking = nil
            stopUnsaved = false
            return unsaved == nil
        case .stopped(let saved):
            asking = nil
            notice = .stopped
            stopUnsaved = !saved
            news += 1
            return false
        case .otherSide:
            closed()
            return true
        }
    }

    /// "Try again" for a stop that could not be saved. With a note that waits it is that note again, whose sign stops
    /// training as the first time, and is asked about again; else the kept answers. True as for ``save(_:effort:note:)``.
    func saveStop(_ activityId: Int64) async -> Bool {
        guard stopUnsaved, !isSavingStop else { return false }
        isSavingStop = true
        defer { isSavingStop = false }
        if let unsaved {
            let isDone = await save(activityId, effort: unsaved.effort, note: unsaved.note)
            if isDone || !stopUnsaved { return isDone }
        }
        let store = store
        if await Task.detached(operation: { store.saveStop() }).value { stopUnsaved = false }
        return false
    }

    /// The sheet opens on what could not be saved, else on the stored answer. A question or a notice that came after the
    /// sheet had closed is still there, and comes first.
    func opened() {
        failed = false
        draft = unsaved ?? RunFeelDraft(effort: feel?.effort, note: feel?.note)
    }

    /// The sheet is gone: without an answer the stop stays. `shown` is ``news`` when it closed; what came after that was
    /// not seen, and stays.
    func closed(shown: Int? = nil) {
        guard shown == nil || shown == news else { return }
        asking = nil
        asked = nil
        signFailed = false
        notice = nil
        stopUnsaved = false
        draft = RunFeelDraft()
    }
}
