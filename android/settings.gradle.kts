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
        // GeckoView is published only here; Maven Central has no copy.
        maven("https://maven.mozilla.org/maven2")
    }
}
rootProject.name = "AppleMusicTV"
include(":app")
