package org.stride.feature.settings

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.stride.core.data.repository.OwnedShoe
import org.stride.core.data.repository.ShoeEntry
import org.stride.core.data.repository.ShoeUndo
import org.stride.core.designsystem.component.EmptyState
import org.stride.core.designsystem.component.ErrorState
import org.stride.core.designsystem.component.LeanProgress
import org.stride.core.designsystem.component.LoadingState
import org.stride.core.designsystem.component.RowGroup
import org.stride.core.designsystem.component.SectionHeader
import org.stride.core.designsystem.component.StatusPill
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideOutlinedButton
import org.stride.core.designsystem.component.StrideSheet
import org.stride.core.designsystem.component.StrideTextButton
import org.stride.core.designsystem.component.StrideTopAppBar
import org.stride.core.designsystem.component.SwitchRow
import org.stride.core.designsystem.component.isolated
import org.stride.core.designsystem.icon.StrideIcon
import org.stride.core.designsystem.icon.vector
import org.stride.core.designsystem.theme.StrideTone
import org.stride.core.designsystem.theme.markColor
import org.stride.core.model.UnitSystem
import org.stride.core.navigation.LocalNavigator
import org.stride.core.science.shoes.DEFAULT_SHOE_RETIRE_KM
import org.stride.core.science.shoes.MAX_SHOE_RETIRE_KM
import org.stride.core.science.shoes.ShoeStatus
import org.stride.core.shared.shoes.ShoeDistances
import org.stride.core.ui.Format
import org.stride.core.ui.R as CoreUiR

/** Test tags of the Shoes page (docs/design/revamp/TESTTAGS.md). */
object ShoesTags {
    const val PAGE = "shoes.page"
    const val ADD = "shoes.add"

    /** Every pair's row, in use or retired. */
    const val ROW = "shoes.row"
    const val SHEET = "shoes.sheet"
    const val NAME = "shoes.name"
    const val START = "shoes.start"
    const val LIMIT = "shoes.limit"
    const val DEFAULT = "shoes.default"
    const val RACES = "shoes.races"
    const val SAVE = "shoes.save"
    const val RETIRE = "shoes.retire"
    const val USE_AGAIN = "shoes.useAgain"
    const val DELETE = "shoes.delete"
}

data class ShoesActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onSave: (ShoeEntry) -> Unit = {},
    val onRetire: (String) -> Unit = {},
    val onUseAgain: (String) -> Unit = {},
    val onDelete: (String) -> Unit = {},
    val onUndo: (ShoeUndo) -> Unit = {},
    val onMessageShown: (ShoesMessage) -> Unit = {}
)

@Composable
fun ShoesFlow(modifier: Modifier = Modifier, viewModel: ShoesViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    ShoesScreen(
        state = state,
        actions = ShoesActions(
            onBack = { navigator.goBack() },
            onRetry = viewModel::retry,
            onSave = viewModel::save,
            onRetire = viewModel::retire,
            onUseAgain = viewModel::useAgain,
            onDelete = viewModel::delete,
            onUndo = viewModel::undo,
            onMessageShown = viewModel::messageShown
        ),
        modifier = modifier
    )
}

private suspend fun SnackbarHostState.show(message: ShoesMessage, context: Context, onUndo: (ShoeUndo) -> Unit) {
    val (text, undo) = when (message) {
        is ShoesMessage.Retired -> context.getString(R.string.shoes_retired_done, message.undo.name) to message.undo
        is ShoesMessage.Deleted -> context.getString(R.string.shoes_deleted, message.undo.name) to message.undo
        ShoesMessage.Failed -> context.getString(R.string.shoes_failed) to null
    }
    if (undo == null) {
        showSnackbar(text)
        return
    }
    val result = showSnackbar(text, actionLabel = context.getString(R.string.shoes_undo), duration = SnackbarDuration.Long)
    if (result == SnackbarResult.ActionPerformed) onUndo(undo)
}

