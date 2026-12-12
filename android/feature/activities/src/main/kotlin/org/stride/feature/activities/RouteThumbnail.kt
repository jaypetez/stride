package org.stride.feature.activities

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.stride.core.science.route.Polyline
import org.stride.core.science.route.Route

const val ROUTE_THUMBNAIL_TAG = "route-thumbnail"

/** At most this many points per runs-list thumbnail (core's simplification), so a row draws a short path. */
const val THUMBNAIL_MAX_POINTS = 64

/**
 * The thumbnail line for a stored route (MAP-012): decoded, the privacy trim (MAP-003) applied, then simplified to
 * [THUMBNAIL_MAX_POINTS] by core:science. Null when there is no line left to draw.
 */
internal fun thumbnailRoute(polyline: String, trimM: Int?): Route? = Polyline.route(polyline)
    ?.let { Polyline.trimmedRoute(it, Polyline.routeTrimSetting(trimM).toDouble()) }
    ?.let { Polyline.routeFromPoints(it.points, maxPoints = THUMBNAIL_MAX_POINTS) }

/**
 * A small offline drawing of a run's route for the runs list (MAP-012): no tiles, no network. The projection
 * ([Polyline.project]) and the path are built once per size in [drawWithCache], so scrolling only redraws a
 * cached path. Decorative: the row's text describes the run.
 */
@Composable
fun RouteThumbnail(route: Route, modifier: Modifier = Modifier, size: Dp = 48.dp) {
    val line = MaterialTheme.colorScheme.primary
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .testTag(ROUTE_THUMBNAIL_TAG)
            .drawWithCache {
                val p = Polyline.project(route, this.size.width, this.size.height, 6.dp.toPx())
                val path = Path().apply {
                    moveTo(p.xs[0], p.ys[0])
                    for (i in 1 until p.xs.size) lineTo(p.xs[i], p.ys[i])
                }
                val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                onDrawBehind { drawPath(path, line, style = stroke) }
            }
    )
}
