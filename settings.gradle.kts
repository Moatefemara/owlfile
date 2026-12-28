pluginManagement {
    repositories {
        mavenCentral()
        gradlePluginPortal()
        google { content { includeGroupByRegex("com\\.android.*"); includeGroupByRegex("com\\.google.*"); includeGroupByRegex("androidx.*") } }
    }
}
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        if (providers.gradleProperty("androidApp").isPresent) google { content { includeGroupByRegex("com\\.android.*"); includeGroupByRegex("com\\.google.*"); includeGroupByRegex("androidx.*") } }
    }
}
rootProject.name = "OWLFILE"
include(":core")
// The Android app needs the Android SDK: -PandroidApp
if (providers.gradleProperty("androidApp").isPresent) include(":app")
// The app's screens on a plain JVM, for machines without an emulator: -Pframe=<folder with the framework jars>
if (providers.gradleProperty("frame").isPresent) include(":robo")
