package org.stride.core.science.golden

import kotlin.test.fail
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile
import platform.posix.getenv

/**
 * iOS simulator: the golden directory is the `STRIDE_GOLDEN_DIR` environment variable set by Gradle on
 * `iosSimulatorArm64Test` (forwarded into the simulator as `SIMCTL_CHILD_STRIDE_GOLDEN_DIR`). A simulator process
 * reads the host's file system, so this is the same contracts/science-golden checkout the JVM tests read.
 */
@OptIn(ExperimentalForeignApi::class)
actual fun readGoldenText(file: String): String {
    val dir = getenv("STRIDE_GOLDEN_DIR")?.toKString()
        ?: getenv("SIMCTL_CHILD_STRIDE_GOLDEN_DIR")?.toKString()
        ?: fail("STRIDE_GOLDEN_DIR environment variable is not set")
    val path = "$dir/$file"
    return NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null) ?: fail("cannot read golden file $path")
}
