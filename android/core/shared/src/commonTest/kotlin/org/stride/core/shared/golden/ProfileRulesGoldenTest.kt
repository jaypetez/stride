package org.stride.core.shared.golden

import kotlin.test.Test
import kotlinx.datetime.LocalDate
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.AthleteProfile
import org.stride.core.model.RaceGoal
import org.stride.core.model.Sex
import org.stride.core.model.UnitSystem
import org.stride.core.shared.profile.ProfileEntry
import org.stride.core.shared.profile.ProfileError
import org.stride.core.shared.profile.ProfileField
import org.stride.core.shared.profile.ProfileRaceDistance
import org.stride.core.shared.profile.ProfileRules

/**
 * `profile-rules.json` (IOS-040): the profile form's rules both apps run, so the iOS facade's bridge tests replay
 * exactly what Android's form checks. Same `{ meta, cases }` shape as [SharedGoldenTest].
 */
class ProfileRulesGoldenTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    /** The stored profile format (Android's UserPreferences): defaults left out. */
    private val stored = Json { ignoreUnknownKeys = true }

    private val today = "2026-11-01"
    private val ada = ProfileEntry(name = " Ada ", birthYear = "1990", sex = Sex.FEMALE, unitSystem = UnitSystem.IMPERIAL)

    private fun case(name: String, fn: String, input: JsonObject, output: JsonElement) = buildJsonObject {
        put("name", name)
        put("fn", fn)
        put("input", input)
        put("output", output)
    }

    private fun check(name: String, entry: ProfileEntry, base: AthleteProfile? = null): JsonObject {
        val result = ProfileRules.check(entry, LocalDate.parse(today), base ?: AthleteProfile())
        val input = buildJsonObject {
            put("entry", json.encodeToJsonElement(ProfileEntry.serializer(), entry))
            put("today", today)
            put("base", base?.let { JsonPrimitive(stored.encodeToString(AthleteProfile.serializer(), it)) } ?: JsonNull)
        }
        val output = buildJsonObject {
            put("errors", json.encodeToJsonElement(ListSerializer(ProfileError.serializer()), result.errors))
            put(
                "profile",
                result.profile?.let { JsonPrimitive(stored.encodeToString(AthleteProfile.serializer(), it)) } ?: JsonNull
            )
        }
        return case(name, "ProfileRules.check", input, output)
    }

    private fun digits(text: String, field: ProfileField) = case(
        "$field keeps the digits of \"$text\"",
        "ProfileRules.digits",
        buildJsonObject {
            put("text", text)
            put("field", field.name)
        },
        JsonPrimitive(ProfileRules.digits(text, field))
    )

    @Test
    fun profileRulesGolden() {
        val base = AthleteProfile(
            name = "Ada",
            birthYear = 1990,
            maxHr = 190,
            thresholdPaceSecPerKm = 255.0,
            raceGoal = RaceGoal(10_000.0, "2026-12-01", targetTimeSec = 2700.0)
        )
        val cases = listOf(
            check("a minimal profile", ada),
            check("an empty form", ProfileEntry()),
            check("a name over 40 characters", ada.copy(name = "a".repeat(41))),
            check("too young", ada.copy(birthYear = "2014")),
            check("the youngest age", ada.copy(birthYear = "2013")),
            check("too old", ada.copy(birthYear = "1925")),
            check("heart rates out of range", ada.copy(maxHr = "300", restingHr = "5", thresholdHr = "99")),
            check("threshold and resting not below max", ada.copy(maxHr = "180", restingHr = "180", thresholdHr = "185")),
            check("every heart rate", ada.copy(maxHr = "190", restingHr = "48", thresholdHr = "172")),
            check("a race goal without a date", ada.copy(raceDistance = ProfileRaceDistance.TEN_K)),
            check("a race goal in the past", ada.copy(raceDistance = ProfileRaceDistance.TEN_K, raceDate = LocalDate(2026, 10, 31))),
            check("a race goal today", ada.copy(raceDistance = ProfileRaceDistance.TEN_K, raceDate = LocalDate(2026, 11, 1))),
            check("a half marathon goal", ada.copy(raceDistance = ProfileRaceDistance.HALF, raceDate = LocalDate(2027, 1, 10))),
            check("editing keeps what the form does not show", ProfileRules.entry(base), base),
            check(
                "a new distance drops the old target time",
                ProfileRules.entry(base).copy(raceDistance = ProfileRaceDistance.MARATHON),
                base
            ),
            digits(" 19a90 7", ProfileField.BIRTH_YEAR),
            digits("1857", ProfileField.MAX_HR),
            case(
                "the offered race distances",
                "ProfileRaceDistance",
                buildJsonObject {},
                JsonArray(
                    ProfileRaceDistance.entries.map {
                        buildJsonObject {
                            put("key", it.key)
                            put("metres", it.metres)
                        }
                    }
                )
            )
        )
        checkKotlinGolden(
            "profile-rules.json",
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared ProfileRulesGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "The profile form's rules (MVP-013, IOS-040) Android's form and iOS onboarding share: each " +
                                "check's errors in form order and the stored profile JSON (Android's UserPreferences " +
                                "format) when there are none; what number fields keep as they are typed; the race-goal " +
                                "distances."
                        )
                    }
                )
                put("cases", JsonArray(cases))
            }
        )
    }
}
