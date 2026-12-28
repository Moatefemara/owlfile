buildscript {
    // The Android plugin has to share a class loader with Kotlin's, and is only fetched when the app is built.
    if (providers.gradleProperty("androidApp").isPresent) {
        repositories { google(); mavenCentral(); gradlePluginPortal() }
        dependencies { classpath("com.android.tools.build:gradle:8.13.1") }
    }
}
plugins {
    kotlin("jvm") version "2.2.21" apply false
    kotlin("android") version "2.2.21" apply false
}
