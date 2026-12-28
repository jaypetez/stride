package org.stride.core.shared.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.model.AthleteProfile as AppProfile
import org.stride.core.model.CheckInChange
import org.stride.core.model.CheckInOutcome
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.coach.IllnessKind
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.model.WorkoutType
import org.stride.core.science.plan.DisruptionChange
import org.stride.core.science.plan.HeldDays
import org.stride.core.science.plan.PainArea
import org.stride.core.science.plan.PainReport
import org.stride.core.science.plan.PainSeverity
import org.stride.core.science.plan.PlanGuardrailContext
import org.stride.core.science.plan.ReplanErrorCode
import org.stride.core.science.plan.isPlannedQuality
import org.stride.core.science.plan.validatePlan
import org.stride.core.shared.demo.DemoDataGenerator
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.metrics.PlanMatcher
import org.stride.core.shared.metrics.localDate
import org.stride.core.shared.today.CheckInAnswers
import org.stride.core.shared.today.heldTo
import org.stride.core.shared.today.lastHeldDay

/**
 * `plan-adapt.json` (IOS-047): the adaptive plan's decisions, Kotlin-generated (no TypeScript twin). A 10K plan built
 * from the demo season on 2026-12-10 meets the season as it stands on 2027-01-13, with a 10-day break (30 December to
 * 8 January) the runner is back from. The season's first session after it is not a run, so the break from running lasts
 * to 9 January (RVP-051). The cases run core:shared's [PlanAdapt] the way Android's `PlanAdaptation` does
 * (decide, "Re-plan now", the check-in, undo); the iOS facade replays them from the same stored rows, so the file is
 * the contract that both apps adapt the plan the same way.
 */
class PlanAdaptGoldenTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    private val built = assertIs<PlanBuildOutcome.Built>(
        PlanBuilder.build(PlanFixtures.requests.toMap().getValue("10K race with a goal time"), PlanFixtures.context())
    )
    private val plan: TrainingPlan = built.plan

    /** The state the app stores with a new plan: the guardrail context it passed, no log yet. */
    private val builtState = AdaptState(context = built.context)

    private fun state(s: AdaptState): String = json.encodeToString(AdaptState.serializer(), s)

    /** The stored rows on [TODAY]: the demo season with the break cut out, its progress matched by the sync. */
    private val rows: AdaptRows = run {
        val demo = DemoDataGenerator.generate(LocalDate.parse(TODAY))
        val activities = demo.activities.map { it.activity }.filter { it.localDate(TimeZone.UTC) !in BREAK_FROM..BREAK_TO }
        val matched = PlanMatcher(plan, activities, AppProfile(), LocalDate.parse(TODAY), TimeZone.UTC)
            .match(emptyList(), emptyList(), NOW)
        AdaptRows(
            activities = activities,
            profile = AppProfile(),
            entries = matched.entries,
            overrides = matched.overrides,
            // Every stored day: the engine keeps the lookback window, as Android's query does.
            wellness = demo.wellness.mapNotNull { w -> w.restingHr?.let { AdaptWellnessRow(w.date, it) } }
        )
    }

    private fun inputs(): AdaptInputs = PlanAdapt.inputs(plan, rows.sources(plan, TODAY, TimeZone.UTC), TODAY, NOW)

    private fun stored(s: AdaptState) = AdaptPlan(plan, s.context ?: PlanGuardrailContext(), s.adaptation)

    private fun request(s: AdaptState, kept: CheckInAnswers? = null): JsonObject = buildJsonObject {
        put("stateJson", state(s))
        put("rows", json.encodeToJsonElement(AdaptRows.serializer(), rows))
        put("today", TODAY)
        put("now", NOW)
        put("zone", "UTC")
        kept?.let { put("checkIns", it.stored) }
    }

    private fun case(name: String, fn: String, input: JsonObject, output: JsonElement) = buildJsonObject {
        put("name", name)
        put("fn", fn)
        put("input", input)
        put("output", output)
    }

    private fun planInput(s: AdaptState, extra: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
        put("plan", json.encodeToJsonElement(TrainingPlan.serializer(), plan))
        put("request", request(s))
        extra()
    }

    private fun change(c: AppliedAdaptation?): JsonElement =
        c?.let { json.encodeToJsonElement(AppliedAdaptation.serializer(), it) } ?: JsonNull

    private fun decideCase(name: String, s: AdaptState): JsonObject {
        val d = PlanAdapt.decide(stored(s), inputs(), null, TODAY)
        val next = d.next
        return case(
            name,
            "decide",
            planInput(s),
            buildJsonObject {
                put("plan", next?.let { json.encodeToJsonElement(TrainingPlan.serializer(), it.plan) } ?: JsonNull)
                put("state", json.encodeToJsonElement(AdaptState.serializer(), (next ?: stored(s)).copy(log = d.log).stateOver(stored(s))))
                put("logChanged", d.logChanged)
                put("applied", change(d.applied))
                put("pending", json.encodeToJsonElement(ListSerializer(String.serializer()), d.pending))
                put("halted", d.halted)
            }
        )
    }

    private fun replanCase(name: String, s: AdaptState, reason: String?): JsonObject {
        val m = PlanAdapt.replanNow(stored(s), inputs(), reason, TODAY)
        val output = when (m) {
            is ManualReplan.Replanned -> buildJsonObject {
                put("outcome", "replanned")
                put("plan", json.encodeToJsonElement(TrainingPlan.serializer(), m.next.plan))
                put("state", json.encodeToJsonElement(AdaptState.serializer(), m.next.stateOver(stored(s))))
                put("change", change(m.change))
            }

            is ManualReplan.Refused -> buildJsonObject {
                put("outcome", "refused")
                put("code", m.code?.let { json.encodeToJsonElement(ReplanErrorCode.serializer(), it) } ?: JsonNull)
            }

            ManualReplan.Legacy -> buildJsonObject { put("outcome", "legacy") }
        }
        return case(name, "replanNow", planInput(s) { put("reason", reason) }, output)
    }

    private fun checkInCase(symptom: CheckInSymptom): JsonObject {
        val s = builtState
        val o: CheckInOutcome = PlanAdapt.view(stored(s), inputs(), checkInNote(symptom), TODAY, NOW).toCheckInOutcome(symptom)
        return case(
            "check-in: ${symptom.name.lowercase()}",
            "checkIn",
            planInput(s) { put("symptom", symptom.name) },
            buildJsonObject {
                put("halted", o.halted)
                put("reasons", json.encodeToJsonElement(ListSerializer(String.serializer()), o.reasons))
                put(
                    "changes",
                    JsonArray(
                        o.changes.map { c: CheckInChange ->
                            json.encodeToJsonElement(DisruptionChange.serializer(), DisruptionChange(c.date, c.before, c.after, c.reason))
                        }
                    )
                )
                put("today", json.encodeToJsonElement(ListSerializer(String.serializer()), o.today))
            }
        )
    }

    /** The check-ins of today whose days an undo may not make harder (#1277). */
    private val fever = CheckInAnswers().ill(IllnessKind.SYSTEMIC, TODAY, at = 0)
    private val severePain = CheckInAnswers().sore(PainReport(PainArea.KNEE, PainSeverity.SEVERE, changesStride = false), TODAY)

    /** "Re-plan now" on the day of the [kept] answers, and what is stored after it. */
    private fun replannedUnder(kept: CheckInAnswers): AdaptPlan {
        val known = stored(builtState).heldTo(kept.lastHeldDay(TODAY))
        val m = PlanAdapt.replanNow(known, inputs(), null, TODAY, kept.heldDays(TODAY, plan))
        return assertIs<ManualReplan.Replanned>(m).next
    }

    private fun undoUnder(kept: CheckInAnswers, replanned: AdaptPlan): UndoDecision {
        val inputs = PlanAdapt.inputs(replanned.plan, rows.sources(replanned.plan, TODAY, TimeZone.UTC), TODAY, NOW)
        val known = replanned.heldTo(kept.lastHeldDay(TODAY))
        val held = kept.heldDays(TODAY, replanned.plan)
        return PlanAdapt.undo(known, stored(builtState), inputs, TODAY, held, kept.pain.on(TODAY, replanned.plan))
    }

    private val mildPain = CheckInAnswers().sore(PainReport(PainArea.KNEE, PainSeverity.MILD, changesStride = false), TODAY)

    private val moderatePain =
        CheckInAnswers().sore(PainReport(PainArea.KNEE, PainSeverity.MODERATE, changesStride = false), TODAY)

    /** [plan] with the next coming [type] run, on a day the answers hold, moved to a rest day after them, before any answer. */
    private fun movedAway(type: WorkoutType = WorkoutType.THRESHOLD): AdaptPlan {
        val days = plan.weeks.flatMap { it.days }.filter { it.date.orEmpty() > TODAY }
        val from = days.first { d -> d.sessions.any { it.type == type } }
        val until = (fever.heldDays(TODAY, plan) + severePain.heldDays(TODAY, plan)).maxOf { it.to }
        val to = days.first { d -> d.date.orEmpty() > until && d.sessions.all { it.type == WorkoutType.REST } }
        val moved = plan.copy(
            revision = 2,
            weeks = plan.weeks.map { w ->
                w.copy(
                    days = w.days.map { d ->
                        when (d.date) {
                            from.date -> d.copy(sessions = to.sessions.map { it.copy(date = d.date) })
                            to.date -> d.copy(sessions = from.sessions.map { it.copy(date = d.date) })
                            else -> d
                        }
                    }
                )
            }
        )
        val change = AppliedAdaptation("edit:$TODAY:2", AdaptationKind.MANUAL, TODAY, 2, listOf("Moved a run."))
        return AdaptPlan(moved, stored(builtState).context, AdaptationLog(lastChange = change))
    }

    private fun undoCase(name: String, kept: CheckInAnswers, replanned: AdaptPlan = replannedUnder(kept)): JsonObject {
        val u = undoUnder(kept, replanned)
        val next = u.next
        return case(
            name,
            "undo",
            buildJsonObject {
                put("plan", json.encodeToJsonElement(TrainingPlan.serializer(), replanned.plan))
                put("request", request(AdaptState(replanned.context, replanned.log), kept))
                put("previous", json.encodeToJsonElement(TrainingPlan.serializer(), plan))
                put("previousState", state(builtState))
            },
            buildJsonObject {
                put("plan", next?.let { json.encodeToJsonElement(TrainingPlan.serializer(), it.plan) } ?: JsonNull)
                if (next != null) put("state", json.encodeToJsonElement(AdaptState.serializer(), AdaptState(next.context, next.log)))
                put("reasons", json.encodeToJsonElement(ListSerializer(String.serializer()), u.reasons))
                put("daysHeld", JsonPrimitive(u.daysHeld))
            }
        )
    }

    /** Undoing a re-plan brings the plan back, but a day a check-in holds gets no more than it has now, and nothing hard. */
    @Test
    fun anUndoAddsNothingToAHeldDay() {
        fun TrainingPlan.minutes() = weeks.flatMap { it.days }
            .associate { d -> d.date.orEmpty() to d.sessions.sumOf { it.targetDurationSec ?: 0.0 } / 60 }
        for ((name, kept) in listOf("fever" to fever, "severe pain" to severePain)) {
            val held = kept.heldDays(TODAY, plan)
            fun isHeld(date: String) = date >= TODAY && held.any { date in it.from..it.to }
            val replanned = replannedUnder(kept)
            val undo = undoUnder(kept, replanned)
            assertTrue(undo.daysHeld, "$name: the plan is not as it was, and the app says so")
            val back = assertNotNull(undo.next, name).plan
            assertNotEquals(plan, back, "$name: the plan as it was saved asks more of a held day")
            val now = replanned.plan.minutes()
            for ((date, minutes) in back.minutes().filterKeys(::isHeld)) {
                assertTrue(minutes <= now.getValue(date) + 0.01, "$name: $date has $minutes min, not ${now[date]}")
            }
            val hard = back.weeks.flatMap { it.days }.filter { d -> isHeld(d.date.orEmpty()) && d.sessions.any(::isPlannedQuality) }
            assertEquals(emptyList(), hard.map { it.date }, name)
            assertTrue(validatePlan(back, assertNotNull(undoUnder(kept, replanned).next).context).valid, "$name: it can be saved")
        }
        val exact = undoUnder(CheckInAnswers(), replannedUnder(CheckInAnswers()))
        assertEquals(plan, exact.next?.plan, "without an answer it is exact")
        assertFalse(exact.daysHeld)
    }

    /** A move is undone whole or not at all: no run is lost between the two days, and none comes back onto a day that rests. */
    @Test
    fun aMoveIsUndoneWholeOrNotAtAll() {
        val hard = movedAway()
        val easy = movedAway(WorkoutType.EASY)
        val refused = listOf(
            Triple("a hard run, fever", hard, fever),
            Triple("a hard run, severe pain", hard, severePain),
            Triple("a hard run, mild pain", hard, mildPain),
            Triple("an easy run, fever", easy, fever),
            Triple("an easy run, severe pain", easy, severePain)
        )
        for ((name, moved, kept) in refused) {
            val stays = undoUnder(kept, moved)
            assertNull(stays.next, name)
            assertEquals(listOf("The days it changed are held to easier running or rest for now."), stays.reasons, name)
        }
        // Moderate pain rests today and tomorrow and allows easy running from the day after.
        val days = plan.weeks.flatMap { it.days }
        val tomorrow = days.first { it.date.orEmpty() > TODAY }.date.orEmpty()
        val run = days.first { d -> d.sessions.any { it.type == WorkoutType.EASY } }.sessions
        val runTomorrow = plan.copy(
            weeks = plan.weeks.map { w ->
                w.copy(
                    days = w.days.map { d ->
                        if (d.date == tomorrow) d.copy(sessions = run.map { it.copy(date = tomorrow) }) else d
                    }
                )
            }
        )
        val inputs = PlanAdapt.inputs(plan, rows.sources(plan, TODAY, TimeZone.UTC), TODAY, NOW)
        val previous = AdaptPlan(runTomorrow, stored(builtState).context)
        val kept = moderatePain.heldDays(TODAY, hard.plan)
        assertNull(PlanAdapt.undo(hard, previous, inputs, TODAY, kept, pain = null).next, "an easy run does not go back onto a rest day")
        val back = undoUnder(mildPain, easy)
        assertEquals(plan, back.next?.plan, "an easy run goes back onto a day that allows easy running")
        assertEquals(emptyList(), back.reasons)
        for (moved in listOf(hard, easy)) assertEquals(plan, undoUnder(CheckInAnswers(), moved).next?.plan, "without an answer")
    }

    /** A run left out on a held day stays out, and a long one is more than an eased day allows. */
    @Test
    fun aSkippedRunStaysOutWhileItsDayIsHeld() {
        val days = plan.weeks.flatMap { it.days }
        val rest = days.first { d -> d.date.orEmpty() > TODAY && d.sessions.all { it.type == WorkoutType.REST } }
        fun skipped(date: String): AdaptPlan = movedAway().let { moved ->
            val without = plan.weeks.map { w ->
                w.copy(days = w.days.map { d -> if (d.date == date) d.copy(sessions = rest.sessions.map { it.copy(date = date) }) else d })
            }
            moved.copy(plan = plan.copy(revision = 2, weeks = without))
        }
        val hard = days.first { d -> d.date.orEmpty() > TODAY && d.sessions.any { it.type == WorkoutType.THRESHOLD } }.date.orEmpty()
        assertNull(undoUnder(fever, skipped(hard)).next)
        val long = days.first { d -> d.date.orEmpty() > TODAY && d.sessions.any { it.type == WorkoutType.LONG } }.date.orEmpty()
        val inputs = PlanAdapt.inputs(plan, rows.sources(plan, TODAY, TimeZone.UTC), TODAY, NOW)
        val eased = listOf(HeldDays(long, long, stop = false))
        val stays = PlanAdapt.undo(skipped(long), stored(builtState), inputs, TODAY, eased, pain = null)
        assertNull(stays.next)
        assertEquals(1, stays.reasons.size)
    }

    @Test
    fun planAdaptGolden() {
        val adapted = PlanAdapt.decide(stored(builtState), inputs(), null, TODAY)
        val afterBreak = AdaptState(adapted.next?.context ?: builtState.context, adapted.log)
        val sameDay = AdaptState(builtState.context, AdaptationLog(lastAppliedOn = TODAY, checkedOn = TODAY))
        val undo = PlanAdapt.undo(stored(afterBreak), stored(builtState), inputs(), TODAY, emptyList(), pain = null).let { u ->
            val next = assertNotNull(u.next)
            assertEquals(afterBreak.adaptation?.afterUndo(), next.log)
            case(
                "undo a re-plan: the previous plan and context come back with the log",
                "undo",
                planInput(afterBreak) {
                    put("previous", json.encodeToJsonElement(TrainingPlan.serializer(), plan))
                    put("previousState", state(builtState))
                },
                buildJsonObject {
                    put("plan", json.encodeToJsonElement(TrainingPlan.serializer(), next.plan))
                    put("state", json.encodeToJsonElement(AdaptState.serializer(), AdaptState(next.context, next.log)))
                    put("reasons", json.encodeToJsonElement(ListSerializer(String.serializer()), u.reasons))
                    put("daysHeld", JsonPrimitive(u.daysHeld))
                }
            )
        }
        val cases = listOf(
            decideCase("back from a 10-day break: eased, though a run already done is now over its share of the week", builtState),
            decideCase("the break waits for tomorrow after a re-plan today", sameDay),
            decideCase("the loop runs again the same day: the log is unchanged", afterBreak),
            replanCase("re-plan now with a reason", builtState, "Back from a cold"),
            replanCase("re-plan now without a reason", afterBreak, null),
            undo,
            undoCase("undo a re-plan during a fever: no held day gets longer or hard again", fever),
            undoCase("undo a re-plan with severe pain: no held day gets longer or hard again", severePain),
            undoCase("undo a move during a fever: the run may not go back, so the plan stays", fever, movedAway()),
            undoCase("undo a move with severe pain: the run may not go back, so the plan stays", severePain, movedAway()),
            undoCase("undo a move of an easy run with mild pain: its day allows easy running", mildPain, movedAway(WorkoutType.EASY))
        ) + CheckInSymptom.entries.map(::checkInCase)
        checkKotlinGolden(
            "plan-adapt.json",
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared PlanAdaptGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "The adaptive plan (IOS-047, PLAN-063/064): a 10K plan built from the demo season on 2026-12-10 " +
                                "meets the season on $TODAY with a break from $BREAK_FROM to $BREAK_TO. PlanAdapt decides the " +
                                "automatic re-plan (at most one a day), \"Re-plan now\", the read-only check-in and the undo."
                        )
                    }
                )
                put("cases", JsonArray(cases))
            }
        )
    }

    /** What the loop and "Re-plan now" replace stays in the plan's history, also when only the log is saved. */
    @Test
    fun aReplacedChangeStaysInTheHistory() {
        val adapted = PlanAdapt.decide(stored(builtState), inputs(), null, TODAY)
        val broken = assertNotNull(adapted.applied)
        val afterBreak = AdaptState(adapted.next?.context, adapted.log)
        val again = assertIs<ManualReplan.Replanned>(PlanAdapt.replanNow(stored(afterBreak), inputs(), null, TODAY))
        val replanned = again.next.stateOver(stored(afterBreak))
        assertEquals(listOf(broken), replanned.adaptation?.history)

        // An edit of an earlier day, then the break.
        val edit = again.change.copy(key = "edit:2026-12-20:2", date = "2026-12-20")
        val edited = stored(AdaptState(builtState.context, AdaptationLog(lastChange = edit)))
        val d = PlanAdapt.decide(edited, inputs(), null, TODAY)
        assertEquals(broken.key, d.applied?.key)
        assertEquals(listOf(edit), assertNotNull(d.next).copy(log = d.log).stateOver(edited).adaptation?.history)
        assertNull(edited.copy(log = null).stateOver(edited).adaptation)
        assertEquals(edited.log, edited.stateOver(edited).adaptation, "the same change is not its own history")
    }

    private companion object {
        const val TODAY = "2027-01-13"
        const val NOW = "2027-01-13T12:00:00Z"
        const val BREAK_FROM = "2026-12-30"
        const val BREAK_TO = "2027-01-08"
    }
}
