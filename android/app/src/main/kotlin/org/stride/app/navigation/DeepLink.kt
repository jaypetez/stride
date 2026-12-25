package org.stride.app.navigation

import androidx.navigation3.runtime.NavKey
import java.net.URI
import java.net.URISyntaxException
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeParseException
import java.time.temporal.TemporalAdjusters
import org.stride.core.navigation.AboutRoute
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.AppearanceRoute
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.ConnectGarminRoute
import org.stride.core.navigation.ConnectHealthRoute
import org.stride.core.navigation.ConnectionsRoute
import org.stride.core.navigation.DataPrivacyRoute
import org.stride.core.navigation.FuelRoute
import org.stride.core.navigation.GoalRoute
import org.stride.core.navigation.LicencesRoute
import org.stride.core.navigation.MethodsRoute
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.navigation.NotificationsRoute
import org.stride.core.navigation.PlanEditRoute
import org.stride.core.navigation.ProfileEditRoute
import org.stride.core.navigation.ProgressView
import org.stride.core.navigation.RaceDayRoute
import org.stride.core.navigation.RaceRoute
import org.stride.core.navigation.ReadinessRoute
import org.stride.core.navigation.SessionRoute
import org.stride.core.navigation.StrengthRoute
import org.stride.core.navigation.WeekRoute
import org.stride.core.shared.metrics.MetricId
import org.stride.feature.plan.MethodsAnchor

/**
 * `stride://` deep links (NAV-021, docs/design/progress.md §6): the paths iOS opens (`ios/Stride/Navigation/DeepLink.swift`)
 * and, from the Android revamp (RVP), the session, week, race and other new pages, which iOS does not have yet.
 *
 * | Link | Opens |
 * |---|---|
 * | `stride://today` | Today |
 * | `stride://coach`, `coach/<activityId>`, `coach/metric/<metricId>` | Today → Coach (about a run / a metric, NAV-022) |
 * | `stride://today/readiness` | Today → Readiness |
 * | `stride://today/checkin` | Today with the check-in open |
 * | `stride://coach/session/<yyyy-MM-dd>` | Today → Coach about that day's session |
 * | `stride://plan` | Plan |
 * | `stride://plan/day/<yyyy-MM-dd>`, `plan/day/<yyyy-MM-dd>/<index>`, `plan/day/today` | Plan → that day's session |
 * | `stride://plan/week`, `plan/week/<yyyy-MM-dd>` | Plan → the week holding today / that day |
 * | `stride://plan/edit`, `plan/fuel`, `plan/strength`, `plan/strength/<sessionId>` | Plan → that page |
 * | `stride://plan/race`, `plan/race/day` (or `stride://race`, `race/day`) | Plan → Race / → Race → Race day |
 * | `stride://plan/methods`, `plan/methods/<anchor>` | Plan → Methods |
 * | `stride://progress`, `progress/overview` | Progress, Overview |
 * | `stride://progress/metric/<metricId>` | Progress → that metric's page |
 * | `stride://progress/runs`, `progress/runs/<activityId>` | Progress, Runs / → that run |
 * | `stride://progress/records` | Progress, Records |
 * | `stride://you` (or `settings`), `you/profile`, `you/licences`, `you/garmin` | You / Edit profile, Licences, Connect Garmin |
 * | `stride://you/goal`, `you/appearance`, `you/notifications`, `you/data`, `you/about` | You → that page |
 * | `stride://you/connections`, `you/health` | You → Connections / → Connections → Health Connect |
 * | `stride://you/methods`, `you/methods/<anchor>` | You → Methods |
 *
 * Old links keep working: `stride://runs` → Progress, Runs; `runs/<activityId>` → that run; `runs/races` → Records;
 * `stride://fitness` → Progress, Overview. Anything else (another scheme, an unknown host or path, a malformed id,
 * date, metric or anchor) opens Today.
 */
object DeepLink {
    const val SCHEME = "stride"

