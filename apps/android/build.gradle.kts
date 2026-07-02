// Top-level build file for the SafePath AI Android app.
// Plugins are declared here with `apply false` so their versions are resolved once
// for the whole project; individual modules (e.g. :app) then apply them.
plugins {
    // Android Gradle Plugin (AGP) 8.5.x — stable, works with Gradle 8.9.
    id("com.android.application") version "8.5.2" apply false
    // Kotlin 2.0.x — ships the built-in Compose compiler Gradle plugin.
    id("org.jetbrains.kotlin.android") version "2.0.20" apply false
    // Compose Compiler plugin (moved into the Kotlin repo as of Kotlin 2.0).
    id("org.jetbrains.kotlin.plugin.compose") version "2.0.20" apply false
    // Kotlin Symbol Processing — required by the Room compiler (Phase 5 offline cache).
    // The version prefix MUST match the Kotlin version above (2.0.20).
    id("com.google.devtools.ksp") version "2.0.20-1.0.25" apply false
}
