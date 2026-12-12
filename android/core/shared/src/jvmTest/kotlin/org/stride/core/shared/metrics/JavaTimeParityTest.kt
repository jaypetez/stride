package org.stride.core.shared.metrics

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.datetime.TimeZone
import org.stride.core.model.Activity
import org.stride.core.model.DataSource
import org.stride.core.model.SportType

/**
 * The shared mapping replaced core:data's java.time one (IOS-032); stored rows key on its strings, so they must stay
 * byte for byte what java.time wrote: `Instant.toString`, `LocalDateTime.toString` and `"%.4f"`.
 */
class JavaTimeParityTest {
    private val zones = listOf("UTC", "Europe/London", "America/New_York", "Asia/Kolkata", "+09:00", "-0530", "Z", "Australia/Lord_Howe")

    @Test
    fun startDatesMatchJavaTime() {
        val random = Random(7)
        repeat(2_000) {
            val epoch = random.nextLong(0, 4_102_444_800L)
            val zoneId = zones[it % zones.size]
            val a = Activity(
                id = 1, name = "r", sport = SportType.RUN, startEpochSec = epoch, timeZone = zoneId, durationSec = 60.0,
                movingTimeSec = null, distanceM = 1.0, elevationGainM = null, avgHr = null, maxHr = null,
                avgSpeedMps = null, maxSpeedMps = null, avgCadenceSpm = null, calories = null, source = DataSource.GARMIN
            )
            val sci = a.toScience(null, TimeZone.UTC)
            val instant = Instant.ofEpochSecond(epoch)
            val local = instant.atZone(ZoneId.of(zoneId)).toLocalDateTime()
            assertEquals(instant.toString(), sci.startDate)
            assertEquals("${local}Z", sci.startDateLocal)
            assertEquals(local.toLocalDate().toString(), a.localDate(TimeZone.UTC))
        }
    }

    @Test
    fun fixed4MatchesStringFormat() {
        val random = Random(11)
        val values = List(5_000) { random.nextDouble(0.0, 250.0) } + listOf(0.0, 1.0, 168.0, 3.92156862745098, 182.6)
        values.forEach { assertEquals("%.4f".format(Locale.ROOT, it), fixed4(it), "value $it") }
    }
}
