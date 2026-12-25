package org.stride.core.data.plan

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onSubscription
import org.stride.core.common.StrideClock
import org.stride.core.data.insights.dates
import org.stride.core.database.DatabaseHolder
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind

/**
 * [PlanAdaptation.illnessToday] kept up to date: read again after every check-in, at midnight and when demo mode is
 * switched. A cardiac answer stops every target that is built on it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun PlanAdaptation.observeIllness(holder: DatabaseHolder, clock: StrideClock): Flow<IllnessKind> =
    // The value itself is read below; the first one only starts the flow, once no answer can be missed.
    combine(answered.onSubscription { emit(CheckInSymptom.NONE) }, holder.current, clock.dates()) { _, _, _ -> }
        .mapLatest { illnessToday() }
        .distinctUntilChanged()
