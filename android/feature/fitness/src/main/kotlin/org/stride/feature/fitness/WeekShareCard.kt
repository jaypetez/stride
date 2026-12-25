package org.stride.feature.fitness

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.stride.core.designsystem.component.HeroNumber
import org.stride.core.designsystem.component.HeroNumberSize
import org.stride.core.designsystem.component.LeanTag
import org.stride.core.designsystem.component.StrideButton
import org.stride.core.designsystem.component.StrideHero
import org.stride.core.designsystem.theme.HeroTone
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.shared.review.WeekReviewModel

internal const val WEEK_SHARE_SHEET_TAG = "week.share.sheet"
internal const val WEEK_SHARE_SEND_TAG = "week.share.send"

/** The first figures of the week go on the picture: distance, time and runs. Load says little to anyone else. */
private const val SHARED_FIGURES = 3
private const val SHARED_RECORDS = 3

/** What is about to be shared, exactly as it will look, and the button that sends it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WeekShareSheet(review: WeekReviewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val chooser = stringResource(R.string.week_share)
    var sending by remember { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        modifier = Modifier.semantics { testTagsAsResourceId = true }.testTag(WEEK_SHARE_SHEET_TAG)
    ) {
        WeekShareContent(
            review = review,
            sending = sending,
            onSend = { image ->
                sending = true
                scope.launch {
                    val file = withContext(Dispatchers.IO) { writeWeekImage(context, image(), review.weekStart) }
                    context.startActivity(weekShare(context, file, chooser))
                    sending = false
                    onDismiss()
                }
            }
        )
    }
}

/** The sheet's content; [onSend] gets the way to read the picture off the preview. */
@Composable
internal fun WeekShareContent(
    review: WeekReviewModel,
    sending: Boolean,
    onSend: (suspend () -> Bitmap) -> Unit,
    modifier: Modifier = Modifier
) {
    val layer = rememberGraphicsLayer()
    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 16.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = stringResource(R.string.week_share_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.fillMaxWidth().semantics { heading() }
        )
        WeekShareCard(
            review = review,
            modifier = Modifier
                .clip(MaterialTheme.shapes.extraLarge)
                .drawWithContent {
                    layer.record { this@drawWithContent.drawContent() }
                    drawLayer(layer)
                }
        )
        Text(
            text = stringResource(R.string.week_share_privacy),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        StrideButton(
            text = stringResource(R.string.week_share_send),
            onClick = { onSend { layer.toImageBitmap().asAndroidBitmap() } },
            loading = sending,
            modifier = Modifier.fillMaxWidth().testTag(WEEK_SHARE_SEND_TAG)
        )
    }
}

/** The picture. Text keeps its normal size, so everyone sees the same picture whatever the sender's font size. */
@Composable
internal fun WeekShareCard(review: WeekReviewModel, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val dates = stringResource(R.string.date_range, shortDate(review.weekStart), shortDate(review.weekEnd))
    val figures = review.tiles.take(SHARED_FIGURES)
    val records = review.records.take(SHARED_RECORDS)
    val spoken = (
        listOf(stringResource(R.string.week_share_picture), dates, review.headline) +
            figures.map { "${it.label} ${it.valueText}" } + records.map { "${it.label} ${it.timeText}" }
        ).joinToString(". ")
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1f)) {
        StrideHero(
            modifier = modifier.clearAndSetSemantics { contentDescription = spoken },
            tone = HeroTone.Go,
            tag = stringResource(R.string.week_share_tag),
            shape = MaterialTheme.shapes.extraSmall,
            trailing = { Text(text = dates, style = MaterialTheme.typography.labelLarge) }
        ) {
            figures.firstOrNull()?.let { HeroNumber(value = it.valueText, size = HeroNumberSize.Hero, animateChanges = false) }
            Text(text = review.headline, style = MaterialTheme.typography.titleLarge)
            ShareFigures(review, figures.drop(1).map { it.label to it.valueText })
            if (records.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth().background(
                        Color.Black.copy(alpha = 0.24f),
                        MaterialTheme.shapes.medium
                    ).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    LeanTag(text = stringResource(R.string.week_new_record))
                    records.forEach { ShareRow(it.label, it.timeText) }
                }
            }
            Text(
                text = stringResource(R.string.week_share_brand),
                style = MaterialTheme.typography.labelLarge,
                color = StrideTheme.colors.onHeroMuted,
                textAlign = TextAlign.End,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun ColumnScope.ShareFigures(review: WeekReviewModel, figures: List<Pair<String, String>>) {
    val kept = review.keptText?.let { stringResource(R.string.week_kept_label) to it }
    Row(modifier = Modifier.align(Alignment.Start).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        (figures + listOfNotNull(kept)).forEach { (label, value) ->
            Column(Modifier.weight(maxOf(label.length, value.length + 1).toFloat())) {
                Text(text = label, style = MaterialTheme.typography.labelMedium, color = StrideTheme.colors.onHeroMuted)
                HeroNumber(value = value, size = HeroNumberSize.Metric, animateChanges = false)
            }
        }
    }
}

@Composable
private fun ShareRow(label: String, value: String) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(text = label, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Text(text = value, style = StrideTheme.numerals.metric.copy(fontSize = MaterialTheme.typography.titleLarge.fontSize))
    }
}
