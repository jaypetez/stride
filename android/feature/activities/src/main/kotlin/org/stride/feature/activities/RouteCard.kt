package org.stride.feature.activities

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.stride.core.designsystem.component.StrideCard
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.science.route.Polyline
import org.stride.core.science.route.Route

const val ROUTE_CANVAS_TAG = "route-canvas"

/**
 * The run's route (RACE-006), drawn offline on a plain background from core's projected
 * points: no tiles, no network. Start and finish are marked. Callers show this card only
 * when the activity has a GPS route; no route means no card.
 */
@Composable
fun RouteCard(route: Route, modifier: Modifier = Modifier) {
    val line = MaterialTheme.colorScheme.primary
    val start = StrideTheme.colors.positive
    val finish = StrideTheme.colors.warning
    val ring = MaterialTheme.colorScheme.surface
    val description = stringResource(R.string.run_route_description)
    StrideCard(modifier = modifier, title = stringResource(R.string.run_route), subtitle = stringResource(R.string.run_route_subtitle)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .testTag(ROUTE_CANVAS_TAG)
                .semantics { contentDescription = description }
        ) {
            val pad = 16.dp.toPx()
            val p = Polyline.project(route, size.width, size.height, pad)
            val path = Path().apply {
                moveTo(p.xs[0], p.ys[0])
                for (i in 1 until p.xs.size) lineTo(p.xs[i], p.ys[i])
            }
            drawPath(path, line, style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            // On a loop the ends coincide: the larger start dot stays visible as a ring
            // around the finish dot drawn on top of it.
            val s = Offset(p.xs.first(), p.ys.first())
            val f = Offset(p.xs.last(), p.ys.last())
            drawCircle(ring, radius = 9.dp.toPx(), center = s)
            drawCircle(start, radius = 7.dp.toPx(), center = s)
            drawCircle(ring, radius = 4.5.dp.toPx(), center = f)
            drawCircle(finish, radius = 3.5.dp.toPx(), center = f)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Key(start)
            Text(stringResource(R.string.run_route_start), style = MaterialTheme.typography.bodySmall)
            Key(finish)
            Text(stringResource(R.string.run_route_finish), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Key(color: Color) {
    Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(color))
}
