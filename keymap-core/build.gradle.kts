plugins {
    id("kotlin-convention")
    id("android-convention")
    id("detekt-convention")
    id("dokka-convention")
    id("spotless-convention")
    id("publish-convention")
    alias(libs.plugins.kover)
}

kotlin {
    sourceSets {
        commonTest {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.kotest.assertions.core)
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
    namespace = "io.github.gazon1.keymap.core"
}
