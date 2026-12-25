package org.stride.feature.race

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.ui.R as CoreUiR

/** Where a [FormDialog] is drawn. */
internal fun interface FormWindow {
    @Composable
    fun Show(title: String, onDismiss: () -> Unit, confirm: @Composable () -> Unit, form: @Composable () -> Unit)
}

/**
 * A dialog window. A test can draw the form in the page instead: with a text field in a dialog window, Compose never
 * reports idle under Robolectric.
 */
internal val LocalFormWindow = staticCompositionLocalOf {
    FormWindow { title, onDismiss, confirm, form ->
        AlertDialog(
            modifier = Modifier.dialogTags(),
            onDismissRequest = onDismiss,
            title = { Text(title) },
            text = form,
            confirmButton = confirm,
            dismissButton = { StrideTextButton(text = stringResource(CoreUiR.string.common_cancel), onClick = onDismiss) }
        )
    }
}

/** A dialog with a [form] to type in, [confirm] to save it, and Cancel. */
@Composable
internal fun FormDialog(title: String, onDismiss: () -> Unit, confirm: @Composable () -> Unit, form: @Composable () -> Unit) {
    LocalFormWindow.current.Show(title, onDismiss, confirm, form)
}
