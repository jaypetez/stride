package org.stride.engine

import org.stride.core.shared.today.RunNoteNotice
import org.stride.core.shared.today.screenRunNote

/**
 * The note on how a run felt, screened as the pain check-in's note is (#1313), for the iOS app, under the rules of
 * [CheckInAnswersBridge]. The stop is kept before the question ([PainCheckInBridge.question]) is asked, so no answer leaves it.
 * Nothing here logs, sends or quotes the note (ADR 0011).
 */
object RunNoteBridge {
    /** What the [note] typed for the run of [runDate] asks for on [today], next to the note [kept] so far, as a `RunNoteScreen` name. */
    @Throws(Throwable::class)
    fun screen(note: String?, kept: String?, runDate: String, today: String): String =
        quietly { screenRunNote(note, kept, runDate, today).name }

    /** What is kept once the [note] on a run stopped training. */
    @Throws(Throwable::class)
    fun stopped(kept: EngineKeptCheckIns, note: String, today: String): EngineKeptCheckIns =
        with(CheckInAnswersBridge) { quietly { write(read(kept).stoppedByRun(note, today)) } }

    /** What to keep after the "yes" to the question about that note. */
    @Throws(Throwable::class)
    fun confirmed(kept: EngineKeptCheckIns, note: String, today: String): EngineKeptCheckIns =
        with(CheckInAnswersBridge) { quietly { write(read(kept).confirmedOnRun(note, today)) } }

    /** What to keep after the "no" to the question about that note. The same, stop and all, when no question is open any more. */
    @Throws(Throwable::class)
    fun denied(kept: EngineKeptCheckIns): EngineKeptCheckIns =
        with(CheckInAnswersBridge) { quietly { write(read(kept).deniedOnRun()) } }

    fun stoppedNotice(): RunNoteNotice = RunNoteNotice.STOPPED

    fun olderNotice(): RunNoteNotice = RunNoteNotice.OLDER
}
