package org.stride.core.shared.coach

import org.stride.core.model.Activity
import org.stride.core.model.DataSource

/** Why the coach was given no facts for a subject. */
enum class CoachWithheld {
    /** The run came from Strava. */
    STRAVA_RUN,

    /** The training history holds Strava data: its numbers are computed partly from it. */
    STRAVA_HISTORY
}

/**
 * Which data may reach the coach (INTEG-016). Strava's API Policy §5.3 bars using Strava data "in connection with"
 * an AI application, "ingestion into a context window" included (GOAL.md §4, ADR 0006: the `STRAVA_AI=off` rule):
 * - a run from Strava never becomes the coach's activity facts;
 * - the fitness trend, plan and metric facts are computed over the whole history, so while it holds Strava data (raw
 *   runs from the last 7 days, or the daily loads swept from older ones) the coach gets none of them. Disconnecting
 *   Strava deletes that data and gives the coach back. A Strava run that duplicates a Garmin, Health Connect or FIT
 *   one is never stored, so it never counts.
 *
 * Android's coach and the iOS facade both ask here, so the rule is the same in both apps. Pure.
 */
object CoachSources {
    /** Null when [activity] may be sent to the coach, else why not. */
    fun activityWithheld(activity: Activity): CoachWithheld? =
        if (activity.source == DataSource.STRAVA) CoachWithheld.STRAVA_RUN else null

    /**
     * Null when the history-wide facts may be sent, else why not. [hasStravaActivities]: any stored activity is from
     * Strava; [hasSweptStravaLoads]: any daily load swept from Strava runs is kept.
     */
    fun historyWithheld(hasStravaActivities: Boolean, hasSweptStravaLoads: Boolean): CoachWithheld? =
        if (hasStravaActivities || hasSweptStravaLoads) CoachWithheld.STRAVA_HISTORY else null
}
