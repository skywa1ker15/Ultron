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
rootProject.name = "UltronCapture"
// Pure-Kotlin intelligence engine, built as an included build so it can be
// compiled and tested on any JVM without the Android SDK.
includeBuild("core")
include(":app")
