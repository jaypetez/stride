package org.stride.core.data.plan

import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import org.stride.core.model.CheckInSymptom

/** The answer to today's check-in, and the day (YYYY-MM-DD) it was given: it holds for that day only. */
data class DayCheckIn(val date: String, val symptom: CheckInSymptom)

/**
 * Holds the last check-in, so that no sync brings back a workout it rules out. Demo mode has its own, or an answer tried
 * out there would stop the real plan. Whether an answer is also saved, and for how long it counts, is open (#1134,
 * #1135): an implementation that saves it would take [InMemoryCheckInStore]'s place in the Hilt module.
 */
interface CheckInStore {
    suspend fun read(demo: Boolean): DayCheckIn?

    suspend fun write(checkIn: DayCheckIn, demo: Boolean)

    /** "Delete all data": forgets every answer. */
    suspend fun clear()
}

/** Lasts as long as the process: the check-in sheet says the answer is not saved. */
@Singleton
class InMemoryCheckInStore @Inject constructor() : CheckInStore {
    private val answers = ConcurrentHashMap<Boolean, DayCheckIn>()

    override suspend fun read(demo: Boolean): DayCheckIn? = answers[demo]

    override suspend fun write(checkIn: DayCheckIn, demo: Boolean) {
        answers[demo] = checkIn
    }

    override suspend fun clear() = answers.clear()
}
