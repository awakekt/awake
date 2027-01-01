/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
plugins {
    `kotlin-dsl`
    `maven-publish`
    id("com.vanniktech.maven.publish")
}

group = "com.awakekt.awake.build"
apply(from = "../gradle/git-derived-version.gradle.kts")
version = extra["gitDerivedVersion"] as String

val publicPluginIds = setOf(
    "com.awakekt.awake.plugin.application",
    "com.awakekt.awake.plugin.game-distribution",
    "com.awakekt.awake.plugin.library",
    "com.awakekt.awake.plugin.project-content",
    "com.awakekt.awake.plugin.shader-pipeline",
    "com.awakekt.awake.plugin.icon-codegen",
    "com.awakekt.awake.plugin.scene-components",
    "com.awakekt.awake.plugin.dokka",
    "com.awakekt.awake.plugin.detekt",
    "com.awakekt.awake.plugin.spotless",
    "com.awakekt.awake.plugin.release-cut",
    "com.awakekt.awake.plugin.basis-transcoder",
    "com.awakekt.awake.plugin.socket-worker",
    "com.awakekt.awake.plugin.string-keys",
    "com.awakekt.awake.plugin.version-stamp",
)

repositories {
    gradlePluginPortal()
    google()
    // Google's mirror of Maven Central first, Central after it: a 429 or 5xx ends the lookup at the
    // repository that answers it, and Central throttles these runners; only a 404 moves on (#1592).
    // The mirror carries no Awake release, so com.awakekt goes straight to Central.
    maven("https://maven-central.storage-download.googleapis.com/maven2/") {
        name = "MavenCentralMirror"
        content {
            excludeGroupAndSubgroups("com.awakekt")
        }
    }
    mavenCentral()
}

// Embed the plugin release, independent of the consuming project's version or version catalog.
//
// Only the jars that are published need it. The Core build loads this project as an included build,
// and the jar is part of the classpath every plugin task class is loaded from, so a version in it
// changes the implementation of every task and no build cache entry from another version (`main`'s
// snapshot, an earlier release) can serve a release build. An included build therefore embeds a
// constant, which nothing in Core reads (it uses its own processor project). Building this project
// on its own (`-p build-logic`, as publishing and the plugin checks do) embeds the real version.
// `-Pawake.stampPluginVersion=true` forces the real version in an included build.
val pluginVersion = if (gradle.parent != null && findProperty("awake.stampPluginVersion") != "true") {
    "0.0.0-included"
} else {
    project.version.toString()
}
tasks.processResources {
    inputs.property("awakePluginVersion", pluginVersion)
    filesMatching("com/awakekt/awake/build/*.properties") {
        expand("version" to pluginVersion)
    }
}

dependencies {
    // From the catalog, so the Kotlin and AGP the plugins compile against are the ones the build
    // applies, and one edit moves both.
    implementation(libs.kotlin.gradle.plugin)
    implementation(libs.android.gradle.plugin)
    implementation(libs.detekt.gradle.plugin)
    implementation(libs.spotless.gradle.plugin)
    implementation(libs.dokka.gradle.plugin)
    implementation(libs.ksp.gradle.plugin)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinpoet)
    implementation("com.vanniktech:gradle-maven-publish-plugin:0.37.0")
    testImplementation(gradleTestKit())
    testImplementation(kotlin("test"))
    constraints {
        // AGP brings jackson-core 2.12.7; see the jackson-core entry in gradle/libs.versions.toml.
        implementation(libs.jackson.core)
    }
}

extensions.configure<com.vanniktech.maven.publish.MavenPublishBaseExtension>("mavenPublishing") {
    publishToMavenCentral(automaticRelease = true)

    val hasSigningKey = hasProperty("signingInMemoryKey") ||
        System.getenv("ORG_GRADLE_PROJECT_signingInMemoryKey") != null
    if (hasSigningKey) signAllPublications()

    pom {
        name.set("Awake Gradle Plugins")
        description.set("Gradle plugins used to build Awake Engine and Awake Studio projects.")
        url.set("https://github.com/awakekt/awake")
        licenses {
            license {
                name.set("Apache License, Version 2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
            }
        }
        scm {
            connection.set("scm:git:git://github.com/awakekt/awake.git")
            developerConnection.set("scm:git:ssh://git@github.com/awakekt/awake.git")
            url.set("https://github.com/awakekt/awake")
        }
        developers {
            developer {
                name.set("Ron June Valdoz")
                email.set("ronjune.valdoz@gmail.com")
            }
        }
    }
}

// A release stages these plugins next to the engine's modules, so both reach Central in one deployment
// (com.awakekt.awake.plugin.publish.gradle.kts).
providers.gradleProperty("awake.stagingRepository").orNull?.let { staging ->
    extensions.configure<org.gradle.api.publish.PublishingExtension> {
        repositories.maven {
            name = "centralStaging"
            url = uri(staging)
        }
    }
}

// Precompiled script plugins also generate marker publications for internal Awake build
// conventions. Keep those available to this build's composite consumers, but publish only the
// stable IDs in publicPluginIds, explicitly supported by the public build-logic artifact.
afterEvaluate {
    val publishing = extensions.getByType<org.gradle.api.publish.PublishingExtension>()
    publishing.publications
        .withType<org.gradle.api.publish.maven.MavenPublication>()
        .toList()
        .filter { publication ->
            publication.name.endsWith("PluginMarkerMaven") &&
                publication.name.removeSuffix("PluginMarkerMaven") !in publicPluginIds
        }
        .forEach(publishing.publications::remove)
}

val verifyAwakePluginPublications = tasks.register("verifyAwakePluginPublications") {
    group = "awake release"
    description = "Checks that only Awake's supported Gradle plugin markers are published."
    doLast {
        val publishing = project.extensions.getByType<org.gradle.api.publish.PublishingExtension>()
        val markerIds = publishing.publications
            .withType<org.gradle.api.publish.maven.MavenPublication>()
            .filter { it.name.endsWith("PluginMarkerMaven") }
            .map { it.name.removeSuffix("PluginMarkerMaven") }
            .toSet()
        check(markerIds == publicPluginIds) {
            "Expected only $publicPluginIds, but found marker publications $markerIds"
        }
    }
}

tasks.withType<org.gradle.api.publish.maven.tasks.AbstractPublishToMaven>().configureEach {
    dependsOn(verifyAwakePluginPublications)
    onlyIf {
        val publication = publication as? org.gradle.api.publish.maven.MavenPublication
        val isMarkerPublication = publication?.name?.endsWith("PluginMarkerMaven") == true
        !isMarkerPublication || publication.name.removeSuffix("PluginMarkerMaven") in publicPluginIds
    }
}

// A failed test prints its whole exception. A TestKit test's UnexpectedBuildFailure carries the
// nested build's output, so a dependency it could not resolve shows in the log, where
// scripts/gradle-retry.sh can see it, not only in the HTML report (#1592).
tasks.test {
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
