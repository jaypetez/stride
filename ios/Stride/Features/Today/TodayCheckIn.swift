import Foundation
import Observation
import StrideEngine
import Synchronization

/// Counts the changes to the kept answers. A view that reads ``revision`` runs again after each one, in every window.
@MainActor
@Observable
final class CheckInChanges {
    private(set) var revision = 0

    /// Runs after each change of an answer or by the runner to the plan (``CheckInFollower``).
    @ObservationIgnored var onAnswer: (@MainActor () -> Void)?

    nonisolated init() {}

    fileprivate func add(onlyPlan: Bool) {
        revision += 1
        if !onlyPlan { onAnswer?() }
    }
}

/// An answer could not be saved.
struct CheckInNotSaved: Error, Equatable {
    /// It holds all the same until the app closes. Otherwise it would end or ease a hold, which stays.
    let counts: Bool
}

/// What the runner answered about illness and pain (#1134, #1135, IOS-121; Android `CheckInStore`): it belongs to the
/// runner, not to a plan, and holds until the engine says it is over, or for a cardiac answer until the runner confirms
/// that a clinician has cleared them. The kept text is the engine's: Swift stores it and never reads it (ADR 0012).
///
/// The real answers are a file next to the database: protected by iOS Data Protection and kept out of iCloud and device
/// backups (``StoreFiles``). They are never in the export, the widget, a notification or a log. The demo's are in
/// memory only. A file that cannot be read counts as a stop, never as "no answer".
///
/// An answer that adds a hold counts from the moment it is given, also when it cannot be saved. What ends or eases one
/// (a milder answer, a "no", a take-back, a clearance, deleting) counts only once it is saved, so a stop never comes
/// back after the app was closed.
final class CheckInStore: Sendable {
    /// The app's: Today and the plan write it; every surface that shows, sends or explains a session reads it. The
    /// unit-test host's is in memory.
    static let app = CheckInStore(
        directory: try? AppServices.isTestHost ? nil : StoreFiles.defaultDirectory())

    static let fileName = "check-ins.json"
    /// The illness answer alone, as the app kept it before the pain check-in. It is read until the next write.
    static let oldFileName = "check-in.json"

    /// Also changed in `PlanDayLogs.swift`, as ``state``.
    struct Kept {
        var demo = KeptCheckIns(stored: nil)
        /// The last value read or written. It alone knows whether the last answer can be taken back or asked about.
        var real = KeptCheckIns(stored: nil)
        /// ``real`` is newer than the file.
        var unsaved = false
        var writes = 0
        /// The days they held, and those tired readings eased.
        var days: PlanDayLogs
    }

    /// Goes up after every write, whichever window made it: what a screen shows was built under the answer before it
    /// (`reloadsOnDataChange` listens).
    let changes = CheckInChanges()

    private let file: URL?
    private let oldFile: URL?
    let engine: StrideEngine
    let state: Mutex<Kept>

    /// Without a `directory` the answers are in memory only (tests and previews).
    init(directory: URL? = nil, engine: StrideEngine = .shared) {
        file = directory?.appending(component: Self.fileName, directoryHint: .notDirectory)
        oldFile = directory?.appending(component: Self.oldFileName, directoryHint: .notDirectory)
        self.engine = engine
        state = Mutex(Kept(days: PlanDayLogs(directory: directory)))
    }

    /// Everything kept, for the engine.
    func kept(_ mode: StoreMode) -> KeptCheckIns {
        state.withLock { read(mode, $0) }
    }

    /// Goes up with every write, before ``changes`` announces it.
    var writes: Int {
        state.withLock { $0.writes }
    }

    /// What the answers mean on the clock's today without a plan.
    func summary(_ mode: StoreMode, clock: StrideClock) -> CheckInSummary {
        engine.checkInSummary(kept(mode), today: clock.today)
    }

    /// The "no" to the question about the note on a run. Without an open question nothing changes either.
    func denyOnRun(_ mode: StoreMode) throws {
        try end(mode) { try engine.deniedOnRun($0) }
    }

    /// "I tapped this by mistake" is possible for the last illness answer.
    func canTakeBack(_ mode: StoreMode, clock: StrideClock) -> Bool {
        engine.takeBackLeft(kept(mode), now: clock.epochSec) != nil
    }

