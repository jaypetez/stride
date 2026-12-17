package org.stride.core.navigation

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/*
 * Route keys (the "api" half of each feature). Features navigate to each other
 * through these keys only; screens live in feature modules and are contributed
 * to the shell as Hilt-multibound [EntryProviderInstaller]s (ANDF-009).
 * Keys are @Serializable so back stacks survive process death.
 */

/** Top-level destinations shown in the navigation bar / rail. */
@Serializable
data object TodayRoute : NavKey

@Serializable
data object ActivitiesRoute : NavKey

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

@Serializable
data class CoachRoute(val activityId: Long? = null) : NavKey

@Serializable
data object LicencesRoute : NavKey

/** Runs → Races & records (RACE-016): races with confirm/reject, and personal records. */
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
 * Fitness → one Progress metric's page (NAV-020): [metricId] is the engine's metric id (`form`, `loadRatio`, …,
 * core:shared `MetricId.wire`), so the key stays a plain string across process death.
 */
@Serializable
data class MetricDetailRoute(val metricId: String) : NavKey
