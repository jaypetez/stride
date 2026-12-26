package org.stride.core.shared.export

import kotlinx.serialization.Serializable

/** The runner's shoes, as entered (RVP-082). The distance on each is counted from the runs, so it is not listed. */
@Serializable
data class ExportedShoes(
    val shoes: List<ExportedShoe>,
    /** Every change of the default shoe, oldest first. */
    val defaults: List<ExportedShoeDefault>,
    /** The runs the runner picked a shoe for. */
    val runs: List<ExportedRunShoe>
)

@Serializable
data class ExportedShoe(
    val id: String,
    val name: String,
    val startKm: Double,
    val retireLimitKm: Double,
    val forRaces: Boolean,
    val retiredAt: String? = null,
    val createdAt: String
)

/** From [fromEpochSec] on, runs without a pick were done in [shoeId]; null is in none. */
@Serializable
data class ExportedShoeDefault(val fromEpochSec: Long, val shoeId: String? = null)

@Serializable
data class ExportedRunShoe(val activityId: Long, val shoeId: String? = null)
