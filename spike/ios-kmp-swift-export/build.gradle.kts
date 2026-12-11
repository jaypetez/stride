import org.jetbrains.kotlin.gradle.swiftexport.ExperimentalSwiftExportDsl

// Swift export needs Kotlin 2.5.0+: one minor ahead of android/ (2.4.21). That bump is itself a finding.
plugins {
    kotlin("multiplatform") version "2.5.0"
    kotlin("plugin.serialization") version "2.5.0"
}

kotlin {
    iosArm64()
    iosSimulatorArm64()

    export {
        @OptIn(ExperimentalSwiftExportDsl::class)
        swift {
            moduleName = "StrideEngineSwift"
            rootPackage = "org.stride.spike"
            swiftPackageIntegration { }
        }
    }

    sourceSets {
        commonMain {
            // The same Kotlin as the ObjC-interop spike, not a copy.
            kotlin.srcDir("../ios-kmp/src/commonMain/kotlin")
            dependencies {
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.13.0")
            }
        }
    }
}
