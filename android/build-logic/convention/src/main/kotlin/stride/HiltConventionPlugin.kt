package stride

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.dependencies

/**
 * Hilt via KSP. Android modules get the Hilt Gradle plugin; pure JVM modules
 * (stride.jvm.library) only get hilt-core + the compiler.
 */
class HiltConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply(libs.pluginId("ksp"))
        // Dagger 2.61 (the latest) reads Kotlin metadata with a kotlin-metadata-jvm that stops at 2.4, and fails on
        // classes Kotlin 2.5 compiled ("maximum supported version is 2.4.0"). Its processors, the Hilt plugin's
        // aggregating task included, take the metadata reader of the Kotlin in use. Drop this once Dagger supports it.
        val kotlinVersion = libs.findVersion("kotlin").get().requiredVersion
        configurations.configureEach {
            resolutionStrategy.eachDependency {
                if (requested.group == "org.jetbrains.kotlin" && requested.name == "kotlin-metadata-jvm") {
                    useVersion(kotlinVersion)
                    because("Dagger's own kotlin-metadata-jvm cannot read Kotlin $kotlinVersion metadata")
                }
            }
        }
        dependencies {
            add("ksp", libs.lib("hilt-compiler"))
        }
        pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
            dependencies { add("implementation", libs.lib("hilt-core")) }
        }
        pluginManager.withPlugin("com.android.base") {
            pluginManager.apply(libs.pluginId("hilt"))
            dependencies {
                add("implementation", libs.lib("hilt-android"))
                add("testImplementation", libs.lib("hilt-android-testing"))
                add("kspTest", libs.lib("hilt-compiler"))
            }
        }
    }
}
