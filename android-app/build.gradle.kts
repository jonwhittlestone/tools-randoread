// Top-level build file. Plugins are declared here (not applied) so every module
// resolves the same versions from the version catalog.
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// This repo lives in Dropbox (design doc 05.09.04, D5): build output goes to
// ~/.cache instead, so hundreds of MB of intermediates never sync between machines.
val outsideDropbox = File(System.getProperty("user.home"), ".cache/tools-randoread-android")
allprojects {
    layout.buildDirectory.set(File(outsideDropbox, "build/${project.path.replace(':', '/')}"))
}
