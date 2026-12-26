pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
        google()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
        google()
    }
}

rootProject.name = "keymap-runtime"

includeBuild("build-logic")

include(
    ":docs",
    ":keymap-core",
    ":keymap-compose",
    ":examples",
)
