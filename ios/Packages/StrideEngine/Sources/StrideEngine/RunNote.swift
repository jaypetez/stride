internal import StrideEngineKt

// The note on how a run felt, screened as the pain check-in's note is (#1313): core:shared's `RunNotes`, whose words and
// rules Android uses too. A warning sign stops training first, then the app asks (``StrideEngine/signQuestion(_:note:)``).
// No error here quotes the note.

/// What the note on a run asks for.
public enum RunNoteScreen: String, Sendable {
    /// No warning sign, or the same note as before.
    case clear = "CLEAR"
    /// A warning sign on a recent run: keep ``StrideEngine/stoppedByRun(_:note:today:)`` before anything else.
    case stops = "STOPS"
    /// A warning sign on an older run: nothing stops, but the app says what to do now.
    case older = "OLDER"
}

/// Shown under the emergency line when there is no question to ask, or once it was answered with "yes".
public struct RunNoteNotice: Sendable, Equatable {
    public let title: String
    public let text: String
    /// The button: ``stopped`` opens Today, ``older`` the check-in.
    public let action: String

    public static let stopped = RunNoteNotice(RunNoteBridge.shared.stoppedNotice())
    public static let older = RunNoteNotice(RunNoteBridge.shared.olderNotice())

    init(_ k: StrideEngineKt.RunNoteNotice) {
        title = k.title
        text = k.text
        action = k.action
    }
}

extension StrideEngine {
    /// Screens the `note` typed for the run of `runDate` on `today`, before it is kept, next to the note kept `before`.
    public func screenRunNote(_ note: String?, before: String?, runDate: String, today: String) throws -> RunNoteScreen
    {
        let name = try Bridge.call {
            try RunNoteBridge.shared.screen(note: note, kept: before, runDate: runDate, today: today)
        }
        // A word this version does not know is never "nothing to see".
        return RunNoteScreen(rawValue: name) ?? .stops
    }

    /// What to store once the `note` on a run stopped training. ``signQuestion(_:note:)`` has the question about it.
    public func stoppedByRun(_ kept: KeptCheckIns, note: String, today: String) throws -> KeptCheckIns {
        KeptCheckIns(
            try Bridge.call { try RunNoteBridge.shared.stopped(kept: kept.kotlin, note: note, today: today) })
    }

    /// What to store once the runner says "yes" to that question: training is stopped, also when something ended the stop
    /// since, and no "no" can end it any more.
    public func confirmedOnRun(_ kept: KeptCheckIns, note: String, today: String) throws -> KeptCheckIns {
        KeptCheckIns(
            try Bridge.call { try RunNoteBridge.shared.confirmed(kept: kept.kotlin, note: note, today: today) })
    }

    /// What to store once the runner says "no" to that question. The same when no question is open any more. It counts
    /// only once it is saved: until then the stop and its question stay.
    public func deniedOnRun(_ kept: KeptCheckIns) throws -> KeptCheckIns {
        KeptCheckIns(try Bridge.call { try RunNoteBridge.shared.denied(kept: kept.kotlin) })
    }
}
