pluginManagement {
    includeBuild("build-logic")
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
    }
}

rootProject.name = "stride"
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

include(":app")
include(":benchmarks")

include(":core:model")
include(":core:common")
include(":core:science")
include(":core:shared")
include(":core:testing")
include(":core:designsystem")
include(":core:ui")
include(":core:navigation")
include(":core:garmin")
include(":core:datastore")
include(":core:database")
include(":core:data")
include(":core:data-testing")

include(":feature:today")
include(":feature:session")
include(":feature:activities")
include(":feature:fitness")
include(":feature:plan")
include(":feature:race")

include(":feature:onboarding")
include(":feature:connect")
include(":feature:settings")
include(":feature:coach")
include(":feature:strength")
include(":feature:widget")

// Debug builds only (debugImplementation in :app): demo scenarios and their switch.
include(":feature:debug")
