pluginManagement {
    repositories {
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositories {
        mavenCentral()
    }
}

rootProject.name = "keymap-runtime"

includeBuild("build-logic")

include(
    ":docs",
    ":lib",
    ":examples",
)