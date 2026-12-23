package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.stride.core.science.model.RepeatStep
import org.stride.core.science.model.SimpleStep
import org.stride.core.science.model.StepIntensity
import org.stride.core.science.model.StepKind
import org.stride.core.science.model.StepPaceRange
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.science.model.WorkoutType
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.golden.readGoldenText

/**
 * `watch-workouts.json` (IOS-091): every workout of `workouts.json` (core:science's Daniels library, TS-pinned) as an
 * Apple Watch workout, the sessions that take a fallback, and the coming week of plans the builder makes from the demo
 * season. Kotlin-generated; the iOS facade replays every case and the app builds a WorkoutKit `CustomWorkout` from each.
 */
class WatchWorkoutGoldenTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private fun plan(name: String): TrainingPlan {
        val request = PlanFixtures.requests.toMap().getValue(name)
        return assertIs<PlanBuildOutcome.Built>(PlanBuilder.build(request, PlanFixtures.context())).plan
    }

    /** Every `danielsWorkout` output of workouts.json, by case name. */
    private fun library(): List<Pair<String, WorkoutSuggestion>> {
        val root = json.parseToJsonElement(readGoldenText("workouts.json")).jsonObject
        return root.getValue("cases").jsonArray.map { it.jsonObject }
            .filter { it.getValue("fn").jsonPrimitive.content == "danielsWorkout" }
            .map { case ->
                val session = json.decodeFromJsonElement(WorkoutSuggestion.serializer(), case.getValue("output"))
                case.getValue("name").jsonPrimitive.content to session
            }
    }

    private fun session(type: WorkoutType, title: String, vararg steps: org.stride.core.science.model.WorkoutStep) =
        WorkoutSuggestion(
            type = type,
            title = title,
            description = title,
            rationale = "",
            targetDistanceM = 8000.0,
            targetDurationSec = 2400.0,
            targetPaceSecPerKm = 300.0,
            steps = steps.toList().ifEmpty { null }
        )

    private val band = StepPaceRange(fastSecPerKm = 240.0, slowSecPerKm = 250.0)
    private val easy = StepPaceRange(fastSecPerKm = 300.0, slowSecPerKm = 340.0)

    /** Sessions outside the library: no workout, no steps, the race, and every fallback. */
    private fun shapes(): List<Pair<String, WorkoutSuggestion>> = listOf(
        "rest day" to session(WorkoutType.REST, "Rest"),
        "cross-training" to session(WorkoutType.CROSS_TRAINING, "Cross-training"),
        "easy run without steps" to session(WorkoutType.EASY, "Easy run (40 min)"),
        "long run without steps or a time" to session(WorkoutType.LONG, "Long run").copy(targetDurationSec = null),
        "race" to session(WorkoutType.RACE, "Race (23 min)").copy(targetDistanceM = 5000.0, targetPaceSecPerKm = 278.0),
        "race without a distance or pace" to session(WorkoutType.RACE, "Race")
            .copy(targetDistanceM = null, targetDurationSec = null, targetPaceSecPerKm = null),
        "a step without a distance or time" to session(
            WorkoutType.THRESHOLD,
            "T by feel",
            SimpleStep(StepKind.WARMUP, StepIntensity.E, durationSec = 600.0, paceRange = easy),
            SimpleStep(StepKind.WORK, StepIntensity.T, paceRange = band),
            SimpleStep(StepKind.COOLDOWN, StepIntensity.E, durationSec = 600.0, paceRange = easy)
        ),
        "two warm-ups and a cool-down in the middle" to session(
            WorkoutType.INTERVAL,
            "Mixed shapes",
            SimpleStep(StepKind.WARMUP, StepIntensity.E, distanceM = 2000.0, paceRange = easy),
            SimpleStep(StepKind.WARMUP, StepIntensity.E, durationSec = 300.0),
            RepeatStep(
                3,
                listOf(
                    SimpleStep(StepKind.WORK, StepIntensity.I, distanceM = 1000.0, paceRange = band),
                    SimpleStep(StepKind.RECOVERY, StepIntensity.JOG, durationSec = 180.0)
                )
            ),
            SimpleStep(StepKind.COOLDOWN, StepIntensity.E, durationSec = 300.0, paceRange = easy),
            SimpleStep(StepKind.STEADY, StepIntensity.M, distanceM = 3000.0, paceRange = band)
        )
    )

    private fun workoutCase(name: String, session: WorkoutSuggestion): JsonObject = buildJsonObject {
        put("name", name)
        put("fn", "watchWorkout")
        put("input", buildJsonObject { put("session", json.encodeToJsonElement(WorkoutSuggestion.serializer(), session)) })
        val workout = WatchWorkouts.workout(session)
        put("output", workout?.let { json.encodeToJsonElement(WatchWorkoutPlan.serializer(), it) } ?: JsonNull)
    }

    private fun weekCase(name: String, plan: TrainingPlan, today: String): JsonObject = buildJsonObject {
        put("name", name)
        put("fn", "watchWeek")
        put(
            "input",
            buildJsonObject {
                put("plan", json.encodeToJsonElement(TrainingPlan.serializer(), plan))
                put("today", today)
            }
        )
        put("output", json.encodeToJsonElement(ListSerializer(WatchSession.serializer()), WatchWorkouts.week(plan, today)))
    }

    @Test
    fun watchWorkoutsGolden() {
        val fiveK = plan("5K race in 9 weeks")
        val cases: List<JsonElement> = library().map { (name, s) -> workoutCase(name, s) } +
            shapes().map { (name, s) -> workoutCase(name, s) } +
            listOf(
                weekCase("5K plan, the week of 5 January", fiveK, "2027-01-05"),
                weekCase("5K plan, race week", fiveK, "2027-02-10"),
                weekCase("5K plan, after the race", fiveK, "2027-03-01")
            )
        checkKotlinGolden(
            "watch-workouts.json",
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared WatchWorkoutGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "Apple Watch workouts (IOS-091): WatchWorkouts.workout for every danielsWorkout of workouts.json and " +
                                "the fallback shapes, and WatchWorkouts.week for plans the builder makes from the demo season."
                        )
                    }
                )
                put("cases", JsonArray(cases))
            }
        )
    }

    @Test
    fun everyLibraryWorkoutMapsWithoutAFallback() {
        val library = library()
        assertTrue(library.size >= 80)
        for ((name, session) in library) {
            val workout = assertNotNull(WatchWorkouts.workout(session), name)
            assertTrue(workout.fallbacks.isEmpty(), "$name: ${workout.fallbacks}")
            assertTrue(workout.blocks.isNotEmpty(), name)
            assertEquals(session.title, workout.displayName)
            // Every step the runner runs is on the watch, as often as planned.
            val planned = session.steps.orEmpty().sumOf { if (it is RepeatStep) it.repeat * it.steps.size else 1 }
            val sent = workout.blocks.sumOf { it.iterations * it.steps.size } +
                listOfNotNull(workout.warmup, workout.cooldown).size
            assertEquals(planned, sent, name)
        }
    }

    @Test
    fun paceBandsBecomeSpeedRanges() {
        val workout = assertNotNull(WatchWorkouts.workout(shapes().toMap().getValue("a step without a distance or time")))
        val warmup = assertNotNull(workout.warmup)
        assertEquals(WatchGoal.TIME, warmup.goal)
        assertEquals(1000.0 / 340.0, warmup.speedLowMps)
        assertEquals(1000.0 / 300.0, warmup.speedHighMps)
        val work = workout.blocks.single().steps.single()
        assertEquals(WatchGoal.OPEN, work.step.goal)
        assertEquals(listOf(WatchFallback(WatchFallbackReason.OPEN_GOAL, 2)), workout.fallbacks)
    }

    @Test
    fun aSinglePaceIsATargetSpeed() {
        val m = assertNotNull(WatchWorkouts.workout(library().toMap().getValue("M-A1 at VDOT 50")))
        val work = m.blocks.single().steps.single().step
        assertEquals(1000.0 / 271.0, work.speedTargetMps)
        assertNull(work.speedLowMps)
        assertNull(work.speedHighMps)
        val race = assertNotNull(WatchWorkouts.workout(shapes().toMap().getValue("race"))).blocks.single().steps.single()
        assertEquals(1000.0 / 278.0, race.step.speedTargetMps)
        assertNull(race.step.speedLowMps)
    }

    @Test
    fun extraWarmupsAndCooldownsRunAsWork() {
        val workout = assertNotNull(WatchWorkouts.workout(shapes().toMap().getValue("two warm-ups and a cool-down in the middle")))
        assertEquals(WatchGoal.DISTANCE, workout.warmup?.goal)
        assertNull(workout.cooldown, "the last step is not a cool-down")
        assertEquals(listOf(1, 3, 1), workout.blocks.map { it.iterations })
        assertEquals(listOf(WatchPurpose.WORK, WatchPurpose.RECOVERY), workout.blocks[1].steps.map { it.purpose })
        assertEquals(
            listOf(WatchFallback(WatchFallbackReason.WARMUP_AS_WORK, 2), WatchFallback(WatchFallbackReason.COOLDOWN_AS_WORK, 4)),
            workout.fallbacks
        )
    }

    @Test
    fun theWeekIsSevenDaysFromToday() {
        val plan = plan("5K race in 9 weeks")
        val week = WatchWorkouts.week(plan, "2027-01-05")
        assertTrue(week.isNotEmpty())
        assertTrue(week.all { it.date >= "2027-01-05" && it.date <= "2027-01-11" })
        assertTrue(week.all { it.key.startsWith("${it.date}.") })
        assertEquals(week.map { it.key }.distinct(), week.map { it.key })
        val first = week.first()
        assertEquals(first.date, "${first.year}-${first.month.toString().padStart(2, '0')}-${first.day.toString().padStart(2, '0')}")
        assertTrue(WatchWorkouts.week(plan, "2027-03-01").isEmpty(), "nothing after the race")
        assertEquals("null", WatchWorkouts.workoutJson(session(WorkoutType.REST, "Rest")))
        assertTrue(WatchWorkouts.weekJson(plan, "2027-01-05").startsWith("[{\"key\":"))
    }
}
