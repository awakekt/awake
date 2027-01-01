/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
import java.net.URI
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier

// Use the same ordered class path for installDist, both archives and the recording host.
// A manifest keeps the Windows command below cmd.exe's limit even for a large KMP graph.
plugins {
    application
}

val runtimeArtifacts = configurations.runtimeClasspath.get().incoming.artifacts.resolvedArtifacts
val appJar = tasks.jar.flatMap { it.archiveFile }
val distributedNames = runtimeArtifacts.zip(appJar) { artifacts, application ->
    val entries = linkedMapOf(application.asFile to "app")
    for (artifact in artifacts) {
        val id = artifact.id.componentIdentifier
        entries[artifact.file] = when (id) {
            is ModuleComponentIdentifier -> id.group
            is ProjectComponentIdentifier -> id.buildTreePath
            else -> "file"
        }
    }
    val counts = entries.keys.groupingBy { it.name.lowercase() }.eachCount()
    val used = mutableSetOf("awake-classpath.jar")
    entries.mapValues { (file, owner) ->
        val prefix = owner.trim(':').replace(Regex("[^a-zA-Z0-9_.-]"), "-")
        val base = if (counts.getValue(file.name.lowercase()) > 1) "$prefix-${file.name}" else file.name
        var candidate = base
        var suffix = 1
        while (!used.add(candidate.lowercase())) candidate = "${suffix++}-$base"
        candidate
    }
}

val classPathJar = tasks.register<Jar>("awakeClasspathJar") {
    archiveFileName.set("awake-classpath.jar")
    destinationDirectory.set(layout.buildDirectory.dir("awake-launcher"))
    val paths = distributedNames.map { names ->
        names.values.joinToString(" ") { URI(null, null, it, null).toASCIIString() }
    }
    inputs.property("orderedPaths", paths)
    manifest.attributes("Class-Path" to paths)
}

tasks.named<CreateStartScripts>("startScripts") {
    classpath = files(classPathJar)
}

distributions.main {
    contents {
        from(classPathJar) { into("lib") }
        eachFile {
            if (relativePath.parent?.lastName == "lib") {
                distributedNames.get()[file]?.let { name = it }
            }
        }
    }
}
