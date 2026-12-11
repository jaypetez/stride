package org.stride.core.shared.golden

import java.io.File
import kotlin.test.fail

private fun goldenDir(): File = File(System.getProperty("stride.goldenDir") ?: fail("stride.goldenDir system property is not set"))

/** JVM: the golden directory is the `stride.goldenDir` system property set by Gradle on `jvmTest`. */
actual fun readGoldenText(file: String): String {
    val f = File(goldenDir(), file)
    if (!f.exists()) fail("$file does not exist: run `./android/gradlew -p android :core:shared:jvmTest -PupdateGoldens=true`")
    return f.readText()
}

/** JVM: `-PupdateGoldens=true` sets `stride.updateGoldens`, and the file is rewritten (LF line endings). */
actual fun writeGoldenText(file: String, text: String): Boolean {
    if (System.getProperty("stride.updateGoldens") != "true") return false
    File(goldenDir(), file).writeText(text)
    return true
}
