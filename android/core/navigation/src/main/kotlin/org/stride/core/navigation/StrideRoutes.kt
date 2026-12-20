package org.stride.core.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/*
 * Route keys (the "api" half of each feature). Features navigate to each other
 * through these keys only; screens live in feature modules and are contributed
 * to the shell as Hilt-multibound [EntryProviderInstaller]s (ANDF-009).
 * Keys are @Serializable so back stacks survive process death.
 */

/**
 * Top-level destinations shown in the navigation bar / rail: Today, Plan, Progress, You (NAV-021). Progress has three
 * views, each a root key of the Progress tab's stack: [FitnessRoute] (Overview), [ActivitiesRoute] (Runs) and
 * [RacesRoute] (Records); see [ProgressView]. The keys keep their old names so saved back stacks still decode.
 */
@Serializable
data object TodayRoute : NavKey

/** Progress → Runs: every synced run, newest first. */
@Serializable
data object ActivitiesRoute : NavKey

/** Progress → Overview: the hub of metric tiles (NAV-020). */
@Serializable
data object FitnessRoute : NavKey

@Serializable
data object PlanRoute : NavKey

@Serializable
data object SettingsRoute : NavKey

/** Detail and flow destinations. */
@Serializable
data class ActivityDetailRoute(val activityId: Long) : NavKey

/** Run detail → the full-screen route map with km markers and pace colours (MAP-012). */
@Serializable
data class ActivityRouteMapRoute(val activityId: Long) : NavKey

@Serializable
data object ConnectGarminRoute : NavKey

@Serializable
data object OnboardingRoute : NavKey

/**
 * The coach (MVP-019): about [activityId] when opened from a run, about the Progress metric [metricId] (the engine's
 * metric id, as in [MetricDetailRoute]) when opened from a metric page (NAV-022), else about the fitness trend.
 */
@Serializable
data class CoachRoute(val activityId: Long? = null, val metricId: String? = null) : NavKey

@Serializable
data object LicencesRoute : NavKey

/** Progress → Records (RACE-016, NAV-021): races with confirm/reject, and personal records. */
@Serializable
data object RacesRoute : NavKey

/**
 * Plan → "Why this pace?" (PLAN-066): the bundled methods page (docs/science/daniels.md) opened at [anchor], one of
 * the web's anchor ids (`paces`, `vdot`, `caps`, `season`).
 */
@Serializable
data class MethodsRoute(val anchor: String? = null) : NavKey

/** Settings → Edit profile (MVP-021). */
@Serializable
data object ProfileEditRoute : NavKey

/**
 * Progress → one metric's page (NAV-020): [metricId] is the engine's metric id (`form`, `loadRatio`, …,
 * core:shared `MetricId.wire`), so the key stays a plain string across process death.
 */
@Serializable
data class MetricDetailRoute(val metricId: String) : NavKey

/**
 * The views of the Progress tab (NAV-021, docs/design/progress.md §4): the segmented switch at the top of the tab picks
 * one, and the chosen view is the root of the Progress tab's back stack, so it is saved and restored with the stack.
 * [wire] is the view's path segment in `stride://progress/<wire>` and its test tag `progress.segment.<wire>`.
 */
enum class ProgressView(val wire: String, val route: NavKey) {
    Overview("overview", FitnessRoute),
    Runs("runs", ActivitiesRoute),
    Records("records", RacesRoute)
    ;

    companion object {
        /** The view whose root is [key], or null when [key] is not a Progress view root. */
        fun of(key: NavKey): ProgressView? = entries.firstOrNull { it.route == key }
    }
}
