import org.jetbrains.kotlin.gradle.plugin.mpp.apple.XCFramework

// Same Kotlin and kotlinx-serialization versions as android/gradle/libs.versions.toml.
plugins {
    kotlin("multiplatform") version "2.4.21"
    kotlin("plugin.serialization") version "2.4.21"
}

kotlin {
    jvmToolchain(21)
    jvm()

    val xcf = XCFramework("StrideEngineSpike")
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "StrideEngineSpike"
            isStatic = true
            xcf.add(this)
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:1.13.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
