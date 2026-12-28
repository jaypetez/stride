package org.stride.engine

import org.stride.core.model.RunFeel
import org.stride.core.shared.runs.RunFeelView

/**
 * How a run felt for the iOS app (IOS-123), next to [EngineBridge] and under the same rules: the scale, what is stored of an
 * answer and how it is worded are core:model's [RunFeel] and core:shared's [RunFeelView], which Android's run page uses too. The
 * note is private, so no error quotes it ([quietly]).
 */
object RunFeelBridge {
    private const val FAILED = "how the run felt could not be read"

    fun minEffort(): Int = RunFeel.MIN_EFFORT

    fun maxEffort(): Int = RunFeel.MAX_EFFORT

    fun maxNoteLength(): Int = RunFeel.MAX_NOTE_LENGTH

    fun effortWord(effort: Int): String = RunFeel.effortWord(effort)

    /** The [RunFeel] in [feelJson] as it is stored, as JSON; null when there is nothing to keep. An effort off the scale throws. */
    @Throws(Throwable::class)
    fun entryJson(feelJson: String): String? = quietly(FAILED) {
        val given = read(feelJson)
        RunFeel.of(given.activityId, given.effort, given.note, given.updatedAt)
            ?.let { wireJson.encodeToString(RunFeel.serializer(), it) }
    }

    /** The [RunFeelView] of the stored [RunFeel] in [feelJson], as JSON. */
    @Throws(Throwable::class)
    fun viewJson(feelJson: String): String = quietly(FAILED) {
        wireJson.encodeToString(RunFeelView.serializer(), RunFeelView.of(read(feelJson)))
    }

    private fun read(json: String): RunFeel = wireJson.decodeFromString(RunFeel.serializer(), json)
}
