package org.stride.core.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.SignQuestion
import org.stride.core.database.DatabaseHolder
import org.stride.core.shared.today.RunNoteScreen
import org.stride.core.shared.today.screenRunNote

/** What came of saving how a run felt. */
class RunFeelSaved(
    /** What the note was found to be. */
    val screen: RunNoteScreen,
    /** To ask, with training stopped already; null when there is nothing to ask. */
    val question: SignQuestion?,
    /** False: the note, or the stop for it, could not be saved. The stop holds all the same until the app closes. */
    val saved: Boolean
)

/** Saves how a run felt, with its note screened as the check-in's note is (#1313). It logs nothing of the note. */
@Singleton
class RunFeelCheckIn @Inject constructor(
    private val feels: RunFeelRepository,
    private val adaptation: PlanAdaptation,
    private val holder: DatabaseHolder,
    private val clock: StrideClock,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) {
    /**
     * Saves how [activityId] felt. A warning sign in the note of a recent run stops training before the note is kept, and a note
     * whose stop could not be saved is not kept either, so saving it again screens it again. Once started it is finished, also
     * when the page is left. A run that is not in the open database is one of the other side, demo or real: nothing is saved.
     */
    suspend fun save(activityId: Long, effort: Int?, note: String?): RunFeelSaved = withContext(dispatcher + NonCancellable) {
        var screen = RunNoteScreen.CLEAR
        var question: SignQuestion? = null
        val saved = succeeds {
            val db = holder.db
            val run = checkNotNull(db.activityDao().get(activityId)) { "no such run" }
            screen = screenRunNote(note, db.runFeelDao().get(activityId)?.note, run.localDate, clock.today().toString())
            if (screen == RunNoteScreen.STOPS) question = adaptation.stopForRunNote(note.orEmpty())
            feels.save(activityId, effort, note)
        }
        RunFeelSaved(screen, question, saved)
    }

    /** "No, I have not had it": as [PlanAdaptation.denySign]; "severe pain" in the note still stops training. */
    suspend fun denySign(question: SignQuestion): Boolean = adaptation.denySign(question)

    /** Training is stopped at the moment. */
    suspend fun stopped(): Boolean = adaptation.holdToday().stopped

    @Suppress("TooGenericExceptionCaught") // the page says it was not saved; cancellation is rethrown
    private suspend fun succeeds(save: suspend () -> Unit): Boolean = try {
        save()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        // Only the type: a message could quote the note.
        StrideLog.w("RunFeel", "how a run felt was not saved: ${e::class.simpleName}")
        false
    }
}
