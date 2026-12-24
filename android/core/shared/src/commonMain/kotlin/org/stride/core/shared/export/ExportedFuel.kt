package org.stride.core.shared.export

import kotlinx.serialization.Serializable
import org.stride.core.science.fuel.FuelProduct
import org.stride.core.science.plan.RaceChecklistEdit
import org.stride.core.shared.fuel.FuelLogEntry

/** Everything the runner entered about fuelling and race week. */
@Serializable
data class ExportedFuel(
    /** The race rate the runner chose, g/h. */
    val goalGPerHour: Double? = null,
    val products: List<FuelProduct> = emptyList(),
    val log: List<FuelLogEntry> = emptyList(),
    val raceChecklists: List<ExportedRaceChecklist> = emptyList()
)

/** The changes and ticks on one race's checklist. */
@Serializable
data class ExportedRaceChecklist(val raceDate: String, val items: List<RaceChecklistEdit>)
