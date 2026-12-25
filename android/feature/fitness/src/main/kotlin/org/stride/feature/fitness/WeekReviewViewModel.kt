package org.stride.feature.fitness

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.stride.core.common.Retryable
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.ProgressRepository
import org.stride.core.data.insights.dates
import org.stride.core.data.repository.RunReviewRepository
import org.stride.core.shared.review.WeekReviewModel

@Immutable
data class WeekReviewUiState(
    val isLoading: Boolean = true,
    val loadFailed: Boolean = false,
    /** The Monday of the week shown. */
    val monday: LocalDate? = null,
    val thisMonday: LocalDate? = null,
    val review: WeekReviewModel? = null,
    /** There is a week with training before this one. */
    val hasPrevious: Boolean = false
) {
    /** The week holding today is the last one; the next has not been run yet. */
    val hasNext: Boolean get() = monday != null && thisMonday != null && monday < thisMonday
}

/** The week review (RVP): one week of [RunReviewRepository.observeWeekReview], with the way to the weeks around it. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel(assistedFactory = WeekReviewViewModel.Factory::class)
class WeekReviewViewModel @AssistedInject constructor(
    @Assisted weekStart: String?,
    reviews: RunReviewRepository,
    progress: ProgressRepository,
    private val clock: StrideClock
) : ViewModel() {
    /** Null follows the week holding today, also past midnight on Sunday. */
    private val chosen = MutableStateFlow(weekStart?.let(::parseMonday))
    private val retryable = Retryable()

    val uiState: StateFlow<WeekReviewUiState> = retryable.flow(onError = { WeekReviewUiState(isLoading = false, loadFailed = true) }) {
        val thisMonday = clock.dates().map(::mondayOf).distinctUntilChanged()
        val week = combine(chosen, thisMonday) { picked, current -> (picked ?: current) to current }.distinctUntilChanged()
        week.flatMapLatest { (monday, current) ->
            combine(reviews.observeWeekReview(monday), progress.observeFirstWeek()) { review, first ->
                WeekReviewUiState(
                    isLoading = false,
                    monday = monday,
                    thisMonday = current,
                    review = review,
                    hasPrevious = first != null && first < monday
                )
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WeekReviewUiState())

    fun previousWeek() = move(-1)

    fun nextWeek() = move(1)

    private fun move(weeks: Long) {
        val current = mondayOf(clock.today())
        val next = (chosen.value ?: current).plusWeeks(weeks)
        chosen.value = next.takeIf { it < current }
    }

    fun retry() = retryable.retry()

    private fun parseMonday(iso: String): LocalDate? = try {
        mondayOf(LocalDate.parse(iso))
    } catch (_: DateTimeParseException) {
        null
    }

    @AssistedFactory
    interface Factory {
        fun create(weekStart: String?): WeekReviewViewModel
    }
}
