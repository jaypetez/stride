import Foundation
import Observation
import StrideEngine
import Synchronization

/// Counts the changes to the kept answer. A view that reads ``revision`` runs again after each one, in every window.
@MainActor
@Observable
final class CheckInChanges {
    private(set) var revision = 0

    nonisolated init() {}

    fileprivate func add() {
        revision += 1
    }
}

/// The "How do you feel?" answer the runner gave last (#1134, #1135; Android `CheckInStore`): it belongs to the runner,
/// not to a plan, and holds until the engine says it is over, or for a cardiac answer until the runner confirms that a
/// clinician has cleared them. The kept text is the engine's: Swift stores it and never reads it (ADR 0012).
///
/// The real answer is a file next to the database: protected by iOS Data Protection and kept out of iCloud and device
/// backups (``StoreFiles``). It is never in the export, the widget, a notification or a log. The demo's answer is in
/// memory only. A file that cannot be read counts as a stop, never as "no answer".
final class CheckInStore: Sendable {
    /// The app's: Today and the plan write it; every surface that shows, sends or explains a session reads it. The
    /// unit-test host's is in memory.
    static let app = CheckInStore(
        directory: try? AppServices.isTestHost ? nil : StoreFiles.defaultDirectory())

    static let fileName = "check-in.json"
    /// Text the engine cannot read, so it counts as a stop.
    private static let unreadable = ""

    private struct Kept {
        var demo: String?
        /// The real answer without a file, or while the file could not be written.
        var real: String?
        /// ``real`` is newer than the file.
        var unsaved = false
        var last: Given?
        var writes = 0
    }

    /// The answer just given and what it replaced.
    private struct Given {
        let mode: StoreMode
        let before: String?
        let wrote: String
        let epochSec: Int64
    }

    /// Goes up after every write, whichever window made it: what a screen shows was built under the answer before it
    /// (`reloadsOnDataChange` listens).
    let changes = CheckInChanges()

    private let file: URL?
    private let engine: StrideEngine
    private let kept = Mutex(Kept())

    /// Without a `directory` the answer is in memory only (tests and previews).
    init(directory: URL? = nil, engine: StrideEngine = .shared) {
        file = directory?.appending(component: Self.fileName, directoryHint: .notDirectory)
        self.engine = engine
    }

    /// The kept text for the engine; nil without an answer.
    func text(_ mode: StoreMode) -> String? {
        kept.withLock { read(mode, $0) }
    }

    /// Goes up with every write, before ``changes`` announces it.
    var writes: Int {
        kept.withLock { $0.writes }
    }

    /// What the kept answer means on the clock's today.
    func state(_ mode: StoreMode, clock: StrideClock) -> CheckInState {
        kept.withLock { kept in
            let text = read(mode, kept)
            var state = engine.checkInState(text, today: clock.today)
            state.canTakeBack = takeBack(mode, text: text, clock: clock, kept) != nil
            return state
        }
    }

    /// Keeps `symptom` as the engine's rule allows: a milder answer changes nothing while a stricter hold is on. An
    /// answer that cannot be saved still holds until the app closes, and throws.
    func answer(_ symptom: CheckInSymptom, _ mode: StoreMode, clock: StrideClock) throws {
        defer { announce() }
        try kept.withLock { kept in
            let before = read(mode, kept)
            let next = try engine.checkInAnswered(before, symptom: symptom, today: clock.today)
            guard next != before || (mode == .real && kept.unsaved) else { return }
            if next != before {
                kept.last = next.map { Given(mode: mode, before: before, wrote: $0, epochSec: clock.epochSec) }
            }
            try write(next, mode, &kept)
        }
    }

    /// "I tapped this by mistake": puts back what the last answer replaced, while the engine still allows it.
    func takeBack(_ mode: StoreMode, clock: StrideClock) throws {
        defer { announce() }
        try kept.withLock { kept in
            guard let last = takeBack(mode, text: read(mode, kept), clock: clock, kept) else { return }
            try write(last.before, mode, &kept)
            kept.last = nil
        }
    }

    /// The runner confirms that a clinician has cleared them: the only end of a cardiac answer.
    func clinicianCleared(_ mode: StoreMode, clock: StrideClock) throws {
        try remove(mode, clock: clock) { $0.needsClearance }
    }

    /// Deletes an answer the runner may delete; a cardiac one stays.
    func delete(_ mode: StoreMode, clock: StrideClock) throws {
        try remove(mode, clock: clock) { $0.canDelete }
    }

    /// Forgets the demo's answer.
    func endDemo() {
        defer { announce() }
        kept.withLock { kept in
            kept.demo = nil
            if kept.last?.mode == .demo { kept.last = nil }
        }
    }

    /// Deletes every answer ("Delete all data").
    func removeAll() throws {
        defer { announce() }
        try kept.withLock { kept in
            if let file { try Self.removeFile(file) }
            kept = Kept()
        }
    }

    /// Also after a write that failed: a stop that could not be saved holds all the same.
    private func announce() {
        kept.withLock { $0.writes += 1 }
        Task { @MainActor [changes] in changes.add() }
    }

    private func remove(_ mode: StoreMode, clock: StrideClock, when allowed: (CheckInState) -> Bool) throws {
        defer { announce() }
        try kept.withLock { kept in
            guard allowed(engine.checkInState(read(mode, kept), today: clock.today)) else { return }
            try write(nil, mode, &kept)
            kept.last = nil
        }
    }

    private func takeBack(_ mode: StoreMode, text: String?, clock: StrideClock, _ kept: Kept) -> Given? {
        guard let last = kept.last, last.mode == mode, last.wrote == text,
            engine.canTakeBackCheckIn(answered: last.epochSec, now: clock.epochSec)
        else { return nil }
        return last
    }

    private func read(_ mode: StoreMode, _ kept: Kept) -> String? {
        if mode == .demo { return kept.demo }
        guard let file, !kept.unsaved else { return kept.real }
        do {
            return try String(contentsOf: file, encoding: .utf8)
        } catch let error as CocoaError where error.code == .fileReadNoSuchFile || error.code == .fileNoSuchFile {
            return nil
        } catch {
            return Self.unreadable
        }
    }

    private func write(_ text: String?, _ mode: StoreMode, _ kept: inout Kept) throws {
        if mode == .demo {
            kept.demo = text
            return
        }
        guard let file else {
            kept.real = text
            return
        }
        if let text {
            // In memory first: a stop holds even when it cannot be saved.
            kept.real = text
            kept.unsaved = true
            try StoreFiles.prepareDirectory(file.deletingLastPathComponent())
            try Data(text.utf8).write(
                to: file, options: [.atomic, .completeFileProtectionUntilFirstUserAuthentication])
            try StoreFiles.protect(file)
        } else {
            // The answer goes only once its file has.
            try Self.removeFile(file)
        }
        kept.real = nil
        kept.unsaved = false
    }

    private static func removeFile(_ file: URL) throws {
        guard FileManager.default.fileExists(atPath: file.path(percentEncoded: false)) else { return }
        try FileManager.default.removeItem(at: file)
    }
}

extension StrideClock {
    /// Now, in Unix seconds.
    var epochSec: Int64 { Int64(now.timeIntervalSince1970) }
}
