package org.stride.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.theme.StrideTheme

/**
 * Why Stride reads health data (INTEG-015). Health Connect requires it: its permission screens open it, through the
 * manifest's rationale action on Android 13 and lower and its VIEW_PERMISSION_USAGE alias from Android 14 on. Other apps
 * can open it too, so it is fixed text: it reads nothing, not even the intent.
 */
class PermissionsRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { StrideTheme { PermissionsRationaleScreen(onBack = ::finish) } }
    }
}

@Composable
fun PermissionsRationaleScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    Scaffold(
        modifier = modifier,
        topBar = { StrideTopAppBar(title = stringResource(R.string.health_rationale_title), onBack = onBack) }
    ) { padding ->
        Column(
            modifier = Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            listOf(
                R.string.health_rationale_runs,
                R.string.health_rationale_wellness,
                R.string.health_rationale_extras,
                R.string.health_rationale_private,
                R.string.health_rationale_control
            ).forEach { Text(stringResource(it), style = MaterialTheme.typography.bodyLarge) }
        }
    }
}
