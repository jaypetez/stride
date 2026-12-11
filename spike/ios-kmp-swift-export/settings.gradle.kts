// THROWAWAY spike for IOS-001 / ADR 0012: option B, Kotlin Swift export (Beta, Kotlin 2.5+).
// Compiles the same sources as ../ios-kmp. Run: `./android/gradlew -p spike/ios-kmp-swift-export <task>`.
pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenCentral()
    }
}

rootProject.name = "stride-ios-swift-export-spike"
