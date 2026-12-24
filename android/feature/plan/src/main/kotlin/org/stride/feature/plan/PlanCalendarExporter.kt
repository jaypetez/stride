package org.stride.feature.plan

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import org.stride.core.common.Dispatcher
import org.stride.core.common.StrideDispatchers
import org.stride.core.shared.plan.PlanCalendar

/** The MIME type of an iCalendar file (RFC 5545). */
internal const val ICS_MIME_TYPE = "text/calendar"

/** The calendar export's folder in the cache dir; `res/xml/plan_calendar_paths.xml` shares only this folder. */
internal const val ICS_CACHE_DIR = "calendar"

/** One file, overwritten on every export, so a re-plan exports the new revision. */
internal const val ICS_FILE_NAME = PlanCalendar.FILE_NAME

/** The FileProvider authority declared in this module's manifest. */
internal fun calendarAuthority(context: Context): String = "${context.packageName}.planfiles"

/**
 * Exports the plan's `.ics` (PLAN-067): writes it to the cache dir and hands it to the user's calendar app through a
 * [FileProvider] content URI with a read grant. No storage or calendar permission: the calendar app imports the file.
 */
class PlanCalendarExporter @Inject constructor(
    @ApplicationContext private val context: Context,
    @Dispatcher(StrideDispatchers.IO) private val io: CoroutineDispatcher
) {
    /** Writes [ics] and returns the chooser intent that shares it. */
    suspend fun export(ics: String, chooserTitle: CharSequence): Intent = withContext(io) {
        val dir = File(context.cacheDir, ICS_CACHE_DIR).apply { mkdirs() }
        val file = File(dir, ICS_FILE_NAME)
        file.writeText(ics, Charsets.UTF_8)
        calendarShareIntent(FileProvider.getUriForFile(context, calendarAuthority(context), file), chooserTitle)
    }

    /** Writes [text] to a document the user picked with the Storage Access Framework. */
    suspend fun save(uri: Uri, text: String) = withContext(io) {
        val stream = checkNotNull(context.contentResolver.openOutputStream(uri, "wt")) { "Could not open the document" }
        stream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }
}

/**
 * A chooser over `ACTION_SEND` of [uri] as `text/calendar`, with `ACTION_VIEW` offered too so calendar apps that only
 * open files appear. Both carry a read-only URI grant; nothing is writable.
 */
internal fun calendarShareIntent(uri: Uri, chooserTitle: CharSequence): Intent {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = ICS_MIME_TYPE
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(ICS_FILE_NAME, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val view = Intent(Intent.ACTION_VIEW).apply {
        setDataAndType(uri, ICS_MIME_TYPE)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(send, chooserTitle).apply {
        putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(view))
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}
