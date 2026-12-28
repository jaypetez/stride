package org.stride.core.shared.plan

import kotlinx.serialization.Serializable

/** What changed the plan, for the screens: the change worth showing first, what waits, and what is history. */
@Serializable
data class PlanChanges(
    /** The change behind the current revision while it is worth showing first ([isNews]); null once it is [history]. */
    val news: AppliedAdaptation?,
    /** The changes that are not [news] any more, newest first. */
    val history: List<AppliedAdaptation>,
    /** What waits for a later day, as sentences. */
    val pending: List<String>,
    /** The last change may still be undone, when a revision before it is kept: undoing an older one would bring back days that are over. */
    val mayUndo: Boolean,
    /** Days ahead whose run the athlete moved: a rebuild puts these back where the plan wants them. */
    val movedDays: List<String>,
    /** The keys of the changes among these that worked the days ahead out again ([AppliedAdaptation.rebuilt]). */
    val rebuilt: List<String>
) {
    /** The same with every reason in the app's own words ([plainReason]). */
    fun inPlainWords(): PlanChanges = copy(
        news = news?.inPlainWords(),
        history = history.map { it.inPlainWords() },
        pending = pending.map { plainReason(it) }
    )

    private fun AppliedAdaptation.inPlainWords() = copy(
        reasons = reasons.map { plainReason(it) },
        changes = changes.map { it.copy(reason = plainReason(it.reason)) }
    )
}

/** What this log says of a plan that starts on [planStart], on [today]. */
fun AdaptationLog?.changes(planStart: String, today: String): PlanChanges {
    val last = this?.lastChange
    val news = last?.takeIf { it.isNews(planStart, today) }
    val history = listOfNotNull(last.takeIf { news == null }) + this?.history.orEmpty()
    return PlanChanges(
        news = news,
        history = history,
        pending = this?.pending.orEmpty(),
        mayUndo = news == last,
        movedDays = this?.movedFrom(today).orEmpty(),
        rebuilt = (listOfNotNull(news) + history).filter { it.rebuilt }.map { it.key }
    )
}

private val ISO_DATE = Regex("""\d{4}-\d{2}-\d{2}""")
private val CITATION = Regex("""\s*\((?:[^()]*, )?DRF4[^()]*\)""")
private val DEFERRAL = Regex("""\s*\(deferral \d+ of \d+\)""")
private val SENTENCE_VDOT = Regex("""(^|[.:] )VDOT\b""")
private val VDOT_VALUE = Regex("""\bVDOT (?=\d)""")

/**
 * The adaptation loop's reasons are stored sentences written for the coach's log: dates as `2026-11-14`, book references and
 * "VDOT". This says the same with the app's own words and leaves every number alone. [day] writes a date for the reader; without
 * it the dates stay for the platform to write.
 */
fun plainReason(reason: String, day: (String) -> String = { it }): String = reason
    .replace(CITATION, "")
    .replace(DEFERRAL, "")
    .replace(ISO_DATE) { m -> day(m.value) }
    .replace(SENTENCE_VDOT, "$1Your fitness score")
    .replace(VDOT_VALUE, "a fitness score of ")
    .replace("training VDOT", "fitness score")
    .replace("VDOT", "your fitness score")
    .replace("the plan's guardrails", "the plan's safety limits")
    .replace("deload week", "lighter week")
