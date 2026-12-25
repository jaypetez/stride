package org.stride.feature.plan

import org.stride.core.ui.Format

private val ISO_DATE = Regex("""\d{4}-\d{2}-\d{2}""")
private val CITATION = Regex("""\s*\((?:[^()]*, )?DRF4[^()]*\)""")
private val DEFERRAL = Regex("""\s*\(deferral \d+ of \d+\)""")
private val SENTENCE_VDOT = Regex("""(^|[.:] )VDOT\b""")

/**
 * The adaptation loop's reasons are stored sentences written for the coach's log: dates as `2026-11-14`, book
 * references and "VDOT". This says the same with the app's own words and leaves every number alone.
 */
internal fun plainWords(reason: String): String = reason
    .replace(CITATION, "")
    .replace(DEFERRAL, "")
    .replace(ISO_DATE) { m -> runCatching { Format.day(m.value) }.getOrDefault(m.value) }
    .replace(SENTENCE_VDOT, "$1Your fitness score")
    .replace(Regex("""\bVDOT (?=\d)"""), "a fitness score of ")
    .replace("training VDOT", "fitness score")
    .replace("VDOT", "your fitness score")
    .replace("the plan's guardrails", "the plan's safety limits")
    .replace("deload week", "lighter week")
