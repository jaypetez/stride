package org.stride.feature.race

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.stride.core.designsystem.component.TabularNumber
import org.stride.core.designsystem.theme.StrideTheme
import org.stride.core.shared.race.PaceBand

/** The only cache folder this feature shares; `res/xml/pace_band_paths.xml` names it. */
const val PACE_BAND_DIR = "pacebands"
private const val PACE_BAND_FILE = "pace-band.png"
private const val PNG_QUALITY = 100

/** Its own class, so it merges next to the app's other file providers. */
class PaceBandFileProvider : FileProvider()

/** Writes the band's picture to the cache dir, replacing the last one. */
internal fun writePaceBand(context: Context, image: Bitmap): File {
    val dir = File(context.cacheDir, PACE_BAND_DIR).apply { mkdirs() }
    // Drawn on the GPU, a bitmap may be a hardware one, which cannot be compressed.
    val readable = if (image.config == Bitmap.Config.HARDWARE) image.copy(Bitmap.Config.ARGB_8888, false) else image
    return File(dir, PACE_BAND_FILE).apply { outputStream().use { readable.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, it) } }
}

/** A chooser for the band's picture with a read-only grant. */
internal suspend fun paceBandShare(context: Context, image: ImageBitmap, title: String): Intent {
    val file = withContext(Dispatchers.IO) { writePaceBand(context, image.asAndroidBitmap()) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.pacebands", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(send, title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
}

private val Ink = Color(0xFF0B1220)
private val Rule = Color(0xFFCBD5E1)

/**
 * The band to print or keep on the lock screen: dark on white in both themes, at a fixed text size, so the shared
 * picture is always the same.
 */
@Composable
internal fun PaceBandPicture(band: PaceBand, footer: String, layer: GraphicsLayer, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, 1f)) {
        Column(
            modifier = modifier
                .width(240.dp)
                .semantics(mergeDescendants = true) {}
                .drawWithContent {
                    layer.record { this@drawWithContent.drawContent() }
                    drawLayer(layer)
                }
                .background(Color.White)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(text = band.title, style = StrideTheme.numerals.stat, color = Ink)
            Text(text = band.strategyText, style = MaterialTheme.typography.bodySmall, color = Ink)
            band.rows.forEach { row ->
                HorizontalDivider(color = Rule)
                Row(modifier = Modifier.fillMaxWidth()) {
                    Text(text = row.label, style = MaterialTheme.typography.bodyMedium, color = Ink, modifier = Modifier.weight(1f))
                    TabularNumber(row.timeText, StrideTheme.numerals.row.copy(fontWeight = FontWeight.Bold), color = Ink)
                }
            }
            Text(text = footer, style = MaterialTheme.typography.labelSmall, color = Ink)
        }
    }
}
