package org.stride.core.shared.race

import org.stride.core.science.fuel.FUEL_MAX_G_PER_HOUR
import org.stride.core.science.fuel.FuelProduct
import org.stride.core.science.fuel.StomachComfort
import org.stride.core.science.plan.RACE_CHECKLIST
import org.stride.core.science.plan.RACE_WEEK_DAYS
import org.stride.core.science.plan.RaceChecklistEdit
import org.stride.core.shared.fuel.FuelLogDraft
import org.stride.core.shared.fuel.FuelLogEntry

/** What the runner enters on the race pages, checked before an app stores it. Null means that nothing is stored. */
object RaceEdits {
    /** The checklist's item that is ticked with the splits. */
    const val PACE_PLAN_ITEM = "pace_plan"

    /** Keeps the runner's items apart from the engine's checklist ids. */
    const val OWN_ITEM_PREFIX = "own-"

    /** The runner's own item is deleted; one of the engine's list is hidden. */
    fun isOwnItem(itemId: String): Boolean = RACE_CHECKLIST.none { it.id == itemId }

    /** [item] with other words and another day; blank [text] goes back to the default wording. */
    fun reworded(item: RaceChecklistEdit, text: String?, daysBefore: Int): RaceChecklistEdit =
        item.copy(text = text?.trim()?.ifEmpty { null }, daysBefore = daysBefore.coerceIn(0, RACE_WEEK_DAYS))

    /** A new item of the runner's own; null when [text] is blank. */
    fun ownItem(newId: String, text: String, daysBefore: Int): RaceChecklistEdit? =
        reworded(RaceChecklistEdit(OWN_ITEM_PREFIX + newId), text, daysBefore).takeIf { it.text != null }

    /** Null without a name or with impossible grams. */
    fun product(id: String, name: String, carbsG: Double): FuelProduct? = FuelProduct(id, name.trim(), carbsG).takeIf { it.isValid }

    /** The race rate to work toward, clamped to 0-90 g/h; null goes back to the default. */
    fun rate(gPerHour: Double?): Double? = gPerHour?.takeIf { it.isFinite() }?.coerceIn(0.0, FUEL_MAX_G_PER_HOUR.toDouble())

    /** [entry] as it is stored; null when its numbers make no sense. */
    fun logEntry(entry: FuelLogEntry): FuelLogEntry? {
        val amounts = listOf(entry.takenG, entry.plannedG, (entry.sweatLossMlPerHour ?: 0).toDouble())
        val makesSense = entry.durationMin > 0 && entry.durationMin.isFinite() && amounts.all { it >= 0 && it.isFinite() }
        return entry.copy(note = entry.note?.trim()?.ifEmpty { null }).takeIf { makesSense }
    }

    /**
     * The entry of the two-tap log, with the planned amount as taken unless [takenG] says otherwise. The id is the run's, so a
     * double tap changes the same entry instead of adding a second one. Throws without [takenG] while the planned amount is hidden:
     * the runner cannot confirm what they do not see.
     */
    fun logged(draft: FuelLogDraft, comfort: StomachComfort, takenG: Double? = null): FuelLogEntry {
        val taken = requireNotNull(takenG ?: draft.plannedG.takeUnless { draft.plannedHidden }) { "how much was taken is missing" }
        return draft.toEntry(comfort, taken).copy(id = "run-${draft.run.activityId}")
    }
}
