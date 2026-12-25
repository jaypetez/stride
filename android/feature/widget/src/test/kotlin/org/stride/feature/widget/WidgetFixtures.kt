package org.stride.feature.widget

import org.stride.core.science.model.ReadinessLevel
import org.stride.core.shared.widget.RaceCountdown
import org.stride.core.shared.widget.TodayWidget
import org.stride.core.shared.widget.TodayWidgetKind
import org.stride.core.shared.widget.TodayWidgetSession
import org.stride.core.shared.widget.TodayWidgetWeek

internal const val DAY = "2026-12-24"

internal val tempo = TodayWidgetSession(
    title = "2 × 10 min T w/2 min jg",
    detailsText = "52m · 10.0 km",
    stepsText = "2 km E, then 2 × 10 min T with 2 min jog, 2 km E",
    paceText = "E 6:33–5:59 · T 4:52–4:46 /km",
    paces = emptyList()
)
internal val strides = TodayWidgetSession("Strides", "10m", null, null, emptyList())

internal fun today(
    kind: TodayWidgetKind,
    sessions: List<TodayWidgetSession> = emptyList(),
    answer: String = "Today: ${sessions.joinToString { it.title }}.",
    note: String? = null
) = TodayWidget(
    date = DAY,
    kind = kind.wire,
    sessions = sessions,
    planned = emptyList(),
    note = note,
    week = TodayWidgetWeek(7, "20.4 km", "42.0 km", 0.49),
    answer = answer
)

internal val race = RaceCountdown(
    raceDate = "2027-02-06",
    daysToGo = 44,
    name = null,
    distance = "half",
    customDistanceText = null,
    goalTimeText = "1:45:00",
    weekNumber = 7,
    weekCount = 12,
    halted = false
)

internal val sessionDay =
    WidgetSnapshot(DAY, setUp = true, today = today(TodayWidgetKind.SESSION, listOf(tempo)), readiness = ReadinessLevel.HIGH, race = race)
internal val haltedDay = WidgetSnapshot(
    DAY,
    setUp = true,
    today = today(TodayWidgetKind.HALTED, answer = "Coaching is paused today. Open Stride to see why.", note = "Chest pain is a red flag."),
    race = race.copy(goalTimeText = null, weekNumber = null, weekCount = null, halted = true)
)
internal val restDay = sessionDay.copy(today = today(TodayWidgetKind.REST, answer = "Today is a rest day."))
internal val emptyDay = WidgetSnapshot(DAY, setUp = true, today = today(TodayWidgetKind.EMPTY, answer = "Nothing is planned yet."))
