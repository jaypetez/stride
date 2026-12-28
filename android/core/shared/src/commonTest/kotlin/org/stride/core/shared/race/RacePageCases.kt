package org.stride.core.shared.race

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.util.DateKeys
import org.stride.core.shared.fuel.FuelLogEntry
import org.stride.core.shared.plan.AdaptState
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.CheckInStep
import org.stride.core.shared.today.DayGoldenCases
import org.stride.core.shared.today.DayReader
import org.stride.core.shared.today.DayRequest
import org.stride.core.shared.today.DaySession

/** The days race-hub.json and race-pages.json are about, over the rows of `today-day.json`'s fixture. */
internal class RacePageCases {
    val days = DayGoldenCases()
    val race = days.raceDay
    val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    fun around(n: Int) = DateKeys.addDays(race, n)

    fun ill(symptom: IllnessKind, on: String) = CheckInStep(on, CheckInStep.Act.ILLNESS, symptom = symptom)

    fun sore(severity: PainSeverity, on: String) = days.sore(severity).copy(today = on)

    /** One page: the day, what was answered and what the runner entered. */
    data class Case(
        val today: String,
        val steps: List<CheckInStep> = emptyList(),
        val racePlan: RacePlanInputs? = null,
        val entries: RaceEntries = RaceEntries(hasHealthFlags = false),
        val imperial: Boolean = false,
        val plan: Boolean = true,
        /** The phone's zone, for a day that is not UTC's. */
        val zone: String = "UTC",
        /** The instant; null: seven in the morning of [today], also in a copy for another day. */
        val at: String? = null
    ) {
        val now: String get() = at ?: "${today}T07:00:00Z"
    }

    val entered = RacePlanInputs(race)
    val finished = entered.copy(outcome = RaceOutcome.FINISHED)
    val logged = RaceEntries(
        hasHealthFlags = false,
        fuelLog = listOf(FuelLogEntry("a", days.day(-4), 110.0, 60.0, 55.0, StomachComfort.GOOD))
    )

    /** The kinds of day the race page can be on. */
    val cases: Map<String, Case> = mapOf(
        "weeks before the race" to Case(DayGoldenCases.DAY),
        "weeks before the race, in miles, with fuel logged" to Case(DayGoldenCases.DAY, entries = logged, imperial = true),
        "race week with the splits saved and a warm forecast" to
            Case(around(-3), racePlan = entered.copy(splitsReady = true, conditions = ExpectedConditions(22.0, 15.0))),
        "race day" to Case(race),
        "a fever that ends before the race" to Case(DayGoldenCases.DAY, listOf(ill(IllnessKind.SYSTEMIC, DayGoldenCases.DAY))),
        "a fever that reaches the race" to Case(around(-1), listOf(ill(IllnessKind.SYSTEMIC, around(-2)))),
        "a head cold on race morning" to Case(race, listOf(ill(IllnessKind.ABOVE_NECK, race))),
        "pain that reaches the race" to Case(around(-1), listOf(sore(PainSeverity.SEVERE, around(-2)))),
        "a cardiac sign" to Case(around(-5), listOf(ill(IllnessKind.CARDIAC, around(-20)))),
        "an answer that cannot be read" to
            Case(around(-5), listOf(CheckInStep(around(-5), CheckInStep.Act.DAMAGED, stored = "not a check-in"))),
        "after the race, not asked yet" to Case(around(1)),
        "after a finish" to Case(around(2), racePlan = finished),
        "after a finish, with a fever" to
            Case(around(3), listOf(ill(IllnessKind.SYSTEMIC, around(3))), racePlan = finished),
        "after a finish, with a cardiac sign" to
            Case(around(3), listOf(ill(IllnessKind.CARDIAC, around(3))), racePlan = finished),
        "after a finish, without the gentle days" to Case(around(2), racePlan = finished.copy(recoveryWanted = false)),
        "a race finished today" to Case(race, racePlan = finished),
        "a race that was not finished" to Case(around(1), racePlan = entered.copy(outcome = RaceOutcome.NOT_FINISHED)),
        "a race that was not started" to Case(around(1), racePlan = entered.copy(outcome = RaceOutcome.NOT_STARTED)),
        "no plan" to Case(DayGoldenCases.DAY, plan = false)
    )

    fun read(c: Case, plan: TrainingPlan? = days.plan.takeIf { c.plan }): DayReader {
        val answers = CheckInAnswers.read(days.kept(c.steps).stored)
        return DayReader(c.today, plan, answers, c.imperial) {
            val request = DayRequest(days.stateJson, days.rows, c.today, c.now, c.zone, c.racePlan)
            DaySession(request, AdaptState(), plan, answers, c.imperial)
        }
    }

    /** [c] as a golden's `input`. */
    fun input(c: Case): JsonObject = buildJsonObject {
        put("today", c.today)
        put("steps", JsonArray(c.steps.map { json.encodeToJsonElement(CheckInStep.serializer(), it) }))
        c.racePlan?.let { put("racePlan", json.encodeToJsonElement(RacePlanInputs.serializer(), it)) }
        put("entries", json.encodeToJsonElement(RaceEntries.serializer(), c.entries))
        put("imperial", c.imperial)
        put("plan", c.plan)
        put("zone", c.zone)
        put("now", c.now)
    }
}
