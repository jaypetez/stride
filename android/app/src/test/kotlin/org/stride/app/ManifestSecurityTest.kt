package org.stride.app

import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.stride.core.data.healthconnect.HealthConnectPermission
import org.stride.core.data.plan.SavedCheckInStore
import org.stride.core.data.plan.SavedPlanDays
import org.stride.core.testing.ScreenshotDefaults
import org.w3c.dom.Element

/**
 * MASVS L1 network & storage controls (SEC-003) on the merged manifest Robolectric
 * runs, on the source resources, and on the merged *release* manifest that ships
 * in the APK (AUD-040). Backup settings follow ADR 0011 (AUD-041).
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [ScreenshotDefaults.SDK])
class ManifestSecurityTest {
    private val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    private fun xml(file: File): Element = DocumentBuilderFactory.newInstance()
        .apply { isNamespaceAware = true }
        .newDocumentBuilder()
        .parse(file)
        .documentElement

    /** The `<application>` element of the merged release manifest (path passed in by app/build.gradle.kts). */
    private val releaseApplication: Element by lazy {
        val path = assertNotNull(System.getProperty("stride.releaseManifest"), "stride.releaseManifest is not set by the build")
        val manifest = File(path)
        assertTrue(manifest.isFile, "merged release manifest not found at $path")
        xml(manifest).getElementsByTagName("application").item(0) as Element
    }

    private fun Element.androidAttr(name: String): String? = getAttributeNS(ANDROID_NS, name).ifEmpty { null }

    private fun deviceTransferExcludes(): List<Pair<String, String>> {
        val rules = xml(File("src/main/res/xml/data_extraction_rules.xml"))
        val transfer = rules.getElementsByTagName("device-transfer").item(0) as Element
        val excludes = transfer.getElementsByTagName("exclude")
        return (0 until excludes.length).map { i ->
            val e = excludes.item(i) as Element
            e.getAttribute("domain") to e.getAttribute("path")
        }
    }

    @Test
    fun cleartextTrafficIsNotPermitted() {
        val flags = app.applicationInfo.flags
        assertEquals(0, flags and ApplicationInfo.FLAG_USES_CLEARTEXT_TRAFFIC, "usesCleartextTraffic must be off")
        val nsc = File("src/main/res/xml/network_security_config.xml").readText()
        assertTrue(nsc.contains("cleartextTrafficPermitted=\"false\""))
        assertFalse(nsc.contains("cleartextTrafficPermitted=\"true\""))
    }

    @Test
    fun secretsAreExcludedFromBackupAndTransfer() {
        val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        assertTrue(rules.contains("<cloud-backup>"))
        val transfer = deviceTransferExcludes()
        assertTrue("file" to "datastore/stride_secrets.preferences_pb" in transfer)
        assertTrue("sharedpref" to "stride_tink_keyset.xml" in transfer)
        assertTrue("file" to "datastore/${SavedCheckInStore.FILE_NAME}.preferences_pb" in transfer, "the check-in stays on this phone")
        assertTrue("file" to "datastore/${SavedPlanDays.FILE_NAME}.preferences_pb" in transfer, "and so do the days it held")
    }

    @Test
    fun backupIsOffAndTheDatabaseNeverLeavesTheDevice() {
        // ADR 0011: the Room database is not encrypted, so it is never backed up or transferred.
        assertEquals(0, app.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP, "allowBackup must be false")
        assertTrue("database" to "." in deviceTransferExcludes(), "device-to-device transfer must exclude the database")
        val cloud = File(
            "src/main/res/xml/data_extraction_rules.xml"
        ).readText().substringAfter("<cloud-backup>").substringBefore("</cloud-backup>")
        listOf("root", "file", "database", "sharedpref", "external").forEach {
            assertTrue(cloud.contains("<exclude domain=\"$it\" path=\".\" />"), "cloud backup must exclude $it")
        }
    }

    @Test
    fun releaseIsNotDebuggable() {
        // AGP writes android:debuggable="true" into the merged manifest of debuggable variants only.
        assertNull(releaseApplication.androidAttr("debuggable")?.takeIf { it != "false" }, "release must not be debuggable")
        assertNull(releaseApplication.androidAttr("testOnly")?.takeIf { it != "false" }, "release must not be testOnly")
    }

    @Test
    fun releaseManifestKeepsTheStorageAndNetworkControls() {
        assertEquals("false", releaseApplication.androidAttr("allowBackup"))
        assertEquals("@xml/data_extraction_rules", releaseApplication.androidAttr("dataExtractionRules"))
        assertEquals("@xml/backup_rules", releaseApplication.androidAttr("fullBackupContent"))
        assertEquals("@xml/network_security_config", releaseApplication.androidAttr("networkSecurityConfig"))
        assertNull(releaseApplication.androidAttr("usesCleartextTraffic")?.takeIf { it != "false" })
    }

    @Test
    fun calendarExportNeedsNoStorageOrCalendarPermission() {
        // PLAN-067: the plan's .ics is shared from the cache dir through a private FileProvider with a read grant.
        val manifest = releaseApplication.ownerDocument.documentElement
        val permissions = manifest.getElementsByTagName("uses-permission").let { list ->
            (0 until list.length).mapNotNull { (list.item(it) as Element).androidAttr("name") }
        }
        val forbidden = listOf("STORAGE", "MEDIA", "CALENDAR")
        assertTrue(permissions.none { p -> forbidden.any { p.contains(it) } }, "no storage or calendar permission: $permissions")
        val providers = releaseApplication.getElementsByTagName("provider").let { list ->
            (0 until list.length).map { list.item(it) as Element }
        }
        val files = providers.single { it.androidAttr("authorities") == "org.stride.app.planfiles" }
        assertEquals("androidx.core.content.FileProvider", files.androidAttr("name"))
        assertEquals("false", files.androidAttr("exported"))
        assertEquals("true", files.androidAttr("grantUriPermissions"))
    }

    /** INTEG-015: Health Connect is read-only, and only the types Stride reads are declared. */
    @Test
    fun healthPermissionsAreExactlyTheOnesRead() {
        val manifest = releaseApplication.ownerDocument.documentElement
        val declared = manifest.getElementsByTagName("uses-permission").let { list ->
            (0 until list.length).mapNotNull { (list.item(it) as Element).androidAttr("name") }
        }.filter { it.startsWith("android.permission.health.") }
        assertEquals(HealthConnectPermission.entries.map { it.id }.toSet(), declared.toSet())
        assertTrue(declared.none { "WRITE" in it })
    }

    /** Health Connect's permission screens open the rationale: one action up to Android 13, an alias from 14 on. */
    @Test
    fun onlyTheLauncherAndTheHealthRationaleAreExported() {
        fun elements(tag: String) = releaseApplication.getElementsByTagName(tag).let { list ->
            (0 until list.length).map { list.item(it) as Element }
        }
        val stride = (elements("activity") + elements("activity-alias") + elements("service") + elements("receiver") + elements("provider"))
            .filter { it.androidAttr("exported") == "true" && it.androidAttr("name")!!.startsWith("org.stride.") }
            .associate { it.androidAttr("name") to it.androidAttr("permission") }
        assertEquals(
            mapOf<String?, String?>(
                "org.stride.app.MainActivity" to null,
                "org.stride.app.PermissionsRationaleActivity" to null,
                "org.stride.app.ViewPermissionUsageActivity" to "android.permission.START_VIEW_PERMISSION_USAGE"
            ),
            stride
        )
        val actions = elements("action").mapNotNull { it.androidAttr("name") }
        assertTrue("androidx.health.ACTION_SHOW_PERMISSIONS_RATIONALE" in actions)
        assertTrue("android.intent.action.VIEW_PERMISSION_USAGE" in actions)
    }

    /** The morning report follows the phone to a new time zone, also when Stride is not running. */
    @Test
    fun aTimeZoneChangeReachesTheMorningReport() {
        val receivers = releaseApplication.getElementsByTagName("receiver").let { list ->
            (0 until list.length).map { list.item(it) as Element }
        }
        val receiver = receivers.single { it.androidAttr("name") == TimeZoneChangeReceiver::class.java.name }
        val action = receiver.getElementsByTagName("action").item(0) as Element
        assertEquals("android.intent.action.TIMEZONE_CHANGED", action.androidAttr("name"))
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }
}
