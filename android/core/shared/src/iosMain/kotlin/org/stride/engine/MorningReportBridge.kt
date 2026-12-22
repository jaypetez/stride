package org.stride.engine

import org.stride.core.shared.morning.MorningReport
import org.stride.core.shared.morning.morningReport
import org.stride.core.shared.today.TodaySession

/**
 * The morning report's half of the iOS engine facade (MVP-027; rules as [EngineBridge]): it only forwards to
 * core:shared's [morningReport] over a [TodaySession] (built with [TodayBridge.todaySession]). The `StrideEngine` Swift
 * package (`MorningReport.swift`) is its only caller.
 */
object MorningReportBridge {
    /** Whether last night's sleep is in, and the notification's title and body, in miles when [imperial]. */
    @Throws(Throwable::class)
    fun morningReport(session: TodaySession, imperial: Boolean): MorningReport = session.morningReport(imperial)
}
