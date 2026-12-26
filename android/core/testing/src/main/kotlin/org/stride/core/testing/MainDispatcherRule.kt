package org.stride.core.testing

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * Swaps `Dispatchers.Main` for a test dispatcher so ViewModels can be unit tested. Give each view model over the real data
 * layer to [closing]: a query still answering on Room's thread when Main is reset fails this test and hangs the next one.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(val testDispatcher: TestDispatcher = UnconfinedTestDispatcher()) : TestWatcher() {
    private val opened = mutableListOf<ViewModel>()

    /** [viewModel], closed when the test ends, before `Dispatchers.Main` is reset. */
    fun <T : ViewModel> closing(viewModel: T): T = viewModel.also(opened::add)

    override fun starting(description: Description) = Dispatchers.setMain(testDispatcher)

    override fun finished(description: Description) = try {
        runBlocking {
            withTimeout(CLOSE_TIMEOUT) {
                val closing = launch { opened.forEach { it.closeAndJoin() } }
                // Work on a test dispatcher of its own only ends when the test's clock runs.
                while (closing.isActive) {
                    testDispatcher.scheduler.runCurrent()
                    delay(1.milliseconds)
                }
            }
        }
    } finally {
        opened.clear()
        Dispatchers.resetMain()
    }

    private companion object {
        val CLOSE_TIMEOUT = 20.seconds
    }
}

/** Ends a view model as leaving its screen does, and waits until all it started has ended. */
suspend fun ViewModel.closeAndJoin() = viewModelScope.coroutineContext.job.cancelAndJoin()
