package org.stride.core.shared.races

import kotlinx.serialization.Serializable
import org.stride.core.model.UnitSystem
import org.stride.core.shared.runs.RaceVerdictRow
import org.stride.core.shared.runs.RunsFormat

/*
 * The Records page of both apps (RACE-016, RVP-042, IOS-131): which scored runs it asks about, which are races and which
 * the runner said were none, and the record it shows first. Android's `RacesUiState` calls the rules over its own types;
 * iOS asks for the whole page as text ([recordsPage]).
 */

/** The scored runs, newest first in each part. */
data class ScoredRuns<T>(
    /** Near-misses nobody has decided on yet: the questions at the top of the page. */
    val toConfirm: List<T>,
    /** Every race, after the runner's verdicts. */
    val history: List<T>,
    /** Runs the runner said were no race: kept so that the answer can be undone. */
    val rejected: List<T>
)

/** Sorts [races] into the parts of the page; [decided] is true for a run the runner has judged. */
fun <T> scoredRuns(races: List<T>, isRace: (T) -> Boolean, decided: (T) -> Boolean): ScoredRuns<T> {
    val (history, others) = races.partition(isRace)
    val (rejected, toConfirm) = others.partition(decided)
    return ScoredRuns(toConfirm, history, rejected)
}

/** The record set last, for the top of the page; the shorter distance when one run set several. */
fun <T> latestRecord(records: List<T>, date: (T) -> String): T? = records.maxByOrNull(date)

/**
 * A record of another year than today shows its year ("1 Nov 2025"): "1 Nov" alone would read as this year's. Both days
 * are YYYY-MM-DD.
 */
fun ofAnotherYear(date: String, asOf: String): Boolean = date.take(YEAR_DIGITS) != asOf.take(YEAR_DIGITS)

private const val YEAR_DIGITS = 4

/** What the page is made of, as both apps store it. */
@Serializable
data class RecordsPageRequest(
    val results: List<StoredRaceResult> = emptyList(),
    val overrides: List<RaceVerdictRow> = emptyList(),
    val efforts: List<StoredBestEffort> = emptyList(),
    /** Today, YYYY-MM-DD: a record of the last week is new. */
    val asOf: String,
    val imperial: Boolean = false
)

/** The whole page; every number is text. The words around it and the dates are the screen's. */
@Serializable
data class RecordsPage(
    val toConfirm: List<RecordsRun>,
    /** Null without a record. */
    val latest: RecordsBest? = null,
    /** The other records, shortest distance first. */
    val records: List<RecordsBest>,
    /** The distances still to run, by key. */
    val missing: List<String>,
    val history: List<RecordsRun>,
    val rejected: List<RecordsRun>
)

/** A run that is, may be or is not a race. */
@Serializable
data class RecordsRun(
    val activityId: Long,
    val name: String,
    /** YYYY-MM-DD. */
    val date: String,
    val distance: String,
    val distanceUnit: String,
    val time: String,
    /** Null when the pace is not to be trusted. */
    val vdot: String? = null,
    /** How sure the scorer is: "82%". */
    val confidence: String,
    /** Why the scorer thinks so, at most [MAX_REASONS]. */
    val reasons: List<String>,
    val isRace: Boolean,
    /** The runner's own verdict, "confirmed" or "rejected"; null when the scorer decided. */
    val verdict: String? = null
)

/** The best time over a distance. */
@Serializable
data class RecordsBest(
    /** "400m", "1k", "1mi", "5k", "10k", "half" or "marathon". */
    val distance: String,
    val time: String,
    val activityId: Long,
    val activityName: String,
    /** YYYY-MM-DD. */
    val date: String,
    /** Not set this year, so the date is shown with its year ([ofAnotherYear]). */
    val otherYear: Boolean,
    /** The time of a whole race; else the fastest stretch of a run. */
    val ofRace: Boolean,
    /** Set within the last week. */
    val isNew: Boolean,
    /** What it took off the record before it; null without a gain. */
    val gain: String? = null
)

/** How many of the scorer's reasons a question shows. */
const val MAX_REASONS = 3

fun recordsPage(request: RecordsPageRequest): RecordsPage {
    val units = if (request.imperial) UnitSystem.IMPERIAL else UnitSystem.METRIC
    val runs = scoredRuns(RacesView.races(request.results, request.overrides), { it.isRace }, { it.decidedByUser })
    val table = RacesView.personalRecords(request.efforts, request.results, request.overrides, request.asOf)
    val latest = latestRecord(table.records) { it.best.date }
    fun List<RacesEntry>.shown() = map { it.shown(units) }
    return RecordsPage(
        toConfirm = runs.toConfirm.shown(),
        latest = latest?.shown(request.asOf),
        records = table.records.filter { it !== latest }.map { it.shown(request.asOf) },
        missing = table.missing,
        history = runs.history.shown(),
        rejected = runs.rejected.shown()
    )
}

private fun RacesEntry.shown(units: UnitSystem) = RecordsRun(
    activityId = activityId,
    name = name,
    date = date,
    distance = RunsFormat.distance(distanceM, units),
    distanceUnit = RunsFormat.distanceUnit(units),
    time = RacesView.effortTime(raceTimeSec),
    vdot = vdot.takeIf { it > 0 }?.let { RunsFormat.number(it, 1) },
    confidence = RunsFormat.percent(score),
    reasons = reasons.take(MAX_REASONS),
    isRace = isRace,
    verdict = verdict
)

private fun RacesRecord.shown(asOf: String) = RecordsBest(
    distance = distanceKey,
    time = RacesView.effortTime(best.timeSec),
    activityId = best.activityId,
    activityName = best.activityName,
    date = best.date,
    otherYear = ofAnotherYear(best.date, asOf),
    ofRace = best.isRace,
    isNew = isNew,
    gain = gainSec?.let(RacesView::effortTime)
)
