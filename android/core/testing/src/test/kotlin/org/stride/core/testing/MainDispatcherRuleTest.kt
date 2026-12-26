package org.stride.core.testing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.Test
import org.junit.runner.Description
import org.junit.runners.model.Statement

class MainDispatcherRuleTest {
    /** Work that outlasts its cancellation on another thread, as a Room query does, still comes back to Main. */
    @Test
    fun aViewModelHasEndedBeforeMainIsReset() {
        val rule = MainDispatcherRule()
        var ended = false
        val test = object : Statement() {
            override fun evaluate() {
                rule.closing(object : ViewModel() {}).viewModelScope.launch {
                    try {
                        awaitCancellation()
                    } finally {
                        withContext(NonCancellable) {
                            withContext(Dispatchers.IO) { delay(100.milliseconds) }
                            ended = true
                        }
                    }
                }
                assertFalse(ended)
            }
        }
        rule.apply(test, Description.EMPTY).evaluate()
        assertTrue(ended)
    }
}
