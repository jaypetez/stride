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
data class CoachRoute(
    val activityId: Long? = null,
    val metricId: String? = null,
    val sessionDate: String? = null,
    /** Opened from the Plan tab: about the plan's current week. */
    val plan: Boolean = false
) : NavKey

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

/** You → Profile and zones (MVP-021, RVP-044). */
@Serializable
data object ProfileEditRoute : NavKey

/** You → Goal race (RVP-044): the one place to set the race that is not in a plan yet. */
@Serializable
data object GoalRoute : NavKey

/** You → Units and appearance (RVP-044). */
@Serializable
data object AppearanceRoute : NavKey

/** You → Notifications (RVP-044). */
@Serializable
data object NotificationsRoute : NavKey

/** You → Connections (RVP-044): Garmin, Health Connect, how far back to sync, and the demo. */
@Serializable
data object ConnectionsRoute : NavKey

/** Connect Health Connect (RVP-045): what is allowed and the last read; also opened from onboarding. */
@Serializable
data object ConnectHealthRoute : NavKey

/** You → Data and privacy (RVP-044): what is stored, export and "Delete all data". */
@Serializable
data object DataPrivacyRoute : NavKey

/** You → About and licences (RVP-044). */
@Serializable
data object AboutRoute : NavKey

/**
 * Progress → one metric's page (NAV-020): [metricId] is the engine's metric id (`form`, `loadRatio`, …,
 * core:shared `MetricId.wire`), so the key stays a plain string across process death.
 */
@Serializable
data class MetricDetailRoute(val metricId: String) : NavKey {
    companion object {
        /** Two pages that are not metrics of the shared catalogue: running load beside total load, and long-run durability. */
        const val RUNNING_LOAD = "runningLoad"
        const val DURABILITY = "durability"

        /** Every id the page opens besides the engine's metric ids. */
        val EXTRA_PAGES: Set<String> = setOf(RUNNING_LOAD, DURABILITY)
    }
}

/** One planned session's page (RVP): [date] is ISO `yyyy-MM-dd`, [index] its position in that day. */
@Serializable
data class SessionRoute(val date: String, val index: Int = 0) : NavKey

/** The weekly review page (RVP); [weekStart] is the ISO Monday, null for the week holding today. */
@Serializable
data class WeekRoute(val weekStart: String? = null) : NavKey

/** The goal race page (RVP): countdown, goal rating, prediction band, long-run readiness, taper. */
@Serializable
data object RaceRoute : NavKey

/** Race week and race-day mode (RVP): checklist, form, pacing and fuel. */
@Serializable
data object RaceDayRoute : NavKey

/** Race-day pacing (RVP): target, course file, weather, splits and a pace band to share. */
@Serializable
data object RacePacingRoute : NavKey

/** Edit the saved plan (RVP): move sessions, block days, change race date, goal or run days. */
@Serializable
data object PlanEditRoute : NavKey

/** Fuelling and gut-training practice (RVP). */
@Serializable
data object FuelRoute : NavKey

/** Strength and mobility (RVP); [sessionId] opens one session, null the overview. */
@Serializable
data class StrengthRoute(val sessionId: String? = null) : NavKey

/** How today's readiness is made (RVP): each signal against its own normal band. */
@Serializable
data object ReadinessRoute : NavKey

/** You → Shoes: the runner's pairs and how far each has gone (RVP-082). */
@Serializable
data object ShoesRoute : NavKey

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

/**
 * Pane roles for the Progress list-detail layout (NAV-023, docs/design/progress.md): an entry's metadata says
 * whether it is the hub ([list]) or a metric page ([detail]). On an expanded window the shell shows the hub and
 * the open metric side by side; elsewhere the metadata is ignored and the page opens full screen.
 */
object ProgressPane {
    const val KEY = "stride.progressPane"
    private const val LIST = "list"
    private const val DETAIL = "detail"

    /** Metadata of the Progress hub's entry. */
    fun list(): Map<String, Any> = mapOf(KEY to LIST)

    /** Metadata of a metric page's entry. */
    fun detail(): Map<String, Any> = mapOf(KEY to DETAIL)

    fun isList(metadata: Map<String, Any>): Boolean = metadata[KEY] == LIST

    fun isDetail(metadata: Map<String, Any>): Boolean = metadata[KEY] == DETAIL
}
