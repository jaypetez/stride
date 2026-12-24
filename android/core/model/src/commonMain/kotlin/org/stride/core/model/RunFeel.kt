package org.stride.core.model

import kotlinx.serialization.Serializable

/**
 * How a run felt, as the runner entered it: an optional effort from [MIN_EFFORT] to [MAX_EFFORT] and an optional short
 * note. A description only: no engine number reads it. The note is private: never log it or send it anywhere.
 */
@Serializable
data class RunFeel(
    val activityId: Long,
    val effort: Int? = null,
    val note: String? = null,
    /** When it was last changed (ISO). */
    val updatedAt: String
) {
    companion object {
        const val MIN_EFFORT = 1
        const val MAX_EFFORT = 10

        /** Longest note kept, in characters. */
        const val MAX_NOTE_LENGTH = 500

        /**
         * A cleaned entry, or null when there is nothing to keep. Throws [IllegalArgumentException] on an effort outside
         * 1..10; a note is trimmed and cut to [MAX_NOTE_LENGTH].
         */
        fun of(activityId: Long, effort: Int?, note: String?, updatedAt: String): RunFeel? {
            require(effort == null || effort in MIN_EFFORT..MAX_EFFORT) { "effort must be $MIN_EFFORT to $MAX_EFFORT" }
            val text = note?.trim()?.take(MAX_NOTE_LENGTH)?.trimEnd()?.ifEmpty { null }
            return if (effort == null && text == null) null else RunFeel(activityId, effort, text, updatedAt)
        }

        /** The effort in a word, e.g. "Hard" for 7. */
        fun effortWord(effort: Int): String = when {
            effort <= 1 -> "Very easy"
            effort <= 3 -> "Easy"
            effort <= 5 -> "Moderate"
            effort <= 7 -> "Hard"
            effort <= 9 -> "Very hard"
            else -> "All out"
        }
    }
}
