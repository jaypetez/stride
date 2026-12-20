package org.stride.app.navigation

import androidx.navigation3.runtime.NavKey
import java.net.URI
import java.net.URISyntaxException
import org.stride.core.navigation.ActivityDetailRoute
import org.stride.core.navigation.CoachRoute
import org.stride.core.navigation.ConnectGarminRoute
import org.stride.core.navigation.LicencesRoute
import org.stride.core.navigation.MethodsRoute
import org.stride.core.navigation.MetricDetailRoute
import org.stride.core.navigation.ProfileEditRoute
import org.stride.core.navigation.ProgressView
import org.stride.core.shared.metrics.MetricId
import org.stride.feature.plan.MethodsAnchor

/**
 * `stride://` deep links (NAV-021, docs/design/progress.md §6): the same paths iOS opens (`ios/Stride/Navigation/DeepLink.swift`).
 *
 * | Link | Opens |
 * |---|---|
 * | `stride://today` | Today |
 * | `stride://coach`, `coach/<activityId>`, `coach/metric/<metricId>` | Today → Coach (about a run / a metric, NAV-022) |
 * | `stride://plan`, `plan/day/<yyyy-MM-dd>` | Plan (Android has no day page yet: the plan itself) |
 * | `stride://plan/methods`, `plan/methods/<anchor>` | Plan → Methods |
 * | `stride://progress`, `progress/overview` | Progress, Overview |
 * | `stride://progress/metric/<metricId>` | Progress → that metric's page |
 * | `stride://progress/runs`, `progress/runs/<activityId>` | Progress, Runs / → that run |
 * | `stride://progress/records` | Progress, Records |
 * | `stride://you` (or `settings`), `you/profile`, `you/licences`, `you/garmin` | You / Edit profile, Licences, Connect Garmin |
 * | `stride://you/methods`, `you/methods/<anchor>` | You → Methods |
 *
 * Old links keep working: `stride://runs` → Progress, Runs; `runs/<activityId>` → that run; `runs/races` → Records;
 * `stride://fitness` → Progress, Overview. Anything else (another scheme, an unknown host or path, a malformed id,
 * date, metric or anchor) opens Today.
 */
object DeepLink {
    const val SCHEME = "stride"

    fun target(link: String?): NavigationTarget {
        val uri = try {
            link?.let(::URI)
        } catch (_: URISyntaxException) {
            null
        }
        val host = uri?.host?.lowercase()
        if (uri == null || uri.scheme?.lowercase() != SCHEME || host.isNullOrEmpty()) return NavigationTarget.Home
        val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
        return target(host, segments) ?: NavigationTarget.Home
    }

    private fun target(host: String, segments: List<String>): NavigationTarget? = when (host) {
        "today" -> if (segments.isEmpty()) NavigationTarget(TopLevelDestination.Today) else null

        "coach" -> coach(segments)

        "plan" -> plan(segments)

        "progress" -> progress(segments)

        "you", "settings" -> you(segments)

        // Before NAV-021: the Runs and Fitness tabs.
        "runs" -> runs(segments)

        "fitness" -> if (segments.isEmpty()) progress(ProgressView.Overview) else null

        else -> null
    }

    private fun coach(segments: List<String>): NavigationTarget? {
        val route = when {
            segments.isEmpty() -> CoachRoute()

            segments.size == 1 -> activityId(segments[0])?.let { CoachRoute(it) }

            // The coach about one Progress metric, with that metric's engine facts (NAV-022).
            segments.size == 2 && segments[0] == "metric" -> MetricId.of(segments[1])?.let { CoachRoute(metricId = it.wire) }

            else -> null
        } ?: return null
        return NavigationTarget(TopLevelDestination.Today, path = listOf(route))
    }

    private fun plan(segments: List<String>): NavigationTarget? = when (segments.firstOrNull()) {
        null -> NavigationTarget(TopLevelDestination.Plan)
        "day" -> if (segments.size == 2 && isDayKey(segments[1])) NavigationTarget(TopLevelDestination.Plan) else null
        "methods" -> methods(segments.drop(1))?.let { NavigationTarget(TopLevelDestination.Plan, path = listOf(it)) }
        else -> null
    }

    private fun progress(segments: List<String>): NavigationTarget? = when (segments.firstOrNull()) {
        null, ProgressView.Overview.wire -> if (segments.size <= 1) progress(ProgressView.Overview) else null

        "metric" -> if (segments.size == 2) {
            MetricId.of(segments[1])?.let { progress(ProgressView.Overview, MetricDetailRoute(it.wire)) }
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
            "methods" -> methods(segments.drop(1))
            else -> null
        }
        return route?.let { NavigationTarget(TopLevelDestination.You, path = listOf(it)) }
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

    /** The shape of the engine's day key, `yyyy-MM-dd`; the plan asks the engine about the day itself. */
    internal fun isDayKey(text: String): Boolean = text.length == DAY_KEY_LENGTH &&
        text.withIndex().all { (i, c) -> if (i in DAY_KEY_DASHES) c == '-' else c in '0'..'9' }

    private const val DAY_KEY_LENGTH = 10
    private val DAY_KEY_DASHES = setOf(4, 7)
}
