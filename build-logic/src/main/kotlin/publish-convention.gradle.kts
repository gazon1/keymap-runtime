import com.vanniktech.maven.publish.JavadocJar
import com.vanniktech.maven.publish.KotlinMultiplatform
import com.vanniktech.maven.publish.MavenPublishBaseExtension
import com.vanniktech.maven.publish.SourcesJar
import org.gradle.jvm.tasks.Jar

plugins {
    `maven-publish`
    id("com.vanniktech.maven.publish")
}

tasks.register<Jar>(name = "dokkaJavadocJar") {
    group = "dokka"
    description = "Assembles a jar archive containing javadoc documentation."
    val javadocTask = tasks.named("dokkaGenerateModuleJavadoc")
    dependsOn(javadocTask)
    from("build/dokka-module/javadoc")
    archiveClassifier.set("javadoc")
}

// Strip source-set prefixes (commonMain/, jvmMain/, etc.) from KMP sources jars
afterEvaluate {
    tasks.withType<Jar>().matching { it.name.endsWith("SourcesJar") }.configureEach {
        eachFile {
            val prefixes = listOf(
                "commonMain/",
                "commonTest/",
                "jvmMain/",
                "jvmTest/",
                "androidMain/",
                "androidUnitTest/",
            )
            for (prefix in prefixes) {
                if (path.startsWith(prefix)) {
                    path = path.removePrefix(prefix)
                    break
                }
            }
        }
        includeEmptyDirs = false
    }
}

// https://vanniktech.github.io/gradle-maven-publish-plugin/
configure<MavenPublishBaseExtension> {
    signAllPublications()
    publishToMavenCentral()

    logger.debug(
        "{}:{}:{} - {}({})",
        project.group,
        project.name,
        version,
        project.name,
        project.description,
    )
    coordinates(project.group.toString(), project.name, project.version.toString())
    configure(
        KotlinMultiplatform(
            javadocJar = JavadocJar.Dokka("dokkaJavadocJar"),
            sourcesJar = SourcesJar.Sources(),
        ),
    )

    pom {
        name.set(project.name)
        description.set(project.description)
        url.set("https://github.com/gazon1/keymap-runtime")
        inceptionYear.set("2026")

        licenses {
            license {
                name.set("MIT License")
                url.set("https://opensource.org/licenses/MIT")
            }
        }

        developers {
            developer {
                id.set("gazon1")
                name.set("Drobin Max")
                url.set("https://github.com/gazon1")
            }
        }

        scm {
            connection.set("scm:git:git://github.com/gazon1/keymap-runtime.git")
            developerConnection.set("scm:git:ssh://github.com/gazon1/keymap-runtime.git")
            url.set("https://github.com/gazon1/keymap-runtime")
        }
    }
}
