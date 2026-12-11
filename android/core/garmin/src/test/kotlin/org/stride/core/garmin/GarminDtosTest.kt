package org.stride.core.garmin

import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Test
import org.stride.core.model.SportType
import org.stride.core.shared.garmin.ActivityDetailDto
import org.stride.core.shared.garmin.ActivityDto
import org.stride.core.shared.garmin.EventTypeDto
import org.stride.core.shared.garmin.GarminDecoder
import org.stride.core.shared.garmin.toActivityOrNull

/** RACE-010: Garmin's `eventType.typeKey` becomes the model's `isRaceFlagged`. */
class GarminDtosTest {
    // Same decoder settings as OkHttpGarminClient (and the iOS client, IOS-030).
    private val json: Json = GarminDecoder.json

    private fun fixtureActivities(): List<ActivityDto> =
        json.decodeFromString(ListSerializer(ActivityDto.serializer()), Fixtures.text("activities.json"))

    @Test
    fun listFixtureReadsEventTypeKey() {
        val byId = fixtureActivities().associateBy { it.activityId }
        assertEquals("race", byId.getValue(900000001).eventType?.typeKey)
        assertEquals("training", byId.getValue(900000006).eventType?.typeKey)
        assertEquals("uncategorized", byId.getValue(900000004).eventType?.typeKey)
    }

    @Test
    fun onlyTheRaceEventIsRaceFlagged() {
        val activities = fixtureActivities().mapNotNull { it.toActivityOrNull() }
        assertEquals(6, activities.size)
        val race = activities.single { it.isRaceFlagged }
        assertEquals(900000001, race.id)
        assertEquals(SportType.RUN, race.sport)
        assertTrue(activities.filter { it.id != 900000001L }.none { it.isRaceFlagged })
    }

    @Test
    fun missingOrUnknownEventTypeIsNotARace() {
        val base = ActivityDto(activityId = 1, startTimeGMT = "2026-11-04 06:05:00")
        assertFalse(base.toActivityOrNull()!!.isRaceFlagged)
        assertFalse(base.copy(eventType = EventTypeDto(typeId = 9)).toActivityOrNull()!!.isRaceFlagged)
        assertFalse(base.copy(eventType = EventTypeDto(typeKey = "specialEvent")).toActivityOrNull()!!.isRaceFlagged)
        assertTrue(base.copy(eventType = EventTypeDto(typeKey = "RACE")).toActivityOrNull()!!.isRaceFlagged)
    }

    @Test
    fun legacyPayloadWithoutEventTypeStillDecodes() {
        val dto = json.decodeFromString(
            ActivityDto.serializer(),
            """{"activityId":5,"startTimeGMT":"2026-11-04 06:05:00","activityType":{"typeKey":"running"}}"""
        )
        assertEquals(null, dto.eventType)
        assertFalse(dto.toActivityOrNull()!!.isRaceFlagged)
    }

    @Test
    fun detailFixtureReadsEventTypeDto() {
        val detail = json.decodeFromString(ActivityDetailDto.serializer(), Fixtures.text("activity-detail.json"))
        assertEquals("training", detail.eventTypeDTO?.typeKey)
    }
}
