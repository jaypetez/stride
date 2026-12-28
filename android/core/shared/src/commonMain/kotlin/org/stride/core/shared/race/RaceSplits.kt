package org.stride.core.shared.race

object RaceSplits {
    /** Engineering default: up to this many splits are all shown at once. */
    private const val BRIEF_FROM = 12
    private const val BRIEF_EVERY = 5

    /** [splits] five at a time; null when they are few enough to show at once. [imperial]: they are per mile. */
    fun brief(splits: List<RaceDaySplit>, imperial: Boolean): List<RaceDaySplit>? =
        if (splits.size > BRIEF_FROM) stretches(splits, BRIEF_EVERY, imperial) else null

    /** The mark to look at first on race day: the fifth, or the first of a short race. */
    fun firstMark(splits: List<RaceDaySplit>): RaceDaySplit? = splits.firstOrNull { it.index == BRIEF_EVERY } ?: splits.firstOrNull()

    /**
     * [splits] joined into stretches of [every]: each row's time and pace are those of the whole stretch, so they agree
     * with the clock beside them. The finish closes the last, shorter one.
     */
    fun stretches(splits: List<RaceDaySplit>, every: Int, imperial: Boolean): List<RaceDaySplit> {
        require(every > 0) { "A stretch needs at least one split." }
        var startM = 0.0
        return splits.chunked(every).map { part ->
            val end = part.last()
            val seconds = part.sumOf { it.timeSec }
            val pace = RaceText.averagePace(seconds, end.endM - startM, imperial)
            startM = end.endM
            end.copy(
                timeSec = seconds,
                timeText = RaceText.time(seconds),
                paceText = pace,
                gradeText = null,
                gainM = part.sumOf { it.gainM },
                lossM = part.sumOf { it.lossM }
            )
        }
    }
}
