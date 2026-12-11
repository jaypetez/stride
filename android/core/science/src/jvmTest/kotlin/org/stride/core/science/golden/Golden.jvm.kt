package org.stride.core.science.golden

import java.io.File
import kotlin.test.fail

/** JVM: the golden directory is the `stride.goldenDir` system property set by Gradle on the `jvmTest` task. */
actual fun readGoldenText(file: String): String {
    val dir = System.getProperty("stride.goldenDir") ?: fail("stride.goldenDir system property is not set")
    return File(dir, file).readText()
}
