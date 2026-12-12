package stride

import com.android.build.api.dsl.TestExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

/**
 * A `com.android.test` module (ANDF-011: `:benchmarks`, the Baseline Profile generator
 * and the Macrobenchmarks). It runs only on a device, so it gets the SDK levels and the
 * static analysis of every other module, but no unit tests or coverage floor.
 */
class AndroidTestConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("com.android.test")
        extensions.configure<TestExtension> {
            compileSdk {
                version = release(StrideSdk.COMPILE_SDK) { minorApiLevel = StrideSdk.COMPILE_SDK_MINOR }
            }
            defaultConfig {
                minSdk = StrideSdk.MIN_SDK
                targetSdk = StrideSdk.TARGET_SDK
                testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
            }
            compileOptions {
                sourceCompatibility = StrideSdk.JAVA_VERSION
                targetCompatibility = StrideSdk.JAVA_VERSION
            }
            namespace = "org.stride." + path.removePrefix(":").replace(':', '.').replace('-', '_')
        }
        configureKotlinCompile()
        configureQuality()
    }
}
