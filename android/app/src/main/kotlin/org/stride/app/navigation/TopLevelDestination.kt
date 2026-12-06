package org.stride.app.navigation

import androidx.annotation.StringRes
import androidx.navigation3.runtime.NavKey
import org.stride.app.R
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.navigation.ActivitiesRoute
import org.stride.core.navigation.FitnessRoute
import org.stride.core.navigation.PlanRoute
import org.stride.core.navigation.SettingsRoute
import org.stride.core.navigation.TodayRoute

/**
 * The five destinations in the navigation bar (phones) or rail (tablets), with Phosphor
 * icons: the fill weight when selected, the regular weight otherwise.
 */
enum class TopLevelDestination(val key: NavKey, @StringRes val labelRes: Int, val selectedIcon: StrideIcon, val icon: StrideIcon) {
    Today(TodayRoute, R.string.nav_today, StrideIcon.SunFill, StrideIcon.Sun),
    Activities(ActivitiesRoute, R.string.nav_runs, StrideIcon.RunFill, StrideIcon.Run),
    Fitness(FitnessRoute, R.string.nav_fitness, StrideIcon.HeartbeatFill, StrideIcon.Heartbeat),
    Plan(PlanRoute, R.string.nav_plan, StrideIcon.CalendarFill, StrideIcon.Calendar),
    You(SettingsRoute, R.string.nav_you, StrideIcon.UserFill, StrideIcon.User)
    ;

    companion object {
        val keys: List<NavKey> = entries.map { it.key }

        fun of(key: NavKey): TopLevelDestination? = entries.firstOrNull { it.key == key }
    }
}
