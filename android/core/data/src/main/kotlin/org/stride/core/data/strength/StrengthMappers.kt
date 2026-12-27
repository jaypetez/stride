package org.stride.core.data.strength

import org.stride.core.database.StrideDatabase
import org.stride.core.database.entity.StrengthLogEntity
import org.stride.core.database.entity.StrengthPreferencesEntity
import org.stride.core.science.strength.StrengthPreferences
import org.stride.core.shared.export.ExportedStrength
import org.stride.core.shared.export.StoredStrengthPreferences
import org.stride.core.shared.export.StoredStrengthSession
import org.stride.core.shared.export.exportedStrength

internal fun StrengthPreferencesEntity.toPreferences(): StrengthPreferences = toStored().toModel()

private fun StrengthPreferencesEntity.toStored() = StoredStrengthPreferences(sessionsPerWeek, equipment, minutes, avoidDays, startedOn)

internal fun StrengthPreferences.toEntity() = StrengthPreferencesEntity(
    sessionsPerWeek = sessionsPerWeek,
    equipment = equipment.wire,
    minutes = minutes,
    avoidDays = avoidDays.sorted().joinToString(","),
    startedOn = startedOn
)

internal fun StrengthLogEntity.toEntry() = StrengthLogEntry(id, date, sessionId, durationSec, completed, StrengthFeel.of(feel))

/** The strength part of an export; null when strength was never set up or used. core:shared leaves out that a session hurt. */
internal suspend fun exportStrength(db: StrideDatabase): ExportedStrength? = exportedStrength(
    db.strengthDao().preferences()?.toStored(),
    db.strengthDao().allLogs().map { StoredStrengthSession(it.date, it.sessionId, it.durationSec, it.completed, it.feel, it.loggedAt) }
)
