package org.stride.core.data.metrics

import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.datetime.toKotlinTimeZone
import org.stride.core.model.Activity
import org.stride.core.model.ActivityStreams
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.model.SportType
import org.stride.core.science.model.Activity as SciActivity
import org.stride.core.science.model.AthleteProfile as SciProfile
import org.stride.core.science.model.SportType as SciSport
import org.stride.core.shared.metrics.toScience as sharedToScience

/*
 * App models → core:science models on java.time. The mapping itself is core:shared's (IOS-032), so the iOS sync feeds
 * the engine exactly the activity Android does; these wrappers only turn java.time types into kotlinx-datetime ones.
 */

internal fun SportType.toScience(): SciSport = sharedToScience()

internal fun Activity.toScience(streams: ActivityStreams?, fallbackZone: ZoneId = ZoneOffset.UTC): SciActivity =
    sharedToScience(streams, fallbackZone.toKotlinTimeZone())

/** The user's profile with their explicit overrides (which always win over estimates). */
internal fun AppProfile.toScience(today: java.time.LocalDate): SciProfile = sharedToScience(today.toKotlinLocalDate())
