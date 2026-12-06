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

rootProject.name = "CoreBuildsLauncherPrototype"
include(":app")
// Core Keys: the add-on that carries the two services Play Protect blocks in a sideloaded launcher.
include(":keys")
