plugins {
    kotlin("multiplatform") version "2.3.21"
    id("com.android.library") version "8.13.2"
}

val jitpackVersion = providers.gradleProperty("jitpackVersion").get()

kotlin {
    androidTarget()
    jvm()

    sourceSets {
        commonMain.dependencies {
            implementation("com.github.gazon1.keymap-runtime:keymap-core:$jitpackVersion")
            implementation("com.github.gazon1.keymap-runtime:keymap-compose:$jitpackVersion")
            implementation("org.jetbrains.compose.runtime:runtime:1.11.0")
            implementation("org.jetbrains.compose.ui:ui:1.11.0")
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
        }
    }
}

android {
    namespace = "io.github.gazon1.keymap.consumer"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
    }
}
