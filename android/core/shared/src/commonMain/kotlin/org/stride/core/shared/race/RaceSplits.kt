package org.stride.core.shared.race

object RaceSplits {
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
