package org.stride.core.data.strava

import javax.inject.Inject
import org.stride.core.database.DatabaseHolder
import org.stride.core.model.DataSource
import org.stride.core.shared.coach.CoachSources
import org.stride.core.shared.coach.CoachWithheld

/**
 * Whether the coach may read the training history (INTEG-016): core:shared's [CoachSources] rule over what Room holds
 * from Strava. Demo data never comes from Strava.
 */
class StravaCoachGate @Inject constructor(private val holder: DatabaseHolder) {
    suspend fun historyWithheld(): CoachWithheld? {
        val db = holder.db
        return CoachSources.historyWithheld(
            hasStravaActivities = db.stravaDao().hasActivities(),
            hasSweptStravaLoads = db.stravaDao().hasSweptLoads()
        )
    }
}