    /// What to say after an answer that was not saved and does not count: a warning sign in it, or an earlier answer,
    /// can have stopped training all the same.
    func notCounted(_ mode: StoreMode, clock: StrideClock) -> String {
        summary(mode, clock: clock).stopped ? CheckInText.stoppedNotSaved : CheckInText.notCounted
    }

    // MARK: - Answers

    /// Keeps `symptom` as the engine's rule allows: a milder answer changes nothing while a stricter hold is on. Throws
    /// ``CheckInNotSaved`` when it cannot be saved.
    func answer(_ symptom: CheckInSymptom, _ mode: StoreMode, clock: StrideClock) throws {
        try hold(mode, clock) {
            try engine.illnessAnswered($0, symptom: symptom, today: clock.today, at: clock.epochSec)
        }
    }

    /// Stops training for a warning sign in the `note` on how a run felt (#1313), which is read and never kept. Throws
    /// as ``answer(_:_:clock:)`` does; the stop counts either way.
    func stop(forRunNote note: String, _ mode: StoreMode, clock: StrideClock) throws {
        try hold(mode, clock, keepsDays: true) { try engine.stoppedByRun($0, note: note, today: clock.today) }
    }

    /// The "yes" to the question about that note: training is stopped, and the question is closed. Throws as above.
    func confirm(runNote note: String, _ mode: StoreMode, clock: StrideClock) throws {
        try hold(mode, clock, keepsDays: true) { try engine.confirmedOnRun($0, note: note, today: clock.today) }
    }

    /// `keepsDays`: the next answer is about pain, and takes the place of one that held days before today.
    private func hold(
        _ mode: StoreMode, _ clock: StrideClock, keepsDays: Bool = false,
        _ change: (KeptCheckIns) throws -> KeptCheckIns
    ) throws {
        defer { announce() }
        try state.withLock { kept in
            let before = read(mode, kept)
            let next = try change(before)
            if keepsDays { keepHeldDays(of: before, mode, clock, &kept) }
            do {
                try replace(next, mode, &kept)
            } catch {
                throw try holdUnsaved(next, before, mode, clock, &kept)
            }
        }
    }

    /// Keeps the pain answer in `report` as ``answer(_:_:clock:)`` does; its note is read and never kept. "Nothing
    /// hurts" ends the last one, so it counts only when the plans in `store` say no more about it too.
    func answer(_ report: PainReport, in store: StrideStore, clock: StrideClock) throws {
        defer { announce() }
        try state.withLock { kept in
            let before = read(store.mode, kept)
            keepHeldDays(of: before, store.mode, clock, &kept)
            do {
                try replace(in: store, &kept) {
                    try engine.painAnswered(before, report: report, today: clock.today, plans: $0)
                }
            } catch {
                let next = try engine.painAnswered(before, report: report, today: clock.today, plans: []).kept
                // Only the plans may have failed, and they need no change for an answer that ends nothing.
                if report.severity != .none, (try? replace(next, store.mode, &kept)) != nil { return }
                throw try holdUnsaved(next, before, store.mode, clock, &kept)
            }
        }
    }

    /// The question about a warning sign in the `note` just given; nil when there is none to ask.
    func question(note: String, _ mode: StoreMode) -> SignQuestion? {
        engine.signQuestion(kept(mode), note: note)
    }

    // MARK: - What ends an answer

    /// The "no" to that question. Without an open question nothing changes, a stop least of all.
    func deny(_ report: PainReport, in store: StrideStore, clock: StrideClock) throws {
        try end(in: store) { try engine.signDenied($0, report: report, today: clock.today, plans: $1) }
    }

    /// "I tapped this by mistake": puts back what the last illness answer replaced, while the engine still allows it.
    /// Today is noted again, by what still holds it, when it is next worked out.
    func takeBack(_ mode: StoreMode, clock: StrideClock) throws {
        let before = kept(mode)
        try end(mode) { engine.takenBack($0, now: clock.epochSec) }
        guard kept(mode) != before else { return }
        changeDays(mode) { engine.planDayTakenBack($0, today: clock.today) }
    }

    /// The runner confirms that a clinician has cleared them: the only end of a cardiac answer.
    func clinicianCleared(_ mode: StoreMode, clock: StrideClock) throws {
        try end(mode) { try engine.clearedByClinician($0, today: clock.today) }
    }

