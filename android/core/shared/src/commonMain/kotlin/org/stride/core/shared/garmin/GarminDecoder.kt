package org.stride.core.shared.garmin

import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import org.stride.core.model.Activity
import org.stride.core.model.DailyWellness

/** One page of the activity search: the activities that decoded, and how many items the page held. */
class GarminActivityPage(
    val activities: List<Activity>,
    /** Items on the page, decoded or not: a page shorter than the page size is the last one. */
    val itemCount: Int,
    /** Items skipped as malformed or without a usable start time (AUD-028). */
    val skipped: Int
)

/** Every wellness day merged from the bodies that decoded, and the endpoints whose bodies were skipped. */
class GarminWellness(val days: List<DailyWellness>, val skipped: List<String>)

/**
 * Decodes Garmin Personal API response bodies into the shared core:model types, with the same lenient settings on
 * Android (core:garmin) and iOS (the StrideEngine facade, IOS-030). Pure: no I/O, no logging, nothing secret.
 */
object GarminDecoder {
    /** Lenient: Garmin's live API differs from its schema in places (docs/garmin/personal-api.md). */
    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        explicitNulls = false
    }

    /**
     * An activity search page (a JSON array), decoded item by item: one malformed activity is skipped, not the whole
     * page (AUD-028). A blank body is an empty page; a body that is not an array throws.
     */
    fun activityPage(body: String): GarminActivityPage {
        if (body.isBlank()) return GarminActivityPage(emptyList(), 0, 0)
        val items = json.decodeFromString(JsonArray.serializer(), body)
        val activities = items.mapNotNull(::activityOrNull)
        return GarminActivityPage(activities, items.size, items.size - activities.size)
    }

    /** One list item to an [Activity], or null when it is malformed or has no usable start time. */
    fun activityOrNull(element: JsonElement): Activity? = try {
        json.decodeFromJsonElement(ActivityDto.serializer(), element).toActivityOrNull()
    } catch (_: IllegalArgumentException) {
        // SerializationException is an IllegalArgumentException.
        null
    }

    /**
     * The detail endpoint's body to an [Activity] with its IANA zone; null without a usable start time. Throws when
     * the body is malformed.
     */
    fun activityDetail(body: String): Activity? = json.decodeFromString(ActivityDetailDto.serializer(), body).toActivityOrNull()

    /**
     * Merges the wellness endpoints' bodies (one per date window and endpoint, as fetched) into one day per date.
     * Wellness is optional enrichment: a blank body adds nothing and a body that does not decode is skipped and named
     * in [GarminWellness.skipped], never thrown, so one odd endpoint cannot lose the rest (as core:garmin does).
     */
    fun wellness(
        dailies: List<String>,
        sleeps: List<String>,
        hrv: List<String>,
        stress: List<String>,
        weights: List<String>
    ): GarminWellness {
        val skipped = mutableListOf<String>()
        fun <T> all(name: String, bodies: List<String>, strategy: DeserializationStrategy<T>): List<T> = bodies.mapNotNull { body ->
            if (body.isBlank()) {
                null
            } else {
                try {
                    json.decodeFromString(strategy, body)
                } catch (_: IllegalArgumentException) {
                    skipped += name
                    null
                }
            }
        }
        val days = mergeWellness(
            dailies = all("daily summaries", dailies, DailiesEnvelope.serializer()).flatMap { it.data },
            sleeps = all("sleep", sleeps, ListSerializer(SleepDto.serializer())).flatten(),
            hrv = all("hrv", hrv, HrvEnvelope.serializer()).flatMap { it.hrvSummaries },
            stress = all("stress", stress, ListSerializer(StressDayDto.serializer())).flatten(),
            weights = all("weight", weights, WeightEnvelope.serializer()).flatMap { it.dailyWeightSummaries }
        )
        return GarminWellness(days, skipped)
    }
}
