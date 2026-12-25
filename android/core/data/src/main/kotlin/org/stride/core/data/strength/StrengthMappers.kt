package org.stride.core.data.strength

import org.stride.core.database.StrideDatabase
import org.stride.core.database.entity.StrengthLogEntity
import org.stride.core.database.entity.StrengthPreferencesEntity
import org.stride.core.science.strength.STRENGTH_EASED_MAX_MINUTES
import org.stride.core.science.strength.STRENGTH_MAX_PER_WEEK
import org.stride.core.science.strength.STRENGTH_MINUTES
import org.stride.core.science.strength.StrengthEquipment
import org.stride.core.science.strength.StrengthPreferences
import org.stride.core.shared.export.ExportedStrength
import org.stride.core.shared.export.ExportedStrengthSession

/** An unknown stored value falls back to the default, and more sessions than the scheduler allows (once three) to its most. */
internal fun StrengthPreferencesEntity.toPreferences() = StrengthPreferences(
    sessionsPerWeek = sessionsPerWeek.coerceIn(0, STRENGTH_MAX_PER_WEEK),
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

/**
 * The strength part of an export; null when strength was never set up or used. "It hurt" is a pain answer, which stays on
 * the phone (ADR 0011): such a session has no feel here, as one that was not rated.
 */
internal suspend fun exportStrength(db: StrideDatabase): ExportedStrength? {
    val preferences = db.strengthDao().preferences()?.toPreferences()
    val sessions = db.strengthDao().allLogs().map {
        val feel = it.feel.takeIf { feel -> feel != StrengthFeel.HURT.wire }
        ExportedStrengthSession(it.date, it.sessionId, it.durationSec, it.completed, feel, it.loggedAt)
    }
    return if (preferences == null && sessions.isEmpty()) null else ExportedStrength(preferences, sessions)
}
