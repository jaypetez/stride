package org.stride.feature.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import org.stride.core.data.metrics.ScienceMetricsRecomputer
import org.stride.core.data.plan.PlanAdaptation
import org.stride.core.data.repository.ActivityRepository
import org.stride.core.datastore.UserPreferences
import org.stride.core.designsystem.component.GroupItem
import org.stride.core.designsystem.component.RowGroup
import org.stride.core.designsystem.component.SectionHeader
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.model.UnitSystem
import org.stride.core.science.model.HrZone
import org.stride.core.science.model.PaceZone
import org.stride.core.science.model.Zones
import org.stride.core.science.zones.computeZones
import org.stride.core.shared.today.PAUSED_FOR_NOW
import org.stride.core.ui.Format

/** The zones the engine works out from the saved profile and, where that is blank, from the runs (RVP-044). */
@HiltViewModel
class ZonesViewModel @Inject constructor(
    prefs: UserPreferences,
    activities: ActivityRepository,
    recomputer: ScienceMetricsRecomputer,
    adaptation: PlanAdaptation
) : ViewModel() {
    /** Worked out again whenever the profile or a run changes; null until they are read. */
    val zones: StateFlow<Zones?> = combine(prefs.settings, activities.observeActivities()) { _, _ ->
        computeZones(recomputer.resolvedProfile())
    }
        // An unreadable profile is the page's own error state.
        .catch { }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), null)

    /** A check-in stops training: the pace zones are not shown. Null until that is known: the page waits for it. */
    val stopped: StateFlow<Boolean?> = adaptation.hold.map<_, Boolean?> { it.stopped }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_AFTER_MS), null)
}

private const val STOP_AFTER_MS = 5_000L

/** Speeds at or under this are "no lower bound" (the easiest zone starts at a standstill). */
private const val NO_LOWER_SPEED = 0.05

@Composable
internal fun ZoneTable(zones: Zones, units: UnitSystem, modifier: Modifier = Modifier, stopped: Boolean = false) {
    val colors = StrideTheme.colors.zones
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionHeader(stringResource(R.string.settings_zones))
        val none = zones.hr.isEmpty() && zones.pace.isEmpty()
        Text(
            stringResource(if (none) R.string.settings_zones_none else R.string.settings_zones_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (none) return@Column
        RowGroup {
            if (zones.hr.isNotEmpty()) {
                GroupItem {
                    Text(stringResource(R.string.settings_zones_heart_rate), style = MaterialTheme.typography.titleSmall)
                    zones.hr.forEach { ZoneRow(it.zone.toString(), it.name, it.range(), colors[it.zone - 1]) }
                }
            }
            if (zones.pace.isNotEmpty()) {
                GroupItem {
                    Text(
                        stringResource(R.string.settings_zones_pace, Format.paceUnit(units)),
                        style = MaterialTheme.typography.titleSmall
                    )
                    if (stopped) Text(PAUSED_FOR_NOW, style = MaterialTheme.typography.bodyMedium)
                    zones.pace.takeUnless { stopped }.orEmpty().forEach {
                        ZoneRow(it.label.name, it.name, it.range(units, last = it == zones.pace.last()), colors[it.zone - 1])
                    }
                }
            }
        }
    }
}

@Composable
private fun HrZone.range(): String = if (minBpm <= 0) {
    stringResource(R.string.settings_zones_below, Format.number(maxBpm, 0))
} else {
    stringResource(R.string.settings_zones_range, Format.number(minBpm, 0), Format.number(maxBpm, 0))
}

@Composable
private fun PaceZone.range(units: UnitSystem, last: Boolean): String {
    val slow = Format.pace(minSpeedMps, units)
    val fast = Format.pace(maxSpeedMps, units)
    return when {
        // The engine closes the fastest zone with a speed nobody runs at.
        last -> stringResource(R.string.settings_zones_faster, slow)

        minSpeedMps <= NO_LOWER_SPEED -> stringResource(R.string.settings_zones_slower, fast)

        else -> stringResource(R.string.settings_zones_between, slow, fast)
    }
}

/** The colour is only the second cue: the number or letter and the name say which zone it is. */
@Composable
private fun ZoneRow(tag: String, name: String, range: String, color: Color) {
    Row(
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Canvas(Modifier.size(width = 4.dp, height = 24.dp)) { drawRoundRect(color, cornerRadius = CornerRadius(size.width / 2)) }
        Text(tag, style = StrideTheme.numerals.row, modifier = Modifier.widthIn(min = 14.dp))
        Text(name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(range, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
