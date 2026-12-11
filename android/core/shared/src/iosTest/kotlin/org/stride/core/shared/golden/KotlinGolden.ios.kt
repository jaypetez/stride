package org.stride.core.shared.golden

import kotlin.test.fail
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.toKString
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.stringWithContentsOfFile
import platform.posix.getenv

/**
 * iOS simulator: the golden directory is the `STRIDE_GOLDEN_DIR` environment variable set by Gradle on
 * `iosSimulatorArm64Test` (forwarded into the simulator as `SIMCTL_CHILD_STRIDE_GOLDEN_DIR`), as in core:science.
 */
@OptIn(ExperimentalForeignApi::class)
actual fun readGoldenText(file: String): String {
    val dir = getenv("STRIDE_GOLDEN_DIR")?.toKString()
        ?: getenv("SIMCTL_CHILD_STRIDE_GOLDEN_DIR")?.toKString()
        ?: fail("STRIDE_GOLDEN_DIR environment variable is not set")
    val path = "$dir/$file"
    return NSString.stringWithContentsOfFile(path, NSUTF8StringEncoding, null) ?: fail("cannot read golden file $path")
}

/** iOS never rewrites goldens: the JVM run is the generator, the simulator only compares. */
actual fun writeGoldenText(file: String, text: String): Boolean = false
