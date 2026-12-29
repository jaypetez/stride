package org.stride.core.data.repository

import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.common.StrideLog
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.SignQuestion
import org.stride.core.database.DatabaseHolder
import org.stride.core.database.entity.ActivityEntity
import org.stride.core.shared.today.RunNoteScreen
import org.stride.core.shared.today.screenRunNote

/** What came of saving how a run felt. */
class RunFeelSaved(
    /** What the note was found to be. */
    val screen: RunNoteScreen,
    /** To ask, with training stopped already; null when there is nothing to ask. */
    val question: SignQuestion?,
    /** False: the note, or the stop for it, could not be saved. The stop holds all the same until the app closes. */
    val saved: Boolean,
    /** A stop could not be saved and holds only until the app closes ([PlanAdaptation.stopUnsaved]). */
    val stopUnsaved: Boolean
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
    private val turns = Mutex()

    /**
     * Saves how [activityId] felt. A warning sign in the note of a recent run stops training before the note is kept, and a note
     * whose stop could not be saved is not kept either, so saving it again screens it again. Once started it is finished, also
     * when the page is left, and one at a time in the order of the calls. A run that is not in the open database is one of the
     * other side, demo or real: nothing is saved.
     */
    suspend fun save(activityId: Long, effort: Int?, note: String?): RunFeelSaved = withContext(NonCancellable) {
        // The turn is taken before the dispatcher changes, or two taps could change places.
        turns.withLock { withContext(dispatcher) { screened(activityId, effort, note) } }
    }

    private suspend fun screened(activityId: Long, effort: Int?, note: String?): RunFeelSaved {
        var run: ActivityEntity? = null
        var kept: String? = null
        val read = succeeds {
            run = holder.db.activityDao().get(activityId)
            kept = holder.db.runFeelDao().get(activityId)?.note
        }
        if (read && run == null) return RunFeelSaved(RunNoteScreen.CLEAR, question = null, saved = false, stopUnsaved = stopUnsaved())
        val today = clock.today().toString()
        // A run whose day cannot be read may be a recent one.
        val screen = screenRunNote(note, kept, run?.localDate ?: today, today)
        var question: SignQuestion? = null
        val saved = succeeds {
            if (screen == RunNoteScreen.STOPS) question = adaptation.stopForRunNote(note.orEmpty())
            check(read) { "the run could not be read" }
            feels.save(activityId, effort, note)
        }
        return RunFeelSaved(screen, question, saved, stopUnsaved())
    }

    /**
     * "No, I have not had it": as [PlanAdaptation.denySign]; "severe pain" in the note still stops training. Once started it is
     * finished, also when the page is left: the question cannot be asked again.
     */
    suspend fun denySign(question: SignQuestion): Boolean = withContext(NonCancellable) { adaptation.denySign(question) }

    /** "Yes": training is stopped, also when something ended the stop while the question was open. Finished as [denySign]. */
    suspend fun confirmSign(question: SignQuestion) = withContext(NonCancellable) { adaptation.confirmSign(question) }

    /** Training is stopped at the moment. */
    suspend fun stopped(): Boolean = adaptation.holdToday().stopped

    /** "Try again" for a stop that is not saved. True once it is on file; also when the page is left meanwhile. */
    suspend fun saveStop(): Boolean = withContext(NonCancellable) { succeeds { adaptation.saveAnswers() } } && !stopUnsaved()

    /** [PlanAdaptation.stopUnsaved]. False when that cannot be told: the stop itself holds. */
    suspend fun stopUnsaved(): Boolean {
        var unsaved = false
        succeeds { unsaved = adaptation.stopUnsaved() }
        return unsaved
    }

    @Suppress("TooGenericExceptionCaught") // the page says it was not saved; cancellation is rethrown
    private suspend fun succeeds(save: suspend () -> Unit): Boolean = try {
        save()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        // Only the type: a message could quote the note.
        StrideLog.w("RunFeel", "how a run felt was not saved or checked: ${e::class.simpleName}")
        false
    }
}
