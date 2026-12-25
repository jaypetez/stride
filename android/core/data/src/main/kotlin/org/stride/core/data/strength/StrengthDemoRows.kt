package org.stride.core.data.strength

import javax.inject.Inject
import org.stride.core.data.demo.DemoRows
import org.stride.core.data.demo.DemoTarget
import org.stride.core.data.demo.NEW_USER_SCENARIO
import org.stride.core.database.entity.StrengthLogEntity
import org.stride.core.science.strength.StrengthEquipment
import org.stride.core.science.strength.StrengthInput
import org.stride.core.science.strength.StrengthPreferences
import org.stride.core.science.strength.StrengthStatus
import org.stride.core.science.strength.strengthSession
import org.stride.core.science.strength.strengthWeek

/** The demo runner has done strength twice a week for eight weeks; the sessions already due this week and last are logged on their days. */
class StrengthDemoRows @Inject constructor() : DemoRows {
    override suspend fun load(target: DemoTarget) {
        if (target.scenario == NEW_USER_SCENARIO) return
        val today = target.today
        val preferences = StrengthPreferences(
            sessionsPerWeek = 2,
            equipment = StrengthEquipment.LIGHT,
            startedOn = today.minusWeeks(WEEKS).toString()
        )
        val input = StrengthInput(asOf = today.toString(), preferences = preferences, plan = target.plan)
        val due = listOf(today.minusWeeks(1), today).flatMap { strengthWeek(input, it.toString()).days }
            .filter { it.status == StrengthStatus.MISSED }
        val dao = target.db.strengthDao()
        dao.upsertPreferences(preferences.toEntity())
        dao.insertLogs(
            due.mapIndexed { i, day ->
                StrengthLogEntity(
                    id = i + 1L,
                    date = day.date,
                    sessionId = day.sessionId,
                    durationSec = strengthSession(day.sessionId)?.estimatedSec ?: 0,
                    completed = true,
                    feel = StrengthFeel.RIGHT.wire,
                    loggedAt = "${day.date}T18:00:00Z"
                )
            }
        )
    }

    private companion object {
        const val WEEKS = 8L
    }
}
