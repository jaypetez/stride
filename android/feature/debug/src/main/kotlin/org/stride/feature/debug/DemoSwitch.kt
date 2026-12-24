package org.stride.feature.debug

import java.net.URI
import java.net.URISyntaxException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.stride.core.common.ApplicationScope
import org.stride.core.common.StrideLog
import org.stride.core.data.demo.DemoMode
import org.stride.core.navigation.LinkInterceptor

/** What the "Demo and debug" screen shows. */
data class DemoSwitchState(val active: DemoScenario? = null, val loading: DemoScenario? = null, val failed: Boolean = false)

/** Starts and stops scenarios. It works in the app's scope, so leaving the screen never leaves one half loaded. */
@Singleton
class DemoSwitch @Inject constructor(
    private val demo: DemoMode,
    private val scenarios: LoadedScenarios,
    prefs: ScenarioPrefs,
    @ApplicationScope private val scope: CoroutineScope
) : LinkInterceptor {
    private data class Progress(val loading: DemoScenario? = null, val failed: Boolean = false)

    private val progress = MutableStateFlow(Progress())
    private val switching = Mutex()

    val state: Flow<DemoSwitchState> = combine(prefs.scenario.map(DemoScenario::of), progress) { active, p ->
        DemoSwitchState(active.takeIf { p.loading == null }, p.loading, p.failed)
    }

    /** Loads [scenario], replacing any demo that is on. */
    fun enter(scenario: DemoScenario): Job = scope.launch {
        switching.withLock {
            progress.value = Progress(loading = scenario)
            val loaded = attempt("loading ${scenario.id}") { demo.enterScenario { scenarios.select(scenario) } }
            // Never stay on a half-loaded demo: go back to the real data.
            if (!loaded) attempt("leaving a failed demo") { demo.exit() }
            progress.value = Progress(failed = !loaded)
        }
    }

    /** Back to the real data, plan and preferences. */
    fun exit(): Job = scope.launch {
        switching.withLock {
            val left = attempt("leaving the demo") { demo.exit() }
            progress.value = Progress(failed = !left)
        }
    }

    /**
     * `stride://debug/demo/<scenario>` and `stride://debug/demo/exit`, for tests and `adb`. Only those exact links do
     * anything; all others are left to the app, which opens Today. A scenario can only show made-up data and never
     * touches the real data, so a link from another app or a web page can do no harm.
     */
    override fun intercept(link: String): Boolean {
        val name = scenarioName(link) ?: return false
        if (name == EXIT) {
            exit()
            return true
        }
        enter(DemoScenario.of(name) ?: return false)
        return true
    }

    @Suppress("TooGenericExceptionCaught") // any failure means "not loaded"; cancellation is rethrown
    private suspend fun attempt(what: String, block: suspend () -> Unit): Boolean = try {
        block()
        true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (e: Exception) {
        StrideLog.w("DemoSwitch", "$what failed", e)
        false
    }

    internal companion object {
        const val EXIT = "exit"

        /** The last part of `stride://debug/demo/<name>`, or null for any other link. */
        fun scenarioName(link: String): String? {
            val uri = try {
                URI(link)
            } catch (_: URISyntaxException) {
                return null
            }
            if (uri.scheme != "stride" || uri.rawAuthority != "debug" || uri.rawQuery != null || uri.rawFragment != null) return null
            val path = uri.rawPath.orEmpty().split('/')
            return path.getOrNull(2)?.takeIf { path.size == 3 && path[0].isEmpty() && path[1] == "demo" && it.isNotEmpty() }
        }
    }
}
