package org.stride.app

import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.app.NotificationManagerCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import org.stride.app.navigation.DeepLink
import org.stride.app.navigation.NavigationTarget
import org.stride.app.ui.DemoLockedDialog
import org.stride.app.ui.StrideApp
import org.stride.core.datastore.DemoLock
import org.stride.core.datastore.ThemeChoice
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.navigation.EntryProviderInstaller
import org.stride.core.navigation.LinkInterceptor
import org.stride.core.ui.LocalIs24HourClock
import org.stride.core.ui.LocalUnitSystem
import org.stride.core.ui.checkin.CheckInSheet

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var entryProviderInstallers: Set<@JvmSuppressWildcards EntryProviderInstaller>

    @Inject
    lateinit var linkInterceptors: Set<@JvmSuppressWildcards LinkInterceptor>

    @Inject
    lateinit var demoLock: DemoLock

    private val viewModel: MainActivityViewModel by viewModels()
    private val checkIn: CheckInViewModel by viewModels()

    /** A `stride://` link still to open (NAV-021); cleared once the shell has opened it. */
    private var deepLink by mutableStateOf<NavigationTarget?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        // The system splash stays up until settings load (AUD-037), so neither a blank
        // screen nor onboarding flashes for returning users.
        installSplashScreen().setKeepOnScreenCondition { viewModel.keepSplashOnScreen }
        // targetSdk 36 is always edge-to-edge (ANDF-010); Compose handles the insets.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // After recreation the restored back stacks already hold where the link went.
        if (savedInstanceState == null) deepLink = linkTarget(intent)
        setContent {
            LaunchedEffect(viewModel) {
                viewModel.messages.collect { Toast.makeText(this@MainActivity, it, Toast.LENGTH_LONG).show() }
            }
            LaunchedEffect(checkIn) {
                checkIn.messages.collect { Toast.makeText(this@MainActivity, it, Toast.LENGTH_LONG).show() }
            }
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            when (val current = state) {
                // Hidden behind the splash screen; kept as a themed surface for safety.
                MainUiState.Loading -> StrideTheme { Surface(Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize()) } }

                is MainUiState.Ready -> {
                    val settings = current.settings
                    val dark = settings.theme.isDark()
                    // The bar icons follow the app's own theme, which may differ from the phone's (RVP-044).
                    LaunchedEffect(dark) {
                        WindowCompat.getInsetsController(window, window.decorView).run {
                            isAppearanceLightStatusBars = !dark
                            isAppearanceLightNavigationBars = !dark
                        }
                    }
                    StrideTheme(darkTheme = dark, dynamicColor = settings.dynamicColor) {
                        // Times follow the device's 12/24-hour setting (AUD-034).
                        CompositionLocalProvider(
                            LocalUnitSystem provides settings.unitSystem,
                            LocalIs24HourClock provides DateFormat.is24HourFormat(this)
                        ) {
                            StrideApp(
                                installers = entryProviderInstallers,
                                onboardingComplete = settings.onboardingComplete,
                                demoMode = settings.demoMode,
                                onExitDemo = viewModel::exitDemo,
                                deepLink = deepLink,
                                onDeepLinkHandled = { deepLink = null },
                                onCheckIn = checkIn::open
                            )
                            val sheet by checkIn.state.collectAsStateWithLifecycle()
                            CheckInSheet(state = sheet, onCheckIn = checkIn::checkIn, onDismiss = checkIn::close)
                            DemoLockedDialog(refusals = demoLock.refusals, onExitDemo = viewModel::exitDemo)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.onOpened()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        linkTarget(intent)?.let { deepLink = it }
    }

    /** The target of a `stride://` VIEW intent, or null for any other launch. */
    private fun linkTarget(intent: Intent?): NavigationTarget? {
        val data = intent?.takeIf { it.action == Intent.ACTION_VIEW }?.data ?: return null
        // A notification's buttons, unlike a tap on it, leave it in the shade.
        if (intent.getBooleanExtra(AndroidMorningReportNotifier.EXTRA_DISMISS, false)) {
            NotificationManagerCompat.from(this).cancel(AndroidMorningReportNotifier.NOTIFICATION_ID)
        }
        // Reopened from Recents, Android replays the first intent: an interceptor must not act on it a second time.
        val replayed = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (!replayed && linkInterceptors.any { it.intercept(data.toString()) }) return NavigationTarget.FreshStart
        return DeepLink.target(data.toString())
    }
}

/** Light or dark, as chosen in You → Units and appearance; "as the phone" by default. */
@Composable
private fun ThemeChoice.isDark(): Boolean = when (this) {
    ThemeChoice.SYSTEM -> isSystemInDarkTheme()
    ThemeChoice.LIGHT -> false
    ThemeChoice.DARK -> true
}
