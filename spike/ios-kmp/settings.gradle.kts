// THROWAWAY spike for IOS-001 / ADR 0012. A standalone Gradle build, not part of android/.
// Run it with the android wrapper: `./android/gradlew -p spike/ios-kmp <task>`.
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

rootProject.name = "stride-ios-kmp-spike"
