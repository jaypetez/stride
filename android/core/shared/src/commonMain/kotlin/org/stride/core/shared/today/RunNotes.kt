package org.stride.core.shared.today

import org.stride.core.model.RunFeel
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.util.DateKeys

/*
 * The note on how a run felt, screened as the check-in's note is (#1313). A warning sign in it stops training first, then the
 * app asks ([signQuestion]); only a clear "no" or a clinician's clearance ends the stop. Changing or removing the note does not.
 */

/** How many days back a run's note can stop training: what the question calls "the last few weeks". */
const val RUN_NOTE_DAYS = 28

/** What the note on a run asks for. */
enum class RunNoteScreen {
    /** No warning sign, or the same note as before. */
    CLEAR,

    /** A warning sign on a run of the last [RUN_NOTE_DAYS] days, or of a day still to come: [CheckInAnswers.stoppedByRun]. */
    STOPS,

    /** A warning sign on an older run: nothing stops, but the app says what to do now ([RunNoteNotice.OLDER]). */
    OLDER
}

/**
 * Screens the [note] typed for the run of [runDate] on [today] (YYYY-MM-DD), before it is kept. The note already [kept] was
 * screened when it was saved, so a new effort beside it asks nothing again; any change to it is screened as a whole.
 */
fun screenRunNote(note: String?, kept: String?, runDate: String, today: String): RunNoteScreen = when {
    note == null || redFlagIn(note) == null -> RunNoteScreen.CLEAR
    kept != null && RunFeel.of(0, effort = null, note, updatedAt = "")?.note == kept -> RunNoteScreen.CLEAR
    DateKeys.daysBetween(runDate, today) > RUN_NOTE_DAYS -> RunNoteScreen.OLDER
    else -> RunNoteScreen.STOPS
}

/** Shown under the emergency line when there is no question to ask, or once it was answered with "yes". */
enum class RunNoteNotice(val title: String, val text: String, val action: String) {
    /** [action] opens Today, which says what ends the stop. */
    STOPPED(
        title = "Training is stopped",
        text = "Your note mentions a warning sign. Today shows what ends the stop.",
        action = "Open Today"
    ),

    /** [action] opens the check-in. */
    OLDER(
        title = "Your note mentions a warning sign",
        text = "This run was more than four weeks ago, so your training does not change. If you have it now, or have had it in " +
            "the last few weeks, say so in the check-in.",
        action = "Open the check-in"
    )
}

/**
 * The pain answer that "severe pain" in the [note] on a run stands for; null without it. As in the check-in it stops training
 * until the runner checks in again, also after a "no" to the question about the other signs. Nothing else of the note is in it.
 */
fun severePainOnRun(note: String): PainReport? =
    severePainIn(note)?.let { PainReport(PainArea.OTHER, PainSeverity.SEVERE, changesStride = false, note = it) }
