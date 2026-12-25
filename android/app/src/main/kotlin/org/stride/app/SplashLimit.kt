package org.stride.app

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import org.stride.core.designsystem.component.LoadingState

/** The longest the system splash waits for the settings. Reading them normally takes a few milliseconds. */
internal const val SPLASH_LIMIT_MS = 3_000L

/**
 * Whether the system splash stays up: while [loading], but never past [SPLASH_LIMIT_MS]. While it stays, Android
 * redraws the window on every frame, so a settings read that stalls would otherwise freeze the app on its logo
 * and drain the battery.
 */
internal class SplashLimit(private val nowMs: () -> Long = SystemClock::uptimeMillis, private val loading: () -> Boolean) {
    private val endsAtMs = nowMs() + SPLASH_LIMIT_MS

    fun keepSplash(): Boolean = loading() && nowMs() < endsAtMs
}

/** What is behind the splash: an empty themed surface, and "Loading" once the splash has given up waiting. */
@Composable
internal fun LoadingShell() {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(SPLASH_LIMIT_MS)
        late = true
    }
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { if (late) LoadingState() }
    }
}
