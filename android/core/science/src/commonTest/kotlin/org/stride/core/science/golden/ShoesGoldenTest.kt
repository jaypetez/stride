package org.stride.core.science.golden

import kotlin.test.Test
import kotlin.test.assertTrue
import org.stride.core.science.shoes.Shoe
import org.stride.core.science.shoes.ShoeDefault
import org.stride.core.science.shoes.ShoePick
import org.stride.core.science.shoes.ShoeRun
import org.stride.core.science.shoes.Shoes

/** shoes.json (RVP-082): the mileage, the retire-soon status and a changed default, as the TypeScript ledger has them. */
class ShoesGoldenTest {
    @Test
    fun shoesGolden() {
        val checked = runGoldenFile(
            "shoes.json",
            mapOf(
                "shoesReport" runs { c ->
                    // The TypeScript shoe carries its counted runs; here they are the function's result.
                    val shoes = c.arg<List<LedgerShoe>>("shoes").map { it.shoe() }
                    encode(Shoes.report(shoes, c.arg<List<ShoeRun>>("runs"), c.arg<List<ShoePick>>("picks"), c.arg("defaults")))
                },
                "changeDefaultShoe" runs { c ->
                    encode(Shoes.changeDefault(c.arg<List<ShoeDefault>>("defaults"), c.arg("shoeId"), c.arg("nowSec"), c.arg("daySec")))
                },
                "deleteDefaultShoe" runs { c ->
                    encode(Shoes.deleteDefault(c.arg<List<ShoeDefault>>("defaults"), c.arg("shoeId"), c.arg("nowSec")))
                }
            )
        )
        assertTrue(checked >= 15, "shoes.json needs at least 15 cases, got $checked")
    }

    @kotlinx.serialization.Serializable
    private data class LedgerShoe(
        val id: String,
        val name: String,
        val primary: Boolean,
        val retired: Boolean,
        val retireLimitKm: Double,
        val startKm: Double = 0.0,
        val ledger: Map<String, Double> = emptyMap()
    ) {
        fun shoe() = Shoe(id, name, primary, retired, retireLimitKm, startKm)
    }
}
