package org.stride.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.stride.core.common.StrideLog
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.model.CheckInSymptom
import org.stride.core.ui.checkin.CheckInState

/**
 * The check-in opened from outside the app (`stride://today/checkin`: a launcher shortcut or the morning report), over
 * whatever screen shows. The answer reaches Today and Plan as one given there does, through [PlanAdaptation].
 */
@HiltViewModel
class CheckInViewModel @Inject constructor(private val adaptation: PlanAdaptation) : ViewModel() {
    private val sheet = MutableStateFlow(CheckInState())
    val state: StateFlow<CheckInState> = sheet.asStateFlow()

    private val messageChannel = Channel<Int>(Channel.CONFLATED)

    /** One-off messages (string resources): the check-in needs a plan to act on. */
    val messages: Flow<Int> = messageChannel.receiveAsFlow()

    fun open() {
        viewModelScope.launch {
            if (adaptation.state.first() ==
                null
            ) {
                messageChannel.send(R.string.checkin_needs_plan)
            } else {
                sheet.value = CheckInState(open = true)
            }
        }
    }

    /** Closes the sheet and forgets the answer. */
    fun close() {
        sheet.value = CheckInState()
    }

    @Suppress("TooGenericExceptionCaught") // the sheet says it failed; cancellation is rethrown
    fun checkIn(symptom: CheckInSymptom) {
        if (sheet.value.running) return
        viewModelScope.launch {
            sheet.update { it.copy(running = true, selected = symptom) }
            val outcome = try {
                adaptation.checkIn(symptom)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                StrideLog.w("CheckInViewModel", "the check-in failed", e)
                null
            }
            sheet.update { it.copy(running = false, outcome = outcome, failed = outcome == null) }
        }
    }
}
