package stride

import org.gradle.api.JavaVersion
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/**
 * Pure Kotlin Multiplatform module shared by Android and iOS (ADR 0012, IOS-012): `core:model`, `core:science` and
 * `core:shared` (IOS-013).
 *
 * Targets `jvm` (what every Android module depends on, exactly as before through `project(":core:…")`),
 * `iosArm64` and `iosSimulatorArm64`. Sources live in `commonMain`/`commonTest`; JVM-only tests go in `jvmTest`.
 * Kotlin/Native iOS targets build only on macOS: elsewhere they are skipped (`kotlin.native.ignoreDisabledTargets`
 * in `android/gradle.properties`), so Windows and Ubuntu builds run the JVM target only and the iOS simulator
 * tests (`iosSimulatorArm64Test`) run in CI's macOS job.
 */
class KmpLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        extensions.configure<KotlinMultiplatformExtension> {
            jvm()
            iosArm64()
            iosSimulatorArm64()
        }
        // The jvm target compiles with the java plugin: keep Java's target in step with Kotlin's JVM 17.
        pluginManager.withPlugin("java-base") {
            extensions.configure<JavaPluginExtension> {
                sourceCompatibility = JavaVersion.VERSION_17
                targetCompatibility = JavaVersion.VERSION_17
            }
        }
        configureKotlinCompile()
        configureQuality()
        tasks.withType<Test>().configureEach { useJUnit() }
        // Keep `:core:science:test` (docs, backlog test plans) working: on the JVM it is `jvmTest`.
        tasks.register("test") {
            group = "verification"
            description = "Runs the JVM tests (jvmTest); iOS simulator tests are iosSimulatorArm64Test, macOS only."
            dependsOn("jvmTest")
        }
        dependencies {
            // kotlin-test in commonTest; KGP adds kotlin-test-junit to jvmTest because of useJUnit().
            add("commonTestImplementation", libs.lib("kotlin-test"))
            add("jvmTestImplementation", libs.lib("junit4"))
        }
    }
}
