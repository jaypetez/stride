package org.stride.core.data.strength

import java.time.LocalDate
import org.stride.core.database.StrideDatabase
import org.stride.core.database.entity.StrengthLogEntity
import org.stride.core.database.entity.StrengthPreferencesEntity
import org.stride.core.science.strength.STRENGTH_EASED_MAX_MINUTES
import org.stride.core.science.strength.STRENGTH_MINUTES
import org.stride.core.science.strength.StrengthEquipment
import org.stride.core.science.strength.StrengthInput
import org.stride.core.science.strength.StrengthPreferences
import org.stride.core.science.strength.StrengthStatus
import org.stride.core.science.strength.strengthSession
import org.stride.core.science.strength.strengthWeek
import org.stride.core.shared.export.ExportedStrength
import org.stride.core.shared.export.ExportedStrengthSession

/** An unknown stored value falls back to the default. */
internal fun StrengthPreferencesEntity.toPreferences() = StrengthPreferences(
    sessionsPerWeek = sessionsPerWeek,
    equipment = StrengthEquipment.entries.firstOrNull { it.wire == equipment } ?: StrengthEquipment.NONE,
    minutes = minutes.takeIf { it in STRENGTH_MINUTES } ?: STRENGTH_EASED_MAX_MINUTES,
    avoidDays = avoidDays.split(',').mapNotNull { it.toIntOrNull() },
    startedOn = startedOn
)

internal fun StrengthPreferences.toEntity() = StrengthPreferencesEntity(
    sessionsPerWeek = sessionsPerWeek,
    equipment = equipment.wire,
    minutes = minutes,
    avoidDays = avoidDays.sorted().joinToString(","),
    startedOn = startedOn
)

internal fun StrengthLogEntity.toEntry() = StrengthLogEntry(id, date, sessionId, durationSec, completed, StrengthFeel.of(feel))

/** The strength part of an export; null when strength was never set up or used. */
internal suspend fun exportStrength(db: StrideDatabase): ExportedStrength? {
    val preferences = db.strengthDao().preferences()?.toPreferences()
    val sessions = db.strengthDao().allLogs().map {
        ExportedStrengthSession(it.date, it.sessionId, it.durationSec, it.completed, it.feel, it.loggedAt)
    }
    return if (preferences == null && sessions.isEmpty()) null else ExportedStrength(preferences, sessions)
}

private const val DEMO_WEEKS = 8L

/** The demo runner has done strength twice a week for eight weeks; the sessions already due this week and last are logged. */
internal suspend fun seedDemoStrength(db: StrideDatabase, today: LocalDate) {
    val preferences = StrengthPreferences(
        sessionsPerWeek = 2,
        equipment = StrengthEquipment.LIGHT,
        startedOn = today.minusWeeks(DEMO_WEEKS).toString()
    )
    val input = StrengthInput(asOf = today.toString(), preferences = preferences)
    val due = listOf(today.minusWeeks(1), today).flatMap { strengthWeek(input, it.toString()).days }
        .filter { it.status == StrengthStatus.MISSED }
    db.strengthDao().upsertPreferences(preferences.toEntity())
    db.strengthDao().insertLogs(
        due.map {
            StrengthLogEntity(
                date = it.date,
                sessionId = it.sessionId,
                durationSec = strengthSession(it.sessionId)?.estimatedSec ?: 0,
                completed = true,
                feel = StrengthFeel.RIGHT.wire,
                loggedAt = "${it.date}T18:00:00Z"
            )
        }
    )
}
