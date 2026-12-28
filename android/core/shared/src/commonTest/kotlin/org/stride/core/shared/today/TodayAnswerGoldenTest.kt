package org.stride.core.shared.today

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.stride.core.shared.golden.checkKotlinGolden
import org.stride.core.shared.metrics.SyncRecomputeGolden
import org.stride.core.shared.readiness.SessionChange

/**
 * Writes and checks contracts/science-golden/today-answer.json (RVP-020): Today's one answer and its week, in both
 * units, for every kind of day. today-screen.json keeps the fields that were there before.
 */
class TodayAnswerGoldenTest {
    /** The demo season and every made-up day. */
    private fun days(): List<TodayAnswerScenarios.Day> {
        val session = TodayGolden.session()
        val demo = TodayAnswerScenarios.Day(
            "the demo season with its plan",
            todayAnswer(session.data, session.planProgress(), null, imperial = false).kind,
            session.data,
            session.planProgress(),
            plan = SyncRecomputeGolden.plan
        )
        return listOf(demo) + TodayAnswerScenarios.days()
    }

    @Test
    fun todayAnswerGolden() {
        val days = days()
        assertEquals(TodayAnswerKind.entries.toSet(), days.map { it.kind }.toSet(), "every kind of day has a case")
        val cases = days.map { d ->
            buildJsonObject {
                put("name", d.name)
                put("fn", "todayAnswer")
                put(
                    "input",
                    buildJsonObject {
                        put("today", d.data.today)
                        put("sessions", texts(d.data.plan?.todaySessions.orEmpty().map { it.title }))
                        put("suggestion", d.data.nextWorkout?.title)
                        put("hasPlan", d.data.hasPlan)
                        val done = d.progress?.entries.orEmpty().filter { it.date == d.data.today }
                        put("progress", texts(done.map { "${it.index} ${it.status.name}" }))
                    }
                )
                put(
                    "output",
                    buildJsonObject {
                        put("metric", output(d, imperial = false))
                        put("imperial", output(d, imperial = true))
                    }
                )
            }
        }
        checkKotlinGolden(
            FILE,
            buildJsonObject {
                put(
                    "meta",
                    buildJsonObject {
                        put("generator", "android/core/shared TodayAnswerGoldenTest (Kotlin; no TypeScript twin)")
                        put("update", "./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true")
                        put(
                            "description",
                            "Today's one answer (RVP-020), its session, the change a rule made, and the week beside it, as " +
                                "text in both units, for every kind of day."
                        )
                    }
                )
                put("cases", JsonArray(cases))
            }
        )
    }

    private fun output(d: TodayAnswerScenarios.Day, imperial: Boolean): JsonObject {
        val answer = todayAnswer(d.data, d.progress, d.change, imperial)
        assertEquals(d.kind, answer.kind, d.name)
        return buildJsonObject {
            put("kind", answer.kind.name)
            put("date", answer.date)
            put("session", answer.session?.let(::session) ?: JsonNull)
            put("others", JsonArray(answer.others.map(::session)))
            put("change", answer.change?.let(::change) ?: JsonNull)
            put("messages", texts(answer.messages))
            put("why", answer.why)
            put("week", week(todayWeek(d.data, answer, d.plan, d.progress, imperial)))
        }
    }

    private fun session(s: TodaySessionView): JsonElement = buildJsonObject {
        put("index", s.index)
        put("title", s.title)
        put("number", s.number)
        put("unit", s.unit)
        put("durationText", s.durationText)
        put("paceText", s.paceText)
        put("workText", s.workText)
        put("description", s.description)
        put(
            "steps",
            buildJsonArray {
                for (step in s.steps) {
                    add(
                        buildJsonObject {
                            put("zone", step.zone)
                            put("weight", step.weight)
                            put("intensity", step.intensity)
                            put("isWork", step.isWork)
                        }
                    )
                }
            }
        )
        put("isHard", s.isHard)
        put("done", s.done)
        put("skipped", s.skipped)
        put("runId", s.runId)
    }

    private fun change(c: SessionChange): JsonElement = buildJsonObject {
        put("kind", c.kind.name)
        put("word", c.word)
        put("sentence", c.sentence)
        put("planned", c.planned)
        put("today", c.today)
        put("movedTo", c.movedTo)
        put("byReadiness", c.byReadiness)
    }

    private fun week(w: TodayWeekProgress): JsonElement = buildJsonObject {
        put("weekNumber", w.weekNumber)
        put("weekCount", w.weekCount)
        put("doneText", w.doneText)
        put("plannedText", w.plannedText)
        put("fraction", w.fraction)
        put("lastWeekText", w.lastWeekText)
        put("days", texts(w.days.map { "${it.date} ${it.mark}${if (it.isToday) " today" else ""}${if (it.isHard) " hard" else ""}" }))
    }

    private fun texts(values: List<String>) = JsonArray(values.map(::JsonPrimitive))

    private companion object {
        const val FILE = "today-answer.json"
    }
}
