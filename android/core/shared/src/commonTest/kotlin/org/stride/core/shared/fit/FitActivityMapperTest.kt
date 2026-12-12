package org.stride.core.shared.fit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The shared FIT mapping (IOS-031): the rules both apps apply to the messages their FIT SDK decodes. The end-to-end
 * parity with real files is pinned by contracts/fit-golden (core:garmin FitGoldenTest, iOS FitParserTests).
 */
class FitActivityMapperTest {
    private val t0 = 1_130_000_000L

    private fun record(offset: Long?, block: FitRecordFields.() -> FitRecordFields = { this }) =
        FitRecordFields(timestamp = offset?.let { t0 + it }).block()

    @Test
    fun convertsUnitsAndPrefersEnhancedFields() {
        val messages = FitMessages(
            records = listOf(
                record(0) {
                    copy(
                        heartRate = 150.0,
                        speed = 2.0,
                        enhancedSpeed = 3.25,
                        distance = 0.0,
                        altitude = 10.0,
                        enhancedAltitude = 12.5,
                        cadence = 85.0,
                        fractionalCadence = 0.5,
                        positionLat = 1 shl 30,
                        positionLong = -(1 shl 29)
                    )
                },
                record(1) { copy(speed = 2.0, altitude = 11.0, cadence = 86.0) }
            ),
            sport = FitActivityMapper.SPORT_RUNNING
        )
        val a = assertNotNull(FitActivityMapper.map(messages, activityId = 5))
        assertEquals(t0 + FitActivityMapper.FIT_EPOCH_OFFSET_SEC, a.startEpochSec)
        assertEquals(FitActivityMapper.SPORT_RUNNING, a.sport)
        assertEquals(listOf(0.0, 1.0), a.streams.timeSec.toList())
        assertEquals(5L, a.streams.activityId)
        assertEquals(listOf(3.25, 2.0), a.streams.speedMps!!.toList())
        assertEquals(listOf(12.5, 11.0), a.streams.altitudeM!!.toList())
        // Strides per minute (with the fractional part) to steps per minute for a run.
        assertEquals(listOf(171.0, 172.0), a.streams.cadenceSpm!!.toList())
        assertEquals(150.0, a.streams.heartRate!![0])
        assertTrue(a.streams.heartRate!![1].isNaN())
        val positions = assertNotNull(a.positions)
        assertEquals(90.0, positions.latDeg[0])
        assertEquals(-45.0, positions.lngDeg[0])
        assertTrue(positions.latDeg[1].isNaN() && positions.lngDeg[1].isNaN())
    }

    @Test
    fun aLoneLatitudeIsNoFixAndMissingChannelsAreNull() {
        val a = assertNotNull(FitActivityMapper.map(FitMessages(records = listOf(record(0) { copy(positionLat = 5) })), 1))
        assertNull(a.positions)
        assertNull(a.streams.heartRate)
        assertNull(a.streams.speedMps)
        assertNull(a.streams.distanceM)
        assertNull(a.streams.altitudeM)
        assertNull(a.streams.cadenceSpm)
        assertNull(a.sport)
    }

    @Test
    fun timestamplessRecordsAreDroppedAndTheRestSortedStably() {
        val records = listOf(10L, null, 5L, 20L, 5L, null).mapIndexed { i, offset ->
            record(offset) { copy(heartRate = 100.0 + i) }
        }
        val a = assertNotNull(FitActivityMapper.map(FitMessages(records = records), 1))
        assertEquals(listOf(0.0, 0.0, 5.0, 15.0), a.streams.timeSec.toList())
        assertEquals(listOf(102.0, 104.0, 100.0, 103.0), a.streams.heartRate!!.toList())
        assertEquals(t0 + 5 + FitActivityMapper.FIT_EPOCH_OFFSET_SEC, a.startEpochSec)
    }

    @Test
    fun noTimestampedRecordIsNoActivity() {
        assertNull(FitActivityMapper.map(FitMessages(), 1))
        assertNull(FitActivityMapper.map(FitMessages(records = listOf(record(null))), 1))
    }

    @Test
    fun aZeroTimestampHasNoStart() {
        val a = assertNotNull(FitActivityMapper.map(FitMessages(records = listOf(FitRecordFields(timestamp = 0))), 1))
        assertNull(a.startEpochSec)
    }

    @Test
    fun cadenceFollowsTheSessionSportThenTheFallback() {
        val records = listOf(record(0) { copy(cadence = 80.0) })
        fun cadence(sport: Int?, fallbackIsRun: Boolean) =
            FitActivityMapper.map(FitMessages(records = records, sport = sport), 1, fallbackIsRun)!!.streams.cadenceSpm!![0]
        assertEquals(160.0, cadence(sport = null, fallbackIsRun = true))
        assertEquals(80.0, cadence(sport = null, fallbackIsRun = false))
        assertEquals(160.0, cadence(sport = FitActivityMapper.SPORT_RUNNING, fallbackIsRun = false))
        // A session that is not a run wins over the summary.
        assertEquals(80.0, cadence(sport = 2, fallbackIsRun = true))
    }

    @Test
    fun lapsUseTheirFallbackFields() {
        val laps = listOf(
            FitLapFields(
                startTime = t0 + 60,
                totalTimerTime = 300.0,
                totalElapsedTime = 320.0,
                totalDistance = 1000.0,
                avgHeartRate = 150.0,
                maxHeartRate = 170.0,
                avgSpeed = 3.0,
                enhancedAvgSpeed = 3.3,
                totalAscent = 7.0,
                avgRunningCadence = 85.0,
                avgCadence = 80.0
            ),
            FitLapFields(totalElapsedTime = 42.0, avgSpeed = 2.5, avgCadence = 80.0),
            FitLapFields()
        )
        val a = assertNotNull(
            FitActivityMapper.map(FitMessages(records = listOf(record(0)), laps = laps, sport = FitActivityMapper.SPORT_RUNNING), 9)
        )
        val (first, second, empty) = a.laps
        assertEquals(listOf(0, 1, 2), a.laps.map { it.index })
        assertTrue(a.laps.all { it.activityId == 9L })
        assertEquals(60.0, first.startOffsetSec)
        assertEquals(300.0, first.durationSec)
        assertEquals(1000.0, first.distanceM)
        assertEquals(150.0, first.avgHr)
        assertEquals(170.0, first.maxHr)
        assertEquals(3.3, first.avgSpeedMps)
        assertEquals(7.0, first.elevationGainM)
        assertEquals(170.0, first.avgCadenceSpm)
        assertEquals(0.0, second.startOffsetSec, "a lap without a start begins with the activity")
        assertEquals(42.0, second.durationSec)
        assertEquals(2.5, second.avgSpeedMps)
        assertEquals(160.0, second.avgCadenceSpm)
        assertEquals(0.0, empty.durationSec)
        assertEquals(0.0, empty.distanceM)
        assertNull(empty.avgHr)
        assertNull(empty.avgCadenceSpm)
    }
}