/** The pairs in use with how far each has gone, the retired ones apart, and a sheet to add or change one. */
@Composable
fun ShoesScreen(state: ShoesUiState, actions: ShoesActions, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val currentActions by rememberUpdatedState(actions)
    LaunchedEffect(state.message) {
        // Turning the phone ends this before the message counts as shown, so the new screen shows it again.
        state.message?.let { message ->
            snackbar.show(message, context) { currentActions.onUndo(it) }
            currentActions.onMessageShown(message)
        }
    }
    // The id of the pair in the sheet, NEW for a new one; null while it is closed.
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    val onAdd = { editing = NEW }
    Scaffold(
        modifier = modifier,
        topBar = { StrideTopAppBar(title = stringResource(R.string.shoes_title), onBack = actions.onBack) },
        snackbarHost = { SnackbarHost(snackbar) }
    ) { padding ->
        when {
            state.loadFailed -> ErrorState(
                title = stringResource(CoreUiR.string.load_error_title),
                message = stringResource(CoreUiR.string.load_error_message),
                onRetry = actions.onRetry,
                modifier = Modifier.padding(padding)
            )

            state.isLoading -> LoadingState(Modifier.padding(padding).fillMaxSize())

            else -> Column(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .testTag(ShoesTags.PAGE)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (state.shoes.isEmpty()) {
                    EmptyState(
                        title = stringResource(R.string.shoes_empty_title),
                        message = stringResource(R.string.shoes_empty_text),
                        icon = StrideIcon.Sneaker.vector,
                        actionLabel = stringResource(R.string.shoes_add),
                        onAction = onAdd
                    )
                } else {
                    ShoeLists(state, onAdd, onEdit = { editing = it.mileage.id })
                }
            }
        }
    }
    val shoe = state.shoes.firstOrNull { it.mileage.id == editing }
    if (shoe != null || editing == NEW) {
        val close = { editing = null }
        StrideSheet(
            onDismiss = close,
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.testTag(ShoesTags.SHEET)
        ) {
            ShoeForm(
                shoe = shoe,
                units = state.units,
                firstDefault = state.shoes.none { it.mileage.primary },
                actions = actions.copy(
                    onSave = {
                        close()
                        actions.onSave(it)
                    },
                    onRetire = {
                        close()
                        actions.onRetire(it)
                    },
                    onUseAgain = {
                        close()
                        actions.onUseAgain(it)
                    },
                    onDelete = {
                        close()
                        actions.onDelete(it)
                    }
                )
            )
        }
    }
}

private const val NEW = "new"

@Composable
private fun ShoeLists(state: ShoesUiState, onAdd: () -> Unit, onEdit: (OwnedShoe) -> Unit) {
    Text(
        stringResource(if (state.shoes.any { it.mileage.primary }) R.string.shoes_hint else R.string.shoes_hint_no_default),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    if (state.inUse.isNotEmpty()) RowGroup { state.inUse.forEach { ShoeRow(it, state.units, onClick = { onEdit(it) }) } }
    StrideOutlinedButton(stringResource(R.string.shoes_add), onClick = onAdd, modifier = Modifier.testTag(ShoesTags.ADD))
    if (state.retired.isNotEmpty()) {
        SectionHeader(stringResource(R.string.shoes_retired))
        RowGroup { state.retired.forEach { ShoeRow(it, state.units, onClick = { onEdit(it) }) } }
    }
}

/** One pair: its name, what it is for, how far it has gone and what is left. One target that opens the sheet. */
@Composable
private fun ShoeRow(shoe: OwnedShoe, units: UnitSystem, onClick: () -> Unit) {
    val mileage = shoe.mileage
    val runs = pluralStringResource(R.plurals.shoes_runs, mileage.activityCount, mileage.activityCount)
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().testTag(ShoesTags.ROW),
        color = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(isolated(mileage.name), style = MaterialTheme.typography.titleMedium)
            if (mileage.retired) {
                Text(
                    isolated("${distanceText(mileage.distanceKm, units)} · $runs"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted
                )
            } else {
                ShoePills(shoe)
                LeanProgress(mileage.fraction.toFloat())
                Text(
                    isolated(
                        stringResource(
                            R.string.shoes_distance,
                            Format.distance(mileage.distanceKm * M_PER_KM, units, 0),
                            distanceText(mileage.retireLimitKm, units)
                        )
                    ),
                    style = MaterialTheme.typography.bodyLarge
                )
                // Once the limit is reached the pill says so, and nothing is left to count.
                val left = stringResource(R.string.shoes_left, distanceText(mileage.remainingKm, units))
                Text(
                    isolated(if (mileage.status == ShoeStatus.RETIRE) runs else "$runs · $left"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = muted
                )
            }
        }
    }
}

@Composable
private fun ShoePills(shoe: OwnedShoe) {
    val status = when (shoe.mileage.status) {
        ShoeStatus.OK -> null
        ShoeStatus.WARN -> R.string.shoes_status_warn
        ShoeStatus.RETIRE -> R.string.shoes_status_retire
    }
    if (status == null && !shoe.mileage.primary && !shoe.forRaces) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (shoe.mileage.primary) StatusPill(stringResource(R.string.shoes_default), StrideTone.Accent.markColor())
        if (shoe.forRaces) StatusPill(stringResource(R.string.shoes_for_races), StrideTone.Neutral.markColor())
        if (status != null) StatusPill(stringResource(status), StrideTone.Caution.markColor())
    }
}