    /** Where [link] goes; [today] is the day `plan/day/today` means. */
    fun target(link: String?, today: LocalDate = LocalDate.now()): NavigationTarget {
        val uri = try {
            link?.let(::URI)
        } catch (_: URISyntaxException) {
            null
        }
        val host = uri?.host?.lowercase()
        if (uri == null || uri.scheme?.lowercase() != SCHEME || host.isNullOrEmpty()) return NavigationTarget.Home
        val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
        return target(host, segments, today) ?: NavigationTarget.Home
    }

    private fun target(host: String, segments: List<String>, today: LocalDate): NavigationTarget? = when (host) {
        "today" -> today(segments)

        "coach" -> coach(segments)

        "plan" -> plan(segments, today)

        "race" -> race(segments)

        "progress" -> progress(segments)

        "you", "settings" -> you(segments)

        // Before NAV-021: the Runs and Fitness tabs.
        "runs" -> runs(segments)

        "fitness" -> if (segments.isEmpty()) progress(ProgressView.Overview) else null

        else -> null
    }

    private fun today(segments: List<String>): NavigationTarget? = when {
        segments.isEmpty() -> NavigationTarget(TopLevelDestination.Today)
        segments == listOf("readiness") -> NavigationTarget(TopLevelDestination.Today, path = listOf(ReadinessRoute))
        segments == listOf("checkin") -> NavigationTarget(TopLevelDestination.Today, checkIn = true)
        else -> null
    }

    private fun coach(segments: List<String>): NavigationTarget? {
        val route = when {
            segments.isEmpty() -> CoachRoute()

            segments.size == 1 -> activityId(segments[0])?.let { CoachRoute(it) }

            // The coach about one Progress metric, with that metric's engine facts (NAV-022).
            segments.size == 2 && segments[0] == "metric" -> MetricId.of(segments[1])?.let { CoachRoute(metricId = it.wire) }

            segments.size == 2 && segments[0] == "session" -> date(segments[1])?.let { CoachRoute(sessionDate = it.toString()) }

            else -> null
        } ?: return null
        return NavigationTarget(TopLevelDestination.Today, path = listOf(route))
    }

    private fun plan(segments: List<String>, today: LocalDate): NavigationTarget? {
        val rest = segments.drop(1)
        val page: NavKey? = when (segments.firstOrNull()) {
            null -> return NavigationTarget(TopLevelDestination.Plan)
            "race" -> return race(rest)
            "day" -> session(rest, today)
            "week" -> week(rest)
            "edit" -> PlanEditRoute.takeIf { rest.isEmpty() }
            "fuel" -> FuelRoute.takeIf { rest.isEmpty() }
            "strength" -> strength(rest)
            "methods" -> methods(rest)
            else -> null
        }
        return page?.let { NavigationTarget(TopLevelDestination.Plan, path = listOf(it)) }
    }

    /** `day/<date>[/<index>]`: one planned session; `today` is today's. */
    private fun session(segments: List<String>, today: LocalDate): SessionRoute? {
        if (segments.size !in 1..2) return null
        val day = if (segments[0] == "today") today else date(segments[0])
        val index = if (segments.size == 1) 0 else sessionIndex(segments[1])
        return if (day == null || index == null) null else SessionRoute(day.toString(), index)
    }

