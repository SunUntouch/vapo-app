pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "vapo-app"
include(":shared")
include(":androidApp")
include(":baselineprofile")
// Windows desktop app (inbox/vapo-app#31, #113): the shared app in a Compose Desktop window
include(":desktopApp")
