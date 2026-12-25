package org.stride.feature.debug

import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Provider
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.datetime.toKotlinLocalDate
import kotlinx.serialization.json.Json
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideClock
import org.stride.core.common.StrideDispatchers
import org.stride.core.data.demo.DemoScenarioData
import org.stride.core.data.demo.DemoScenarios
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.PlanRepository
import org.stride.core.data.plan.StoredPlan
import org.stride.core.data.sync.MorningReportScheduling
import org.stride.core.model.ActivityRoute
import org.stride.core.model.CheckInSymptom
import org.stride.core.science.model.TrainingPlan
import org.stride.core.shared.demo.DemoDataset

/** Feeds the chosen [DemoScenario] to core:data's `DemoMode`, and puts everything back on [leave]. */
@Singleton
class LoadedScenarios @Inject constructor(
    private val prefs: ScenarioPrefs,
    private val clock: StrideClock,
    // Providers: these read the preferences this class overlays, and the demo must not need them to be built first.
    private val plans: Provider<PlanRepository>,
    private val progress: Provider<PlanProgressRepository>,
    private val adaptation: Provider<PlanAdaptation>,
    private val morningReport: Provider<MorningReportScheduling>,
    @Dispatcher(StrideDispatchers.Default) private val dispatcher: CoroutineDispatcher
) : DemoScenarios {
    /** The season generated last, so selecting a scenario and then loading it generates it once. */
    private class Generated(val scenario: DemoScenario, val day: LocalDate, val season: LoadedSeason)

    private var generated: Generated? = null

    /** Generates [scenario] as of today and turns its preferences on. Call it inside `DemoMode.enterScenario`. */
    suspend fun select(scenario: DemoScenario) {
        season(scenario, clock.today())
    }

    override suspend fun active(): DemoScenarioData? = DemoScenario.of(prefs.scenario.first())?.let(::Data)

    override suspend fun leave() {
        generated = null
        if (!prefs.stop()) return
        // The morning report's switch in a scenario moves the one real job: set that back to the real setting.
        val real = prefs.realPreferences()?.current() ?: return
        if (real.morningReportEnabled) morningReport.get().ensureScheduled(real.morningReportMinute) else morningReport.get().cancel()
    }

    private suspend fun season(scenario: DemoScenario, day: LocalDate): LoadedSeason {
        generated?.takeIf { it.scenario == scenario && it.day == day }?.let { return it.season }
        val season = withContext(dispatcher) { LoadedAthlete.season(day.toKotlinLocalDate(), scenario) }
        // The race day moves with the data, so the profile and plan are written with every new season.
        prefs.start(scenario.id, season.profile, season.plan?.let { json.encodeToString(StoredPlan.serializer(), it) })
        generated = Generated(scenario, day, season)
        return season
    }

    private inner class Data(private val scenario: DemoScenario) : DemoScenarioData {
        override val id: String = scenario.id

        override suspend fun dataset(today: LocalDate): DemoDataset = season(scenario, today).data

        override suspend fun routes(): Map<Long, ActivityRoute> = generated?.season?.routes.orEmpty()

        override suspend fun plan(): TrainingPlan? = stored()?.plan

        override suspend fun afterLoad() {
            // The samples are in the database now; do not hold a season of them in memory.
            generated = null
            openPlan()
            progress.get().refresh()
            checkIn()
        }

        override suspend fun afterRestore() {
            openPlan()
            checkIn()
        }

        /** Demo plans live in memory (#911), so each start puts the scenario's plan back. */
        private suspend fun openPlan() {
            val stored = stored()
            if (stored == null) plans.get().delete() else plans.get().save(stored)
        }

        private suspend fun stored(): StoredPlan? = prefs.plan()?.let { json.decodeFromString(StoredPlan.serializer(), it) }

        private suspend fun checkIn() {
            if (scenario == DemoScenario.ILL) adaptation.get().checkIn(CheckInSymptom.SYSTEMIC)
        }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
    }
}
