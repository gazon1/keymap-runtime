plugins {
    alias(libs.plugins.kotlin.jvm)
    id("detekt-convention")
    id("dokka-convention")
    id("spotless-convention")
}

dependencies {
    dokka(project(":keymap-core"))
    dokka(project(":keymap-compose"))
}

dokka {
    moduleName.set("Keymap Runtime")
    dokkaPublications.html {
        outputDirectory = layout.projectDirectory.dir("public/apidocs")
    }
}