    /// Deletes the illness answer; a cardiac one and one that cannot be read stay.
    func deleteIllness(in store: StrideStore, clock: StrideClock) throws {
        // A cardiac answer stays, and so do its days.
        let deletes = { (kept: KeptCheckIns) in
            try self.engine.illnessDeleted(kept, today: clock.today, plans: []).kept != kept
        }
        try end(in: store, forgetting: clock, when: deletes) {
            try engine.illnessDeleted($0, today: clock.today, plans: $1)
        }
    }

    /// Deletes the pain answer; one that cannot be read stays.
    func deletePain(in store: StrideStore, clock: StrideClock) throws {
        try end(in: store, forgetting: clock) { try engine.painDeleted($0, plans: $1) }
    }

    /// Deletes every answer that can be deleted.
    func deleteAnswers(in store: StrideStore, clock: StrideClock) throws {
        try end(in: store, forgetting: clock) {
            let painless = try engine.painDeleted($0, plans: $1)
            return try engine.illnessDeleted(painless.kept, today: clock.today, plans: painless.plans)
        }
    }

    /// Drops the days too old to count: whenever the app opens. A file that cannot be read is left alone.
    func forgetOldDays(clock: StrideClock) throws {
        let changed = try state.withLock { kept -> Bool in
            guard file != nil, !kept.unsaved, let before = try? readFiles() else { return false }
            let next = try engine.oldCheckInDaysForgotten(before, today: clock.today)
            guard next != before else { return false }
            try save(next)
            kept.real = next
            return true
        }
        if changed { announce() }
    }

    /// Forgets the demo's answers.
    func endDemo() {
        defer { announce() }
        state.withLock {
            $0.demo = KeptCheckIns(stored: nil)
            $0.days.endDemo()
        }
    }

    /// Deletes every answer ("Delete all data").
    func removeAll() throws {
        defer { announce() }
        try state.withLock { kept in
            for file in [oldFile, file].compactMap({ $0 }) { try StoreFiles.removeFile(file) }
            try kept.days.removeAll()
            kept = Kept(writes: kept.writes, days: kept.days)
        }
    }

    // MARK: - Storage

    /// Also after a write that failed: a stop that could not be saved holds all the same. The answers about energy,
    /// which the database keeps, are announced here too. `onlyPlan`: nothing but the screens follows it.
    func announce(onlyPlan: Bool = false) {
        state.withLock { $0.writes += 1 }
        Task { @MainActor [changes] in changes.add(onlyPlan: onlyPlan) }
    }

    private func end(_ mode: StoreMode, _ change: (KeptCheckIns) throws -> KeptCheckIns) throws {
        defer { announce() }
        try state.withLock { kept in
            try replace(try change(read(mode, kept)), mode, &kept)
        }
    }

    /// With `forgetting` the days the answers held go too, and first: when that fails, or the app is closed in between,
    /// there is still an answer to delete them with.
    private func end(
        in store: StrideStore, forgetting clock: StrideClock? = nil,
        when deletes: (KeptCheckIns) throws -> Bool = { _ in true },
        _ change: (KeptCheckIns, [KeptPlan]) throws -> CheckInChange
    ) throws {
        defer { announce() }
        let days = try clock.map { (clock: $0, input: try store.planDayInput($0)) }
        try state.withLock { kept in
            let before = read(store.mode, kept)
            if let days, try deletes(before) {
                try forgetDays(store.mode, days.input, clock: days.clock, all: true, &kept)
            }
            try replace(in: store, &kept) { try change(before, $0) }
        }
    }

    func read(_ mode: StoreMode, _ kept: Kept) -> KeptCheckIns {
        if mode == .demo { return kept.demo }
        guard file != nil, !kept.unsaved else { return kept.real }
        guard let stored = try? readFiles() else { return .unreadable }
        return stored == kept.real ? kept.real : stored
    }

    /// `next` could not be saved in place of `before`: what of it adds a hold counts all the same, in memory. Returns
    /// what to throw.
    private func holdUnsaved(
        _ next: KeptCheckIns, _ before: KeptCheckIns, _ mode: StoreMode, _ clock: StrideClock, _ kept: inout Kept
    ) throws -> CheckInNotSaved {
        let held = try engine.checkInsWithUnsaved(before, next: next, today: clock.today)
        // Also when the text is the same: a warning sign can end the take-back and change nothing else.
        if mode == .demo {
            kept.demo = held
        } else {
            kept.real = held
            if held != before { kept.unsaved = true }
        }
        return CheckInNotSaved(counts: held == next)
    }

