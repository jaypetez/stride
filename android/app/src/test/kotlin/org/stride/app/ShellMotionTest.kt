package org.stride.app

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.navigationevent.NavigationEvent
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.Test
import org.stride.app.ui.ShellMotion

class ShellMotionTest {
    @Test
    fun reducedMotionChangesScreensAtOnce() {
        val motion = ShellMotion(isReduced = true, rtl = false)
        for (t in listOf(motion.switchTab(), motion.push(), motion.back(), motion.predictiveBack(NavigationEvent.EDGE_LEFT))) {
            assertEquals(EnterTransition.None, t.targetContentEnter)
            assertEquals(ExitTransition.None, t.initialContentExit)
        }
    }

    @Test
    fun theBackGestureKeepsThePreviousScreenInPlace() {
        val back = ShellMotion(isReduced = false, rtl = false).predictiveBack(NavigationEvent.EDGE_RIGHT)
        assertEquals(EnterTransition.None, back.targetContentEnter)
        assertNotEquals(ExitTransition.None, back.initialContentExit)
    }
}
