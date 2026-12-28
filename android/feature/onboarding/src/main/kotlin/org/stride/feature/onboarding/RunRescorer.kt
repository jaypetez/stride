package org.stride.feature.onboarding

import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.stride.core.common.ApplicationScope
import org.stride.core.data.metrics.MetricsRecomputer
import org.stride.core.model.AthleteProfile

/**
 * Runs stored before a profile was saved (the demo, or an import that began before the last change) have zones and
 * loads from other heart rates. This scores them again, in the app scope so the end of onboarding doesn't cancel it.
 */
class RunRescorer @Inject constructor(
    private val recomputer: MetricsRecomputer,
    @ApplicationScope private val appScope: CoroutineScope
) {
    fun profileSaved(before: AthleteProfile, after: AthleteProfile) {
        if (before != after) appScope.launch { recomputer.recompute(changedActivityIds = null, fromDate = null) }
    }
}
