package org.stride.feature.plan

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import org.stride.core.shared.coach.CoachPlanPreview
import org.stride.core.shared.coach.PendingPlanPreview

@Module
@InstallIn(SingletonComponent::class)
object PlanModule {
    /** Where the coach leaves a suggested change; [PlanEditViewModel] previews it when the page opens. */
    @Provides
    @Singleton
    fun coachPlanPreview(): CoachPlanPreview = PendingPlanPreview()
}
