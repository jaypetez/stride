package org.stride.feature.widget

import org.stride.core.science.model.ReadinessLevel
import org.stride.core.shared.widget.RaceCountdown
import org.stride.core.shared.widget.TodayWidget
import org.stride.core.shared.widget.TodayWidgetKind

/** Everything the home-screen widgets draw for one day. The texts are core:shared's; nothing here is worked out. */
data class WidgetSnapshot(
    /** The local day it is for (YYYY-MM-DD): one from another day is never drawn as today's. */
    val date: String,
    /** Onboarding is not finished (or everything was deleted): the widgets only open the app. */
    val setUp: Boolean,
    /** Demo mode is on, and the widgets say so. */
    val demo: Boolean = false,
    val today: TodayWidget? = null,
    /** Today's readiness; null when it is not known and after a check-in that reports an illness. */
    val readiness: ReadinessLevel? = null,
    val race: RaceCountdown? = null,
    /** Settings asks for the wallpaper's colours; they need Android 12 (see [WidgetFrame]). */
    val dynamicColor: Boolean = false
) {
    val kind: TodayWidgetKind? get() = today?.let { t -> TodayWidgetKind.entries.first { it.wire == t.kind } }
}

/** The app pages the widgets open. */
object WidgetLinks {
    const val TODAY = "stride://today"
    const val RACE = "stride://race"

    /** A tap on the Today widget: the session when there is a planned one, else Today. */
    fun today(snapshot: WidgetSnapshot?): String {
        val date = snapshot?.date
        return if (date != null && snapshot.kind == TodayWidgetKind.SESSION) "stride://plan/day/$date" else TODAY
    }
}
