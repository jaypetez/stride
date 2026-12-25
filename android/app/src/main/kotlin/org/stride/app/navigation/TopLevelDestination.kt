package org.stride.app.navigation

import androidx.annotation.StringRes
import androidx.navigation3.runtime.NavKey
import org.stride.app.R
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.navigation.FitnessRoute
import org.stride.core.navigation.PlanRoute
import org.stride.core.navigation.ProgressView
import org.stride.core.navigation.SettingsRoute
import org.stride.core.navigation.TodayRoute
import org.stride.core.ui.TestTags

/**
 * The four destinations in the navigation bar (phones) or rail (tablets), Today, Plan, Progress, You (NAV-021,
 * docs/design/progress.md §5), with Phosphor icons: the fill weight when selected, the regular weight otherwise.
 * [key] is the root of the tab's back stack; Progress starts on its Overview and can have any [ProgressView] as root.
 */
enum class TopLevelDestination(
    val key: NavKey,
    @StringRes val labelRes: Int,
    val selectedIcon: StrideIcon,
    val icon: StrideIcon,
    /** The tab's test tag (and Maestro id). */
    val tag: String
) {
    Today(TodayRoute, R.string.nav_today, StrideIcon.SunFill, StrideIcon.Sun, TestTags.NAV_TODAY),
    Plan(PlanRoute, R.string.nav_plan, StrideIcon.CalendarFill, StrideIcon.Calendar, TestTags.NAV_PLAN),
    Progress(FitnessRoute, R.string.nav_progress, StrideIcon.HeartbeatFill, StrideIcon.Heartbeat, TestTags.NAV_PROGRESS),
    You(SettingsRoute, R.string.nav_you, StrideIcon.UserFill, StrideIcon.User, TestTags.NAV_YOU)
    ;

    /** Whether [key] is a root of this tab's stack: its own key or, for Progress, any view's root. */
    fun isRoot(key: NavKey): Boolean = key == this.key || (this == Progress && ProgressView.of(key) != null)

    companion object {
        /** The tab [key] is a root of, or null for a pushed page. */
        fun of(key: NavKey): TopLevelDestination? = entries.firstOrNull { it.isRoot(key) }
    }
}

/**
 * Where to go: a tab, for Progress the view to show, and the pages pushed on the tab's stack (a deep link, a restored
 * old Runs or Fitness tab).
 */
data class NavigationTarget(
    val destination: TopLevelDestination,
    val path: List<NavKey> = emptyList(),
    val progressView: ProgressView? = null,
    /** Open the check-in over the tab once it shows (`stride://today/checkin`). */
    val checkIn: Boolean = false,
    /** Close what is open on every tab first: it belongs to data that is gone. */
    val fresh: Boolean = false
) {
    /** The root of the tab's stack: the Progress view's root, or the tab's own key. */
    val root: NavKey get() = progressView?.route ?: destination.key

    companion object {
        /** Today with nothing pushed: where an unknown link or tab lands. */
        val Home = NavigationTarget(TopLevelDestination.Today)

        /** Today, as after a fresh start: for a link that replaced the app's data (a demo scenario). */
        val FreshStart = NavigationTarget(TopLevelDestination.Today, fresh = true)
    }
}

/**
 * The selected tab as it is saved: the destination's name (NAV-021). Before NAV-021 the shell saved the tab's index in
 * Today, Runs, Fitness, Plan, You; [restoreTab] still reads those, so a tab restored after the update lands on the new
 * location.
 */
internal fun saveTab(selection: NavigationTarget): String = selection.destination.name

/**
 * Reads a saved tab: a name from now on, an index (or an old name) from before NAV-021. Old index 0 Today → Today,
 * 1 Runs → Progress (Runs), 2 Fitness → Progress (Overview), 3 Plan → Plan, 4 You → You. Anything else opens Today.
 */
fun restoreTab(saved: Any?): NavigationTarget = when (saved) {
    is Int -> LEGACY_TABS.getOrNull(saved)
    is String -> TopLevelDestination.entries.firstOrNull { it.name == saved }?.let { NavigationTarget(it) } ?: LEGACY_NAMES[saved]
    else -> null
} ?: NavigationTarget.Home

/** The tabs before NAV-021, by index. */
private val LEGACY_TABS = listOf(
    NavigationTarget(TopLevelDestination.Today),
    NavigationTarget(TopLevelDestination.Progress, progressView = ProgressView.Runs),
    NavigationTarget(TopLevelDestination.Progress, progressView = ProgressView.Overview),
    NavigationTarget(TopLevelDestination.Plan),
    NavigationTarget(TopLevelDestination.You)
)

/** The names of the tabs NAV-021 removed. */
private val LEGACY_NAMES = mapOf(
    "Activities" to NavigationTarget(TopLevelDestination.Progress, progressView = ProgressView.Runs), // i18n-ignore: a saved enum name
    "Fitness" to NavigationTarget(TopLevelDestination.Progress, progressView = ProgressView.Overview) // i18n-ignore: a saved enum name
)
