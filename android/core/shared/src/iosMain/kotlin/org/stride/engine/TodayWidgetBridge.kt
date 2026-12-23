package org.stride.engine

import kotlinx.serialization.json.Json
import org.stride.core.shared.today.TodaySession
import org.stride.core.shared.widget.TodayWidget
import org.stride.core.shared.widget.widget

/**
 * The Today widget and the Siri answer for the iOS app (IOS-092), next to [EngineBridge] and under the same rules: it
 * only forwards to core:shared's [widget] over a [TodaySession] (built with [TodayBridge.todaySession]), and the result
 * crosses as JSON in `contracts/science-golden/today-widget.json`'s shape, which the facade decodes into Codable Swift
 * values the app writes to its app group as they are.
 */
object TodayWidgetBridge {
    private val json = Json { encodeDefaults = true }

    /** Today's widget snapshot and Siri answer as JSON, in miles when [imperial]. */
    @Throws(Throwable::class)
    fun widgetJson(session: TodaySession, imperial: Boolean): String =
        json.encodeToString(TodayWidget.serializer(), session.widget(imperial))
}
