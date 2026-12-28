package org.stride.engine

import org.stride.core.science.pacing.GPX_MAX_CHARS
import org.stride.core.shared.race.CourseFile
import org.stride.core.shared.race.PacingPage
import org.stride.core.shared.race.RaceClocks
import org.stride.core.shared.race.RaceCourses
import org.stride.core.shared.race.RaceEdits
import org.stride.core.shared.race.RacePlanInputs
import org.stride.core.shared.race.RaceState
import org.stride.core.shared.race.steppedBy
import org.stride.core.shared.today.DayReader

/**
 * Race pacing for the iOS app (IOS-140): core:shared's [DayReader.pacingPage] and what the page changes, under the rules of
 * [RaceHubBridge]. Nothing here fails.
 */
object RacePacingBridge {
    /** The [PacingPage] with the [org.stride.core.shared.race.RaceEntries] in [entriesJson]. */
    fun pageJson(day: DayReader, entriesJson: String): String = wireJson.encodeToString(
        PacingPage.serializer(),
        RaceHubBridge.with(entriesJson, day::pacingPage) { PacingPage(RaceState.of(it)) }
    )

    /** The [RacePlanInputs] of [inputsJson] with the target [minutes] later or earlier than the time [shownSec] on screen. */
    @Throws(Throwable::class)
    fun steppedJson(inputsJson: String, minutes: Int, shownSec: Double?): String {
        val inputs = wireJson.decodeFromString(RacePlanInputs.serializer(), inputsJson)
        return wireJson.encodeToString(RacePlanInputs.serializer(), inputs.steppedBy(minutes, shownSec))
    }

    /** The item of the race-week list that is ticked with the splits. */
    fun pacePlanItem(): String = RaceEdits.PACE_PLAN_ITEM

    /** More bytes than this are never a course: an app stops reading there. */
    fun maxCourseBytes(): Int = GPX_MAX_CHARS

    /** The [CourseFile] in the text of a GPX file, for the race of [distanceM]. [gpx] is null for a file that is too large. */
    fun courseJson(gpx: String?, distanceM: Double, imperial: Boolean): String {
        val file = runCatching {
            if (gpx == null) CourseFile(problem = RaceCourses.TOO_LARGE) else RaceCourses.read(gpx, distanceM, imperial)
        }.getOrElse { CourseFile(problem = RaceCourses.UNREADABLE) }
        return wireJson.encodeToString(CourseFile.serializer(), file)
    }

    /** "45 min" or "2 h 10 min" into the race. */
    fun raceMinute(minute: Int): String = RaceClocks.atText(minute)
}
