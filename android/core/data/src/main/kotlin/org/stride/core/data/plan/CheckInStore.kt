package org.stride.core.data.plan

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import org.stride.core.datastore.UserPreferences
import org.stride.core.model.CheckInSymptom

/** The answer to today's check-in, and the day (YYYY-MM-DD) it was given: it holds for that day only. */
data class DayCheckIn(val date: String, val symptom: CheckInSymptom)

/**
 * Keeps the last check-in, so that neither a sync nor a new process brings back a workout it rules out. Demo mode has
 * its own, or an answer tried out there would stop the real plan.
 */
interface CheckInStore {
    suspend fun read(demo: Boolean): DayCheckIn?

    suspend fun write(checkIn: DayCheckIn, demo: Boolean)

    /** "Delete all data". */
    suspend fun forget()
}

/**
 * The app's store: an answer lasts as long as the process, so "Your answer is not saved" is true. Saving it, and for how
 * long it holds, is an open decision (#1135); [PrefsCheckInStore] is ready for it, with the sheet's `checkin_not_saved`.
 */
@Singleton
class InMemoryCheckInStore @Inject constructor() : CheckInStore {
    private val answers = ConcurrentHashMap<Boolean, DayCheckIn>()

    override suspend fun read(demo: Boolean): DayCheckIn? = answers[demo]

    override suspend fun write(checkIn: DayCheckIn, demo: Boolean) {
        answers[demo] = checkIn
    }

    override suspend fun forget() = answers.clear()
}

/**
 * On disk, in the app's private preferences: only the day and which of the four answers it was. Each answer replaces
 * the last, "I feel fine" removes it, and "Delete all data" clears it with the rest. Never backed up or sent anywhere.
 */
class PrefsCheckInStore @Inject constructor(private val prefs: UserPreferences) : CheckInStore {
    override suspend fun read(demo: Boolean): DayCheckIn? {
        val (date, name) = prefs.checkIn(demo)?.split(SEPARATOR)?.takeIf { it.size == 2 } ?: return null
        return CheckInSymptom.entries.firstOrNull { it.name == name }?.let { DayCheckIn(date, it) }
    }

    override suspend fun write(checkIn: DayCheckIn, demo: Boolean) {
        val value = "${checkIn.date}$SEPARATOR${checkIn.symptom.name}"
        prefs.setCheckIn(value.takeIf { checkIn.symptom != CheckInSymptom.NONE }, demo)
    }

    override suspend fun forget() = listOf(true, false).forEach { prefs.setCheckIn(null, it) }

    private companion object {
        const val SEPARATOR = "|"
    }
}