    /// The answers and the plans that named them change together or not at all.
    private func replace(
        in store: StrideStore, _ kept: inout Kept, _ change: ([KeptPlan]) throws -> CheckInChange
    ) throws {
        let before = store.mode == .demo ? kept.demo : try? readFiles()
        var saved = false
        let next: KeptCheckIns
        do {
            next = try store.rewordPlans(change) {
                if store.mode == .real { try save($0) }
                saved = true
            }
        } catch {
            // The database did not keep the plans after all.
            if saved, store.mode == .real, let before { try? save(before) }
            throw error
        }
        if store.mode == .demo {
            kept.demo = next
        } else {
            kept.real = next
            kept.unsaved = false
        }
    }

    /// `next` counts only once it is saved.
    private func replace(_ next: KeptCheckIns, _ mode: StoreMode, _ kept: inout Kept) throws {
        if mode == .demo {
            kept.demo = next
            return
        }
        try save(next)
        kept.real = next
        kept.unsaved = false
    }

    /// What the files hold. Throws when one is there and cannot be read.
    private func readFiles() throws -> KeptCheckIns {
        if let text = try Self.text(file) { return KeptCheckIns(stored: text) }
        if let old = try Self.text(oldFile) { return KeptCheckIns(checkIn: old) }
        return KeptCheckIns(stored: nil)
    }

    private func save(_ next: KeptCheckIns) throws {
        guard let file, let oldFile else { return }
        if let text = next.stored {
            try StoreFiles.write(text, to: file)
            try StoreFiles.removeFile(oldFile)
        } else {
            // The old file first: it would count again without the new one.
            try StoreFiles.removeFile(oldFile)
            try StoreFiles.removeFile(file)
        }
    }

    private static func text(_ file: URL?) throws -> String? {
        guard let file else { return nil }
        do {
            return try String(contentsOf: file, encoding: .utf8)
        } catch let error as CocoaError where error.code == .fileReadNoSuchFile || error.code == .fileNoSuchFile {
            return nil
        }
    }
}

// MARK: - What the file does not have

extension CheckInStore {
    /// Whether what stops training now would still stop it after the app was closed. Illness and pain each count alone:
    /// a stop for pain on file does not keep the one for a warning sign. Answers that cannot be read stop it then too.
    func isStopSaved(_ mode: StoreMode, clock: StrideClock) -> Bool {
        guard mode == .real, file != nil else { return true }
        let now = summary(mode, clock: clock)
        let stored = storedSummary(clock)
        let keepsSign = !now.needsClearance || stored.needsClearance || stored.unreadable
        let keepsPain = now.painPhase != .stopped || stored.painPhase == .stopped || stored.painUnreadable
        return now.stopped && keepsSign && keepsPain
    }

    /// Some answer is not in the file.
    var hasUnsaved: Bool { state.withLock { $0.unsaved } }

    /// The answers that count now and are not in the file.
    func unsavedAnswers(_ mode: StoreMode, clock: StrideClock) -> UnsavedAnswers {
        guard mode == .real, hasUnsaved else { return UnsavedAnswers() }
        let now = summary(mode, clock: clock)
        let stored = storedSummary(clock)
        // Also the same symptom with a later end: a fever answered again the next day.
        let isSameIllness =
            now.symptom == stored.symptom && now.phase == stored.phase && now.since == stored.since
            && now.restUntil == stored.restUntil && now.until == stored.until
        return UnsavedAnswers(
            illness: now.holdsIllness && !isSameIllness,
            pain: (now.pain != nil && now.pain != stored.pain)
                || (now.painPhase == .stopped && stored.painPhase != .stopped))
    }

    /// "Try again": saves the answers that could not be saved. Throws when that fails again; they count all the same.
    func saveAnswers(_ mode: StoreMode) throws {
        defer { announce() }
        try state.withLock { kept in
            guard mode == .real, kept.unsaved else { return }
            let answers = kept.real
            try replace(answers, mode, &kept)
        }
    }

    /// What the answers will mean once the app was closed.
    private func storedSummary(_ clock: StrideClock) -> CheckInSummary {
        engine.checkInSummary(state.withLock { _ in (try? readFiles()) ?? .unreadable }, today: clock.today)
    }
}
