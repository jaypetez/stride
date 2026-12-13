package org.stride.feature.activities

import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.testing.DemoDataFixture
import org.stride.core.model.RaceVerdict
import org.stride.core.model.UnitSystem
import org.stride.core.science.race.formatEffortTime
import org.stride.core.shared.races.RacesView
import org.stride.core.shared.races.StoredBestEffort
import org.stride.core.shared.races.StoredRaceResult
import org.stride.core.shared.runs.RaceVerdictRow
import org.stride.core.shared.runs.RunsFormat
import org.stride.core.ui.Format

/**
 * IOS-043: the iOS Races & records screen reads its races and PR table from core:shared's [RacesView]; this holds
 * them to what this app's Races screen shows for the demo season, with a confirm and a reject applied, so both apps
 * print the same values.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RacesParityTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun theRacesAndRecordsMatchTheAndroidScreen() = runTest {
        val fx = DemoDataFixture(this, tmp.root)
        fx.loadDemo()
        val dao = fx.holder.db.raceDao()
        val results = dao.allResults()
        assertTrue(results.any { it.isRace }, "the demo season has races")
        // Flip the scorer on a race and a near-miss, as the user's reject and confirm would.
        results.firstOrNull { it.isRace }?.let { fx.races.setVerdict(it.activityId, RaceVerdict.REJECTED) }
        results.firstOrNull { !it.isRace }?.let { fx.races.setVerdict(it.activityId, RaceVerdict.CONFIRMED) }

        val stored = dao.allResults().map {
            StoredRaceResult(
                activityId = it.activityId,
                date = it.date,
                startDate = it.startDate,
                startEpochSec = it.startEpochSec,
                name = it.name,
                sport = it.sport,
                distanceM = it.distanceM,
                movingTimeSec = it.movingTimeSec,
                elapsedTimeSec = it.elapsedTimeSec,
                vdot = it.vdot,
                score = it.score,
                isRace = it.isRace,
                reasons = it.reasons,
                detectedAt = it.detectedAt
            )
        }
        val overrides = dao.allOverrides().map { RaceVerdictRow(it.activityId, it.verdict) }
        val efforts = fx.holder.db.bestEffortDao().all().map {
            StoredBestEffort(
                activityId = it.activityId,
                distance = it.distance,
                meters = it.meters,
                timeSec = it.timeSec,
                activityName = it.activityName,
                date = it.date,
                startDate = it.startDate,
                startOffsetSec = it.startOffsetSec
            )
        }

        val android = fx.races.observeRaces().first()
        val shared = RacesView.races(stored, overrides)
        assertEquals(
            android.map { listOf(it.activityId, it.name, it.date, it.startEpochSec, it.isRace, it.detectedIsRace, it.reasons) },
            shared.map { listOf(it.activityId, it.name, it.date, it.startEpochSec, it.isRace, it.detectedIsRace, it.reasons) }
        )
        assertEquals(android.map { it.override?.name?.lowercase() }, shared.map { it.verdict })
        for ((a, s) in android.zip(shared)) {
            assertEquals(formatEffortTime(a.raceTimeSec), RacesView.effortTime(s.raceTimeSec))
            assertEquals(Format.number(a.vdot, 1), RunsFormat.number(s.vdot, 1))
            assertEquals(Format.percent(a.score), RunsFormat.percent(s.score))
            for (units in UnitSystem.entries) {
                assertEquals(Format.distanceWithUnit(a.distanceM, units), RunsFormat.distanceWithUnit(s.distanceM, units))
            }
        }

        val androidRecords = fx.races.observePersonalRecords().first()
        val sharedRecords = RacesView.personalRecords(efforts, stored, overrides, fx.clock.today().toString())
        assertTrue(androidRecords.records.isNotEmpty(), "the demo season has personal records")
        assertEquals(androidRecords.missing.map { it.key }, sharedRecords.missing)
        assertEquals(androidRecords.records.map { it.distance.key }, sharedRecords.records.map { it.distanceKey })
        for ((a, s) in androidRecords.records.zip(sharedRecords.records)) {
            assertEquals(a.isNew, s.isNew)
            assertEquals(a.improvementSec, s.improvementSec)
            assertEquals(
                a.history.map { listOf(it.activityId, it.activityName, it.date, it.isRace, formatEffortTime(it.timeSec)) },
                s.history.map { listOf(it.activityId, it.activityName, it.date, it.isRace, RacesView.effortTime(it.timeSec)) }
            )
            assertEquals(a.best.activityId, s.best.activityId)
        }
    }
}
