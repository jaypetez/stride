package org.stride.app

import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.io.File
import javax.inject.Inject
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.local.LocalDataCleaner
import org.stride.core.testing.ScreenshotDefaults
import org.xmlpull.v1.XmlPullParser

/** "Delete all data" leaves no file Stride wrote to share. That the wipe runs every cleaner is `ExportAndWipeTest`'s. */
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK], application = HiltTestApplication::class)
class WipeCleanersTest {
    @get:Rule
    val hilt = HiltAndroidRule(this)

    @Inject
    lateinit var cleaners: Set<@JvmSuppressWildcards LocalDataCleaner>

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun aWipeDeletesEverySharedFolderAndNothingElse() {
        hilt.inject()
        val shared = SharedFilesCleaner.FOLDERS.map { File(context.cacheDir, "$it/shared.txt") }
        val other = File(context.cacheDir, "other/kept.txt")
        for (file in shared + other) {
            assertTrue(file.parentFile!!.mkdirs() || file.parentFile!!.isDirectory)
            file.writeText("x")
        }
        runBlocking { cleaners.forEach { it.clean() } }
        for (file in shared) assertFalse(file.parentFile!!.exists(), file.path)
        assertTrue(other.exists(), "only Stride's shared folders")
        runBlocking { cleaners.forEach { it.clean() } }
    }

    /** A new FileProvider folder has to join the wipe. */
    @Test
    fun theWipeKnowsEveryFolderTheAppShares() {
        val info = context.packageManager.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of((PackageManager.GET_PROVIDERS or PackageManager.GET_META_DATA).toLong())
        )
        val folders = info.providers.orEmpty()
            .filter { FileProvider::class.java.isAssignableFrom(Class.forName(it.name)) }
            .flatMap { sharedPaths(it.metaData.getInt("android.support.FILE_PROVIDER_PATHS")) }
        assertEquals(SharedFilesCleaner.FOLDERS, folders.toSet())
    }

    private fun sharedPaths(xml: Int): List<String> = buildList {
        context.resources.getXml(xml).use { parser ->
            while (parser.next() != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType != XmlPullParser.START_TAG || parser.name == "paths") continue
                assertEquals("cache-path", parser.name, "Stride shares from the cache only")
                add(parser.getAttributeValue(null, "path").trimEnd('/'))
            }
        }
    }
}
