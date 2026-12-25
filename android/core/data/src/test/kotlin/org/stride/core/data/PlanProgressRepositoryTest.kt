package org.stride.core.data

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.stride.core.data.plan.MarkResult
import org.stride.core.data.plan.PlanRequest
import org.stride.core.data.plan.PlanResult
import org.stride.core.data.plan.stripEntries
import org.stride.core.database.toEntity
import org.stride.core.science.model.PlanProgressAction
import org.stride.core.science.model.PlanProgressSource
import org.stride.core.science.model.PlanSessionStatus
import org.stride.core.science.model.TrainingPlan
import org.stride.core.science.plan.planSessions
import org.stride.core.science.plan.seasonStrip

/** PLAN-062: plan progress in Room, matched by core:science, with user overrides that beat the matcher. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlanProgressRepositoryTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** A saved 8-week build plan whose first week has been run in full; the clock is on week 2's Monday. */
    private suspend fun TestEnv.planWithWeekOneRun(): TrainingPlan {
        clock.instant = PLAN_CREATED_AT
        val plan = assertIs<PlanResult.Created>(plans.create(PlanRequest.build(8))).plan
        clock.instant = AFTER_WEEK_ONE
        val runs = planRuns(plan, before = LocalDate.parse("2026-11-09"))
        assertTrue(runs.size >= 3, "week 1 has runs")
        db.activityDao().upsert(runs.map { it.toEntity(clock.zone()) })
        return plan
    }

    /** An evening in California is already tomorrow in UTC: today's session is still to do, not missed. */
    @Test
    fun aSessionIsMissedOnlyWhenItsDayIsOverWhereTheRunnerIs() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val zone = ZoneId.of("America/Los_Angeles")
        env.clock.zoneId = zone
        env.clock.instant = PLAN_CREATED_AT
        val plan = assertIs<PlanResult.Created>(env.plans.create(PlanRequest.build(8))).plan
        val day = planSessions(plan).first().date
        suspend fun entries() = assertNotNull(env.progress.progress.first()).entries.filter { it.date == day }

        env.clock.instant = LocalDate.parse(day).atTime(22, 0).atZone(zone).toInstant()
        assertEquals(day, assertNotNull(env.progress.refresh()).asOf)
        assertTrue(entries().isEmpty(), "${entries()}")
        env.clock.instant = LocalDate.parse(day).plusDays(1).atTime(0, 1).atZone(zone).toInstant()
        env.progress.refresh()
        assertTrue(entries().isNotEmpty() && entries().all { it.status == PlanSessionStatus.MISSED }, "${entries()}")
    }

    @Test
    fun refreshMatchesWeekOneAndFillsTheStrip() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        assertNull(env.progress.refresh(), "no plan, nothing to match")
        val plan = env.planWithWeekOneRun()

        val summary = assertNotNull(env.progress.refresh())
        assertEquals(0, summary.missed, "every week-1 session has a run")
        assertTrue(summary.completed + summary.partial >= 3)

        val stored = assertNotNull(env.progress.progress.first())
        assertEquals(plan.id, stored.planId)
        assertTrue(stored.entries.all { it.activityId != null && it.source == PlanProgressSource.MATCHER })
        assertTrue(stored.entries.all { it.matchedAt == AFTER_WEEK_ONE.toString() })

        // #669's season strip reads the stored progress through the one-line mapping: week 1 has completed km.
        val strip = seasonStrip(plan, stored.stripEntries(), "2026-11-09")
        val week1 = strip.weeks.first()
        val expectedKm = stored.entries.sumOf { it.actualDistanceM ?: 0.0 } / 1000
        assertEquals(expectedKm, week1.completedKm, 0.06)
        assertTrue(week1.completedKm > 0)
        assertEquals(0.0, strip.weeks[1].completedKm)
    }

    @Test
    fun refreshIsIdempotentAndKeepsTheFirstMatchTime() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.planWithWeekOneRun()
        env.progress.refresh()
        val first = env.db.planProgressDao().entries(plan.id)
        env.clock.instant = AFTER_WEEK_ONE.plusSeconds(3_600)
        env.progress.refresh()
        assertEquals(first, env.db.planProgressDao().entries(plan.id), "a second identical refresh changes nothing")
    }

    @Test
    fun overridesBeatTheMatcherAcrossRefreshes() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.planWithWeekOneRun()
        env.progress.refresh()
        val entries = env.db.planProgressDao().entries(plan.id)
        val skippedKey = entries[0].sessionKey
        val unlinkedKey = entries[1].sessionKey

        assertIs<MarkResult.Marked>(env.progress.mark(skippedKey, PlanProgressAction.SKIPPED))
        assertIs<MarkResult.Marked>(env.progress.mark(unlinkedKey, PlanProgressAction.UNLINK))
        // A future session marked done before it is run.
        val futureKey = org.stride.core.science.plan.planSessions(plan).first { it.date > "2026-11-09" }.key
        assertIs<MarkResult.Marked>(env.progress.mark(futureKey, PlanProgressAction.DONE))
        assertEquals(MarkResult.NotFound, env.progress.mark("1999-01-01.0", PlanProgressAction.DONE))

        // A later sync re-matches: every override still wins.
        env.clock.instant = AFTER_WEEK_ONE.plusSeconds(7_200)
        env.progress.refresh()
        val byKey = assertNotNull(env.progress.progress.first()).entries.associateBy { it.key }
        val skipped = byKey.getValue(skippedKey)
        assertEquals(PlanSessionStatus.SKIPPED, skipped.status)
        assertEquals(PlanProgressSource.USER, skipped.source)
        assertNull(skipped.activityId)
        val unlinked = byKey[unlinkedKey]
        assertTrue(unlinked == null || unlinked.status == PlanSessionStatus.MISSED, "an unlinked session is released: $unlinked")
        val done = byKey.getValue(futureKey)
        assertEquals(PlanSessionStatus.COMPLETED, done.status)
        assertEquals(PlanProgressSource.USER, done.source)
        assertEquals(3, env.db.planProgressDao().overrides(plan.id).size)
        val stored = env.db.planProgressDao().entries(plan.id).associateBy { it.sessionKey }
        assertTrue(stored.getValue(skippedKey).overridden)
        assertEquals("skipped", stored.getValue(skippedKey).status)
    }

    @Test
    fun deletingOrReplacingThePlanClearsItsProgress() = runTest(UnconfinedTestDispatcher()) {
        val env = TestEnv(this, UnconfinedTestDispatcher(testScheduler), tmp.root)
        val plan = env.planWithWeekOneRun()
        env.progress.refresh()
        env.progress.mark(env.db.planProgressDao().entries(plan.id).first().sessionKey, PlanProgressAction.SKIPPED)
        assertTrue(env.db.planProgressDao().entries(plan.id).isNotEmpty())

        // A regenerated plan has a new id: the old plan's rows and overrides go.
        env.clock.instant = AFTER_WEEK_ONE.plusSeconds(60)
        val replacement = assertIs<PlanResult.Created>(env.plans.create(PlanRequest.build(6))).plan
        assertTrue(replacement.id != plan.id)
        assertTrue(env.db.planProgressDao().entries(plan.id).isEmpty())
        assertTrue(env.db.planProgressDao().overrides(plan.id).isEmpty())

        env.progress.refresh()
        env.plans.delete()
        assertTrue(env.db.planProgressDao().entries(replacement.id).isEmpty())
        assertNull(env.progress.progress.first())
        assertEquals(MarkResult.NoPlan, env.progress.mark("2026-11-03.0", PlanProgressAction.DONE))
    }
}
