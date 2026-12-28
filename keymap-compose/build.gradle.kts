plugins {
    id("kotlin-convention")
    id("android-convention")
    id("detekt-convention")
    id("dokka-convention")
    id("spotless-convention")
    id("publish-convention")
    alias(libs.plugins.kover)
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    sourceSets {
        commonMain {
            dependencies {
                api(project(":keymap-core"))
                implementation(libs.compose.runtime)
                implementation(libs.compose.ui)
                implementation(libs.kotlinx.coroutines.core)
            }
        }

        commonTest {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.kotest.assertions.core)
                implementation(libs.kotlinx.coroutines.test)
            }
        }

        jvmTest {
            dependencies {
                implementation(libs.kotest.runner.junit5)
            }
        }
    }
}

android {
    namespace = "io.github.gazon1.keymap.compose"

    testOptions {
        unitTests {
            // The Compose runtime traces every composition with
            // `android.os.Trace`, which the stubbed Android artifact of a
            // unit test refuses to answer. Without the default values the
            // stub fails every composition with an `IllegalStateException`.
            isReturnDefaultValues = true
        }
    }
}
