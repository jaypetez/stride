package org.stride.core.data.insights

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import org.stride.core.shared.metrics.MetricId
import org.stride.core.shared.metrics.MetricRange

/** The range a metric page opens on (docs/design/progress.md §3). */
val DEFAULT_METRIC_RANGE = MetricRange.THREE_MONTHS

/**
 * Each metric page's chosen range, kept for the app session (not stored), so reopening a page keeps it. The coach
 * reads it too (NAV-022), so "Ask the coach about this" summarises the series the page shows.
 */
@Singleton
class MetricRangeStore @Inject constructor() {
    private val ranges = MutableStateFlow<Map<MetricId, MetricRange>>(emptyMap())

    fun range(id: MetricId): Flow<MetricRange> = ranges.map { it[id] ?: DEFAULT_METRIC_RANGE }.distinctUntilChanged()

    /** The chosen range of [id] now. */
    fun current(id: MetricId): MetricRange = ranges.value[id] ?: DEFAULT_METRIC_RANGE

    fun select(id: MetricId, range: MetricRange) = ranges.update { it + (id to range) }
}
