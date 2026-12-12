package org.stride.core.shared.garmin

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.stride.core.model.DataSource
import org.stride.core.model.SportType

/**
 * IOS-030: the Garmin bodies decode to the same core:model values on the JVM (Android's core:garmin) and on iOS (the
 * StrideEngine facade runs this on the simulator). The fixture files themselves are replayed by core:garmin's tests
 * and the iOS GarminClientTests.
 */
class GarminDecoderTest {
    private val page = """
        [
          {"activityId": 1, "activityName": "Abroad", "startTimeLocal": "2026-11-04 07:05:00",
           "startTimeGMT": "2026-11-03 22:05:00", "activityType": {"typeKey": "running"},
           "eventType": {"typeKey": "race"}, "distance": 8000.0, "duration": 2880.0, "averageHR": 150.0},
          {"activityId": 2, "activityName": "", "beginTimestamp": 1793865600000, "activityType": {"typeKey": "trail_running"}},
          {"activityId": 3, "activityName": "No start"},
          {"activityId": "not-a-number", "startTimeGMT": "2026-11-02 06:05:00"},
          {"activityId": 4, "startTimeLocal": "2026-11-02T09:05:00.0", "startTimeGMT": "2026-11-02T08:05:00.0",
           "activityType": {"typeKey": "cycling"}}
        ]
    """.trimIndent()

    @Test
    fun activityPageKeepsGoodItemsAndCountsTheRest() {
        val decoded = GarminDecoder.activityPage(page)
        assertEquals(5, decoded.itemCount)
        assertEquals(2, decoded.skipped)
        assertEquals(listOf(1L, 2L, 4L), decoded.activities.map { it.id })

        val abroad = decoded.activities[0]
        assertEquals(SportType.RUN, abroad.sport)
        assertEquals("+09:00", abroad.timeZone)
        assertEquals(1_793_743_500L, abroad.startEpochSec)
        assertTrue(abroad.isRaceFlagged)
        assertEquals(DataSource.GARMIN, abroad.source)
        assertEquals(150.0, abroad.avgHr)

        val trail = decoded.activities[1]
        assertEquals("Activity", trail.name)
        assertEquals(SportType.TRAIL_RUN, trail.sport)
        assertEquals(1_793_865_600L, trail.startEpochSec)
        assertNull(trail.timeZone)
        assertEquals(0.0, trail.distanceM)

        val iso = decoded.activities[2]
        assertEquals(SportType.CYCLE, iso.sport)
        assertEquals("+01:00", iso.timeZone)
        assertFalse(iso.isRaceFlagged)
    }

    @Test
    fun aBlankPageIsEmptyAndANonArrayThrows() {
        assertEquals(0, GarminDecoder.activityPage("  ").itemCount)
        assertFailsWith<IllegalArgumentException> { GarminDecoder.activityPage("""{"error":"x"}""") }
    }

    @Test
    fun detailTakesItsIanaZone() {
        val detail = GarminDecoder.activityDetail(
            """{"activityId": 9, "activityName": "Detail", "activityTypeDTO": {"typeKey": "running"},
               "timeZoneUnitDTO": {"timeZone": "Europe/Berlin"},
               "summaryDTO": {"startTimeGMT": "2026-11-04T06:05:00.0", "startTimeLocal": "2026-11-04T07:05:00.0"}}"""
        )
        val activity = assertNotNull(detail)
        assertEquals("Europe/Berlin", activity.timeZone)
        assertEquals(1_793_772_300L, activity.startEpochSec)
        assertNull(GarminDecoder.activityDetail("""{"activityId": 9}"""))
        assertFailsWith<IllegalArgumentException> { GarminDecoder.activityDetail("""{"activityName": "no id"}""") }
    }

    @Test
    fun wellnessMergesEndpointsAndSkipsBodiesThatDoNotDecode() {
        val result = GarminDecoder.wellness(
            dailies = listOf(
                """{"data": [{"calendarDate": "2026-11-02", "heartRate": {"restingValue": 48}, "stress": {"avgLevel": -1},
                   "bodyBattery": {"min": 20, "max": 90}, "movement": {"steps": {"value": 9000}}}]}"""
            ),
            sleeps = listOf("""[{"calendarDate": "2026-11-02", "sleepTimeSeconds": 27000, "sleepScores": {"overall": {"value": 81}}}]"""),
            hrv = listOf("", """{"hrvSummaries": [{"calendarDate": "2026-11-01", "lastNightAvg": 62.0, "status": "BALANCED"}]}"""),
            stress = listOf("""[{"calendarDate": "2026-11-02", "values": {"overallStressLevel": 31}}]""", "not json"),
            weights = listOf("""{"dailyWeightSummaries": [{"summaryDate": "2026-11-02", "latestWeight": {"weight": 70500.0}}]}""")
        )
        assertEquals(listOf("stress"), result.skipped)
        assertEquals(listOf("2026-11-01", "2026-11-02"), result.days.map { it.date })
        val day = result.days[1]
        assertEquals(48, day.restingHr)
        assertEquals(31, day.stressAvg)
        assertEquals(90, day.bodyBatteryHigh)
        assertEquals(20, day.bodyBatteryLow)
        assertEquals(9000, day.steps)
        assertEquals(27000, day.sleepSec)
        assertEquals(81, day.sleepScore)
        assertEquals(70.5, day.weightKg)
        assertEquals(62.0, result.days[0].hrvLastNightMs)
        assertEquals("BALANCED", result.days[0].hrvStatus)
    }

    @Test
    fun offsetsRoundToTheQuarterHourAndOutOfRangeIsUnknown() {
        assertEquals("Z", recordedOffsetId("2026-11-04 06:05:00", 1_793_772_300L))
        assertEquals("+05:45", recordedOffsetId("2026-11-04 11:50:07", 1_793_772_300L))
        assertNull(recordedOffsetId("2026-11-06 06:05:00", 1_793_772_300L))
        assertNull(recordedOffsetId("04/11/2026 07:05", 1_793_772_300L))
    }
}
