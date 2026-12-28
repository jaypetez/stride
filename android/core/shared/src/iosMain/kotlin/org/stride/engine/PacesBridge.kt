package org.stride.engine

import kotlinx.datetime.TimeZone
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import org.stride.core.science.heat.HeatAdjustedPace
import org.stride.core.science.heat.heatAdjustPace
import org.stride.core.science.heat.heatAdjustmentPct
import org.stride.core.science.model.HeatAdjustment
import org.stride.core.science.plan.GivenVdot
import org.stride.core.science.vdot.VdotTimeTrial
import org.stride.core.shared.metrics.zoneOrNull
import org.stride.core.shared.plan.AdaptRows
import org.stride.core.shared.plan.FitnessSource
import org.stride.core.shared.plan.HeatSteps
import org.stride.core.shared.plan.PlanPaces
import org.stride.core.shared.plan.PlanPacing
import org.stride.core.shared.plan.planVdot
import org.stride.core.shared.race.ExpectedConditions
import org.stride.core.shared.race.HeatViews
import org.stride.core.shared.race.TimeTrialCheck
import org.stride.core.shared.race.TimeTrialDistance
import org.stride.core.shared.race.TimeTrialDraft
import org.stride.core.shared.race.TimeTrialForms
import org.stride.core.shared.race.TimeTrialText
import org.stride.core.shared.race.TimeTrials
import org.stride.core.shared.today.DayReader

/**
 * Plan → Paces for the iOS app (IOS-127), next to [EngineBridge] and under the same rules: the paces and their fitness
 * score ([PlanPacing]), the weather ([HeatSteps], `HeatViews`) and time trials ([TimeTrialForms], [TimeTrials]).
 */
@Suppress("TooManyFunctions") // one entry point per engine call, by design
object PacesBridge {
    /** The [PlanPaces] of [day]'s plan; null without one that has paces and while training is stopped. */
    fun planPacesJson(day: DayReader): String? = day.planPaces()?.let { json(PlanPaces.serializer(), it) }

    /** The [FitnessSource] of [day]; null when nothing is known and while training is stopped. */
    fun fitnessSourceJson(day: DayReader): String? = day.fitnessSource()?.let { json(FitnessSource.serializer(), it) }

    /** The [PlanPaces] at [vdot] in the weather of [conditionsJson] (null: none). */
    @Throws(Throwable::class)
    fun pacesJson(vdot: Double, imperial: Boolean, conditionsJson: String?): String = json(
        PlanPaces.serializer(),
        PlanPacing.build(vdot, imperial, conditionsJson?.let { decode(ExpectedConditions.serializer(), it) })
    )

    /** Where the weather starts, as [ExpectedConditions]. */
    fun startConditionsJson(): String = json(ExpectedConditions.serializer(), HeatSteps.START)

    /** The weather [warmer] and [damper] whole degrees C away from [conditionsJson], within the limits. */
    @Throws(Throwable::class)
    fun movedConditionsJson(conditionsJson: String, warmer: Int, damper: Int): String {
        val was = decode(ExpectedConditions.serializer(), conditionsJson)
        val temp = if (warmer == 0) was else HeatSteps.withTemp(was, was.tempC + warmer)
        val moved = if (damper == 0) temp else HeatSteps.withDewPoint(temp, temp.dewPointC + damper)
        return json(ExpectedConditions.serializer(), moved)
    }

    // ---- Time trials ---------------------------------------------------------------------------------------------

    /** The usual distances, as a list of [TimeTrialDistance]. */
    fun trialDistancesJson(): String = json(ListSerializer(TimeTrialDistance.serializer()), TimeTrialForms.distances())

    /** The form for a new trial on [today], or filled in from [trialJson]; a [TimeTrialDraft]. */
    @Throws(Throwable::class)
    fun trialDraftJson(trialJson: String?, today: String, imperial: Boolean): String = json(
        TimeTrialDraft.serializer(),
        trialJson?.let { TimeTrialForms.draft(decode(VdotTimeTrial.serializer(), it), imperial) } ?: TimeTrialDraft(today)
    )

    /** The [TimeTrialCheck] of the [TimeTrialDraft] in [draftJson]. */
    @Throws(Throwable::class)
    fun checkTrialJson(draftJson: String, today: String, imperial: Boolean): String =
        json(TimeTrialCheck.serializer(), TimeTrialForms.check(decode(TimeTrialDraft.serializer(), draftJson), today, imperial))

    /** The [TimeTrialText] of the trial in [trialJson]. */
    @Throws(Throwable::class)
    fun trialTextJson(trialJson: String, imperial: Boolean): String =
        json(TimeTrialText.serializer(), TimeTrialForms.text(decode(VdotTimeTrial.serializer(), trialJson), imperial))

    /** Why a trial that is already stored is not stored again. */
    fun alreadyStored(): String = TimeTrials.ALREADY_STORED

    /** The temperature the form starts at, and its lowest and highest, whole °C. */
    fun trialTemperatures(): List<Int> =
        listOf(TimeTrialForms.START_TEMP_C, TimeTrialForms.MIN_TEMP_C, TimeTrialForms.MAX_TEMP_C)

    /** "24 °C" or "75 °F". */
    fun temperatureText(celsius: Double, imperial: Boolean): String = HeatViews.temperature(celsius, imperial)

    /** The [GivenVdot] a new plan is built at when a time trial in [rowsJson] sets it; null otherwise. */
    @Throws(Throwable::class)
    fun planVdotJson(rowsJson: String, today: String, zone: String): String? =
        decode(AdaptRows.serializer(), rowsJson).planVdot(today, zoneOrNull(zone) ?: TimeZone.UTC)
            ?.let { json(GivenVdot.serializer(), it) }

    // ---- The engine's own tables, for the golden replays ----------------------------------------------------------

    /** The heat table for one temperature and dew point, a [HeatAdjustment]. */
    @Throws(Throwable::class)
    fun heatAdjustmentJson(tempC: Double, dewPointC: Double): String =
        json(HeatAdjustment.serializer(), heatAdjustmentPct(tempC, dewPointC))

    /** One pace in the heat, a [HeatAdjustedPace]. */
    @Throws(Throwable::class)
    fun heatPaceJson(secPerKm: Double, tempC: Double, dewPointC: Double): String =
        json(HeatAdjustedPace.serializer(), heatAdjustPace(secPerKm, tempC, dewPointC))

    private fun <T> decode(serializer: KSerializer<T>, json: String): T = wireJson.decodeFromString(serializer, json)

    private fun <T> json(serializer: KSerializer<T>, value: T): String = wireJson.encodeToString(serializer, value)
}
