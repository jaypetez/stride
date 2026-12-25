package org.stride.core.data.strength

import org.stride.core.database.StrideDatabase
import org.stride.core.database.entity.StrengthLogEntity
import org.stride.core.database.entity.StrengthPreferencesEntity
import org.stride.core.science.strength.STRENGTH_EASED_MAX_MINUTES
import org.stride.core.science.strength.STRENGTH_MINUTES
import org.stride.core.science.strength.StrengthEquipment
import org.stride.core.science.strength.StrengthPreferences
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
