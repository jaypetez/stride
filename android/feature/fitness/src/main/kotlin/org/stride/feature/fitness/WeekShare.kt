package org.stride.feature.fitness

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

/*
 * Sharing a week as a picture. The picture is drawn and written on the phone, holds only what the preview shows (no name,
 * route, heart rate or sleep), and leaves only when the runner picks an app to send it with.
 */

/** The pictures' folder in the cache dir; `res/xml/week_image_paths.xml` shares only this folder. */
internal const val WEEK_IMAGE_DIR = "week-images"

private const val IMAGE_TYPE = "image/png"
private const val PNG_QUALITY = 100

/** The FileProvider for week pictures: its own class, so it merges beside the app's other providers. */
class WeekImageProvider : FileProvider()

internal fun weekImageAuthority(context: Context): String = "${context.packageName}.weekimages"

/** Writes [image] as `stride-week-<monday>.png`, the only file in its folder. Call off the main thread. */
internal fun writeWeekImage(context: Context, image: Bitmap, monday: String): File {
    val dir = File(context.cacheDir, WEEK_IMAGE_DIR).apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() }
    return File(dir, "stride-week-$monday.png").also { file ->
        FileOutputStream(file).use { image.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, it) }
    }
}

/** A chooser that sends the picture at [uri] with a read-only grant; no permission is needed. */
internal fun weekShareIntent(uri: Uri, fileName: String, chooserTitle: CharSequence): Intent {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = IMAGE_TYPE
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(fileName, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(send, chooserTitle).apply { addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
}

internal fun weekShare(context: Context, file: File, chooserTitle: CharSequence): Intent =
    weekShareIntent(FileProvider.getUriForFile(context, weekImageAuthority(context), file), file.name, chooserTitle)
