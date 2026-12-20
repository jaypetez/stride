package org.stride.core.ui.watch

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import org.stride.core.science.model.WorkoutSuggestion
import org.stride.core.shared.plan.FitWorkout

/** The workout files' folder in the cache dir; `res/xml/workout_file_paths.xml` shares only this folder. */
internal const val WORKOUT_CACHE_DIR = "workouts"

/**
 * The FileProvider that shares workout files, declared in core:ui's manifest with `res/xml/workout_file_paths.xml` as
 * its paths. Its own class, so it merges next to feature:plan's calendar provider without a manifest conflict.
 */
class WorkoutFileProvider : FileProvider()

/** The authority of [WorkoutFileProvider]. */
fun workoutFileAuthority(context: Context): String = "${context.packageName}.workoutfiles"

/**
 * PLAN-069: writes [session]'s Garmin FIT workout (core:shared's [FitWorkout], the bytes the CLI and API write) to the
 * cache dir as `YYYY-MM-DD-<slug>.fit` and returns it, or null when the session has no workout (no steps and not the
 * race). Earlier files are removed, so the folder holds only the last one. Call off the main thread.
 */
fun writeWorkoutFile(context: Context, session: WorkoutSuggestion, date: String): File? {
    val bytes = FitWorkout.encode(session, date) ?: return null
    val dir = File(context.cacheDir, WORKOUT_CACHE_DIR).apply { mkdirs() }
    dir.listFiles()?.forEach { it.delete() }
    return File(dir, FitWorkout.fileName(session, date)).apply { writeBytes(bytes) }
}

/**
 * A chooser over `ACTION_SEND` of [uri] as `application/vnd.ant.fit` with a read-only URI grant, for a file manager,
 * Garmin's app or a USB tool to take the file to the watch. Nothing is writable and no permission is needed.
 */
fun workoutShareIntent(uri: Uri, fileName: String, chooserTitle: CharSequence): Intent {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = FitWorkout.MIME_TYPE
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_TITLE, fileName)
        clipData = ClipData.newRawUri(fileName, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(send, chooserTitle).apply { addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
}

/** Writes [session]'s workout file and returns the chooser that shares it, or null without a workout. */
fun workoutShare(context: Context, session: WorkoutSuggestion, date: String, chooserTitle: CharSequence): Intent? {
    val file = writeWorkoutFile(context, session, date) ?: return null
    return workoutShareIntent(FileProvider.getUriForFile(context, workoutFileAuthority(context), file), file.name, chooserTitle)
}
