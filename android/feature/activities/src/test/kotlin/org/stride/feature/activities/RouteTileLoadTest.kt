package org.stride.feature.activities

import kotlin.test.assertEquals
import org.junit.Test
import org.stride.feature.activities.RouteTileLoad.Outcome

class RouteTileLoadTest {
    @Test
    fun aTileMissingBeforeTheMapIsShownKeepsTheDrawing() {
        val load = RouteTileLoad()
        load.tileFailed()
        assertEquals(Outcome.WAIT, load.idle(fitted = false), "the camera is not on the route yet")
        assertEquals(Outcome.FALL_BACK, load.idle(fitted = true))
    }

    @Test
    fun aTileMissingLaterNeverTakesTheMapAway() {
        val load = RouteTileLoad()
        assertEquals(Outcome.SHOW, load.idle(fitted = true))
        load.tileFailed()
        assertEquals(Outcome.SHOW, load.idle(fitted = true), "panned to where a tile is missing")
        assertEquals(Outcome.SHOW, load.idle(fitted = true))
    }
}
