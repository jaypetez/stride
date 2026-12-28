package org.stride.feature.coach

/** Said to the coach instead of why a check-in stopped or changed today. */
internal const val COACH_PAUSED = org.stride.core.shared.coach.COACH_PAUSED
internal const val COACH_EASED = org.stride.core.shared.coach.COACH_EASED

/** Said in place of the paces a hold leaves out. */
internal const val COACH_HELD_PACES = "Stride has eased training for now, so faster paces are left out."

/** Said in place of the goal time of a race a check-in holds. The app's own answers then say not to race. */
internal const val COACH_HELD_RACE = "Stride has eased training up to and on race day. Do not race then; the goal time is left out."

/** Why a session cannot be moved onto, from or within the days a hold has eased. */
internal const val COACH_HELD_MOVE = "Stride has eased the days up to then. No session can be moved to or from them."
