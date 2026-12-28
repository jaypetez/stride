package org.stride.core.shared.review

import kotlinx.serialization.Serializable

/** The first figures of the week go on the picture: distance, time and runs. Load says little to anyone else. */
private const val SHARED_FIGURES = 3
private const val SHARED_RECORDS = 3

/** A number on the shared picture: "Distance", "42.1 km". */
@Serializable
data class WeekShareFigure(val label: String, val valueText: String)

/**
 * The whole content of the shared picture of a week. It leaves the phone, so nothing about the body, a check-in, a change of
 * the plan or a place is in it, and no word says why a week was short (ADR 0011).
 */
@Serializable
data class WeekShare(
    val weekStart: String,
    val weekEnd: String,
    val headline: String,
    /** "4 of 5 runs"; null when nothing was asked, or when some of the week is not held against the plan. */
    val keptText: String?,
    val figures: List<WeekShareFigure>,
    /** At most three records set this week, with their times. */
    val records: List<WeekShareFigure>
) {
    /** The name of the picture's file. */
    val fileName: String get() = "stride-week-$weekStart.png"

    companion object {
        fun of(review: WeekReviewModel) = WeekShare(
            weekStart = review.weekStart,
            weekEnd = review.weekEnd,
            headline = review.headline,
            keptText = review.keptText,
            figures = review.tiles.take(SHARED_FIGURES).map { WeekShareFigure(it.label, it.valueText) },
            records = review.records.take(SHARED_RECORDS).map { WeekShareFigure(it.label, it.timeText) }
        )
    }
}

/** The sentences of the week without those about sleep and resting heart rate, which have a section of their own. */
val WeekReviewModel.weekLines: List<String> get() = lines.filterNot { line -> vitals.any { it.text == line } }
