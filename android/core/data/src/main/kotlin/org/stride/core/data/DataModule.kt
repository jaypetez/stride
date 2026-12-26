package org.stride.core.data

import dagger.Binds
import dagger.BindsOptionalOf
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import dagger.multibindings.Multibinds
import org.stride.core.data.demo.DemoController
import org.stride.core.data.demo.DemoGuard
import org.stride.core.data.demo.DemoMode
import org.stride.core.data.demo.DemoRows
import org.stride.core.data.demo.DemoScenarios
import org.stride.core.data.demo.FuelDemoRows
import org.stride.core.data.demo.RunFeelDemoRows
import org.stride.core.data.demo.SelfReportDemoRows
import org.stride.core.data.demo.ShoeDemoRows
import org.stride.core.data.export.CoachChatExport
import org.stride.core.data.healthconnect.AndroidHealthConnectGateway
import org.stride.core.data.healthconnect.HealthConnectController
import org.stride.core.data.healthconnect.HealthConnectGateway
import org.stride.core.data.healthconnect.HealthConnectScheduler
import org.stride.core.data.healthconnect.HealthConnectScheduling
import org.stride.core.data.healthconnect.HealthConnectSettings
import org.stride.core.data.local.DataEraser
import org.stride.core.data.local.LocalDataCleaner
import org.stride.core.data.local.RoomDataEraser
import org.stride.core.data.metrics.MetricsRecomputer
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.plan.CheckInStore
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.plan.PlanAdapter
import org.stride.core.data.plan.PlanProgressRefresher
import org.stride.core.data.plan.PlanProgressRepository
import org.stride.core.data.plan.SavedCheckInStore
import org.stride.core.data.strength.StrengthDemoRows
import org.stride.core.data.sync.GarminSyncer
import org.stride.core.data.sync.MorningReportScheduler
import org.stride.core.data.sync.MorningReportScheduling
import org.stride.core.data.sync.MorningReportSource
import org.stride.core.data.sync.RoomMorningReportSource
import org.stride.core.data.sync.RunDetailsLoader
import org.stride.core.data.sync.SyncAnnouncer
import org.stride.core.data.sync.SyncAnnouncing
import org.stride.core.data.sync.SyncController
import org.stride.core.data.sync.SyncManager
import org.stride.core.data.sync.SyncScheduler
import org.stride.core.datastore.DemoLock

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {
    @Binds
    abstract fun recomputer(impl: ScienceMetricsRecomputer): MetricsRecomputer

    @Binds
    abstract fun runDetailsLoader(impl: GarminSyncer): RunDetailsLoader

    @Binds
    abstract fun syncAnnouncing(impl: SyncAnnouncer): SyncAnnouncing

    @Binds
    abstract fun syncController(impl: SyncManager): SyncController

    @Binds
    abstract fun syncScheduler(impl: SyncManager): SyncScheduler

    @Binds
    abstract fun morningReportScheduling(impl: MorningReportScheduler): MorningReportScheduling

    @Binds
    abstract fun morningReportSource(impl: RoomMorningReportSource): MorningReportSource

    @Binds
    abstract fun demoController(impl: DemoMode): DemoController

    /** Demo rows other features add (docs/design/revamp/DEMO.md); empty until one does. */
    @Multibinds
    abstract fun demoRows(): Set<@JvmSuppressWildcards DemoRows>

    @Binds
    @IntoSet
    abstract fun fuelDemoRows(impl: FuelDemoRows): DemoRows

    @Binds
    @IntoSet
    abstract fun selfReportDemoRows(impl: SelfReportDemoRows): DemoRows

    @Binds
    @IntoSet
    abstract fun runFeelDemoRows(impl: RunFeelDemoRows): DemoRows

    @Binds
    @IntoSet
    abstract fun shoeDemoRows(impl: ShoeDemoRows): DemoRows

    @Binds
    @IntoSet
    abstract fun strengthDemoRows(impl: StrengthDemoRows): DemoRows

    /** The debug build's scenarios; nothing in release builds. */
    @BindsOptionalOf
    abstract fun demoScenarios(): DemoScenarios

    @Binds
    abstract fun healthConnectGateway(impl: AndroidHealthConnectGateway): HealthConnectGateway

    @Binds
    abstract fun healthConnectScheduling(impl: HealthConnectScheduler): HealthConnectScheduling

    @Binds
    abstract fun healthConnectController(impl: HealthConnectSettings): HealthConnectController

    @Binds
    abstract fun demoLock(impl: DemoGuard): DemoLock

    @Binds
    abstract fun dataEraser(impl: RoomDataEraser): DataEraser

    @Binds
    abstract fun planProgressRefresher(impl: PlanProgressRepository): PlanProgressRefresher

    @Binds
    abstract fun planAdapter(impl: PlanAdaptation): PlanAdapter

    @Binds
    abstract fun checkInStore(impl: SavedCheckInStore): CheckInStore

    /** What feature modules add to "Delete all data"; may be empty. */
    @Multibinds
    abstract fun localDataCleaners(): Set<LocalDataCleaner>

    /** The coach's conversation for the export; may be empty. */
    @Multibinds
    abstract fun coachChatExports(): Set<CoachChatExport>
}