/** What the sheet holds: adds a pair when [shoe] is null, else changes it. [firstDefault] offers a new pair as the default. */
@Composable
internal fun ShoeForm(shoe: OwnedShoe?, units: UnitSystem, firstDefault: Boolean, actions: ShoesActions, modifier: Modifier = Modifier) {
    val retired = shoe?.mileage?.retired == true
    val storedStart = shoe?.startKm ?: 0.0
    val storedLimit = shoe?.mileage?.retireLimitKm ?: DEFAULT_SHOE_RETIRE_KM
    var name by rememberSaveable { mutableStateOf(shoe?.mileage?.name.orEmpty()) }
    var start by rememberSaveable { mutableStateOf(ShoeDistances.fieldText(storedStart, units)) }
    var limit by rememberSaveable { mutableStateOf(ShoeDistances.fieldText(storedLimit, units)) }
    var isDefault by rememberSaveable { mutableStateOf(shoe?.mileage?.primary ?: firstDefault) }
    var forRaces by rememberSaveable { mutableStateOf(shoe?.forRaces ?: false) }
    val startKm = typedKm(start, storedStart, units)?.takeIf { it <= MAX_SHOE_RETIRE_KM }
    val limitKm = typedKm(limit, storedLimit, units)?.takeIf { it > 0 && it <= MAX_SHOE_RETIRE_KM }
    Column(
        modifier = modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = stringResource(if (shoe == null) R.string.shoes_add else R.string.shoes_edit),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() }
        )
        OutlinedTextField(
            value = name,
            onValueChange = { name = it.take(MAX_NAME) },
            label = { Text(stringResource(R.string.shoes_name)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().testTag(ShoesTags.NAME)
        )
        DistanceField(
            start,
            { start = it },
            stringResource(R.string.shoes_start, Format.distanceUnit(units)),
            stringResource(R.string.shoes_start_hint),
            startKm != null,
            Modifier.testTag(ShoesTags.START)
        )
        DistanceField(
            limit,
            { limit = it },
            stringResource(R.string.shoes_limit, Format.distanceUnit(units)),
            stringResource(R.string.shoes_limit_hint),
            limitKm != null,
            Modifier.testTag(ShoesTags.LIMIT)
        )
        RowGroup {
            if (!retired) {
                SwitchRow(
                    title = stringResource(R.string.shoes_default_switch),
                    subtitle = stringResource(R.string.shoes_default_switch_text),
                    checked = isDefault,
                    onChange = { isDefault = it },
                    modifier = Modifier.testTag(ShoesTags.DEFAULT)
                )
            }
            SwitchRow(
                title = stringResource(R.string.shoes_races_switch),
                subtitle = stringResource(R.string.shoes_races_switch_text),
                checked = forRaces,
                onChange = { forRaces = it },
                modifier = Modifier.testTag(ShoesTags.RACES)
            )
        }
        StrideButton(
            text = stringResource(R.string.shoes_save),
            enabled = name.isNotBlank() && startKm != null && limitKm != null,
            onClick = {
                if (startKm != null && limitKm != null) {
                    actions.onSave(ShoeEntry(shoe?.mileage?.id, name, startKm, limitKm, isDefault && !retired, forRaces))
                }
            },
            modifier = Modifier.fillMaxWidth().testTag(ShoesTags.SAVE)
        )
        if (shoe != null) ExistingShoeButtons(shoe, actions)
    }
}

@Composable
private fun ExistingShoeButtons(shoe: OwnedShoe, actions: ShoesActions) {
    val id = shoe.mileage.id
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (shoe.mileage.retired) {
            StrideTextButton(
                stringResource(R.string.shoes_use_again),
                onClick = { actions.onUseAgain(id) },
                modifier = Modifier.testTag(ShoesTags.USE_AGAIN)
            )
        } else {
            StrideTextButton(
                stringResource(R.string.shoes_retire),
                onClick = { actions.onRetire(id) },
                modifier = Modifier.testTag(ShoesTags.RETIRE)
            )
        }
        StrideTextButton(
            stringResource(R.string.shoes_delete),
            onClick = { actions.onDelete(id) },
            modifier = Modifier.testTag(ShoesTags.DELETE)
        )
    }
}

@Composable
private fun DistanceField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    hint: String,
    valid: Boolean,
    modifier: Modifier = Modifier
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.take(MAX_DIGITS)) },
        label = { Text(label) },
        supportingText = { Text(if (valid) hint else stringResource(R.string.shoes_distance_error)) },
        isError = !valid,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Next),
        modifier = modifier.fillMaxWidth()
    )
}

/** The typed distance in km. Text left as it was shown keeps [storedKm] itself, so saving again never rounds it. */
private fun typedKm(text: String, storedKm: Double, units: UnitSystem): Double? =
    if (text == ShoeDistances.fieldText(storedKm, units)) storedKm else ShoeDistances.parseKm(text, units)

private fun distanceText(km: Double, units: UnitSystem): String = Format.distanceWithUnit(km * M_PER_KM, units, 0)

private const val M_PER_KM = 1000.0
private const val MAX_NAME = 60
private const val MAX_DIGITS = 8