    /** `week[/<date>]`: the week holding today, or the one holding that date (its Monday, as [WeekRoute] wants). */
    private fun week(segments: List<String>): WeekRoute? = when (segments.size) {
        0 -> WeekRoute()
        1 -> date(segments[0])?.let { WeekRoute(it.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).toString()) }
        else -> null
    }

    private fun strength(segments: List<String>): StrengthRoute? = when (segments.size) {
        0 -> StrengthRoute()
        1 -> segments[0].takeIf(STRENGTH_ID::matches)?.let { StrengthRoute(it) }
        else -> null
    }

    /** `race`, and race day on top of it, so back returns to the race. */
    private fun race(segments: List<String>): NavigationTarget? = when {
        segments.isEmpty() -> NavigationTarget(TopLevelDestination.Plan, path = listOf(RaceRoute))
        segments == listOf("day") -> NavigationTarget(TopLevelDestination.Plan, path = listOf(RaceRoute, RaceDayRoute))
        else -> null
    }

    private fun progress(segments: List<String>): NavigationTarget? = when (segments.firstOrNull()) {
        null, ProgressView.Overview.wire -> if (segments.size <= 1) progress(ProgressView.Overview) else null

        "metric" -> if (segments.size == 2) {
            (MetricId.of(segments[1])?.wire ?: segments[1].takeIf { it in MetricDetailRoute.EXTRA_PAGES })
                ?.let { progress(ProgressView.Overview, MetricDetailRoute(it)) }
        } else {
            null
        }

        ProgressView.Runs.wire -> runs(segments.drop(1))

        ProgressView.Records.wire -> if (segments.size == 1) progress(ProgressView.Records) else null

        else -> null
    }

    /** `progress/runs[/<id>]`, and the old `runs[/<id>|/races]`. */
    private fun runs(segments: List<String>): NavigationTarget? = when {
        segments.isEmpty() -> progress(ProgressView.Runs)
        segments.size != 1 -> null
        segments[0] == "races" -> progress(ProgressView.Records)
        else -> activityId(segments[0])?.let { progress(ProgressView.Runs, ActivityDetailRoute(it)) }
    }

    private fun you(segments: List<String>): NavigationTarget? {
        val route: NavKey? = when (segments.firstOrNull()) {
            null -> return NavigationTarget(TopLevelDestination.You)

            "profile" -> ProfileEditRoute.takeIf { segments.size == 1 }

            "licences" -> LicencesRoute.takeIf { segments.size == 1 }

            "garmin" -> ConnectGarminRoute.takeIf { segments.size == 1 }

            "health" -> return NavigationTarget(TopLevelDestination.You, path = listOf(ConnectionsRoute, ConnectHealthRoute))
                .takeIf { segments.size == 1 }

            "methods" -> methods(segments.drop(1))

            else -> youPage(segments[0]).takeIf { segments.size == 1 }
        }
        return route?.let { NavigationTarget(TopLevelDestination.You, path = listOf(it)) }
    }

    /** The sub-pages of You (RVP-044). */
    private fun youPage(name: String): NavKey? = when (name) {
        "goal" -> GoalRoute
        "appearance" -> AppearanceRoute
        "notifications" -> NotificationsRoute
        "connections" -> ConnectionsRoute
        "data" -> DataPrivacyRoute
        "about" -> AboutRoute
        else -> null
    }

    /** `methods` with no anchor, or one of the anchors the app links to. */
    private fun methods(anchor: List<String>): MethodsRoute? = when (anchor.size) {
        0 -> MethodsRoute()
        1 -> MethodsAnchor.of(anchor[0])?.let { MethodsRoute(it.id) }
        else -> null
    }

    private fun progress(view: ProgressView, vararg path: NavKey) =
        NavigationTarget(TopLevelDestination.Progress, path = path.toList(), progressView = view)

    /** A positive activity id made of digits only. */
    private fun activityId(text: String): Long? =
        text.takeIf { t -> t.isNotEmpty() && t.all { it in '0'..'9' } }?.toLongOrNull()?.takeIf { it > 0 }

    /** A session's position in its day: one or two digits. */
    private fun sessionIndex(text: String): Int? = text.takeIf { t -> t.length in 1..2 && t.all { it in '0'..'9' } }?.toInt()

    /** A day key that is a real date, else null (`2026-02-30` is malformed). */
    private fun date(text: String): LocalDate? = text.takeIf(::isDayKey)?.let { key ->
        try {
            LocalDate.parse(key)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    /** The shape of the engine's day key, `yyyy-MM-dd`. */
    internal fun isDayKey(text: String): Boolean = text.length == DAY_KEY_LENGTH &&
        text.withIndex().all { (i, c) -> if (i in DAY_KEY_DASHES) c == '-' else c in '0'..'9' }

    private const val DAY_KEY_LENGTH = 10
    private val STRENGTH_ID = Regex("[A-Za-z0-9._-]{1,64}")
    private val DAY_KEY_DASHES = setOf(4, 7)
}
