/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.build

import org.gradle.testkit.runner.GradleRunner
import java.io.File
import java.util.jar.JarFile
import java.util.zip.ZipFile
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GameDistributionPluginTest {
    @Test
    fun installedLauncherAndZipKeepBothRuntimeJarsInOrder() {
        val dir = createTempDirectory("awake game ").toFile()
        try {
            dir.resolve("settings.gradle").writeText("rootProject.name = 'demo'; include 'first', 'second'")
            for (module in listOf("first", "second")) {
                val project = dir.resolve(module).apply { mkdirs() }
                project.resolve("build.gradle").writeText("plugins { id 'java' }; jar { archiveFileName = 'runtime.jar' }")
                val sources = project.resolve("src/main/java").apply { mkdirs() }
                sources.resolve("Thing.java").writeText("package $module; public class Thing {}")
            }
            dir.resolve("build.gradle").writeText(
                """
                plugins { id 'com.awakekt.awake.plugin.game-distribution' }
                application { mainClass = 'Game' }
                dependencies { implementation project(':second'); implementation project(':first') }
                """.trimIndent(),
            )
            dir.resolve("src/main/java").mkdirs()
            dir.resolve("src/main/java/Game.java").writeText(
                "public class Game { public static void main(String[] args) { new first.Thing(); new second.Thing(); } }",
            )
            GradleRunner.create().withProjectDir(dir).withPluginClasspath()
                .withArguments("installDist", "distZip", "--offline", "--max-workers=2").build()
            val lib = dir.resolve("build/install/demo/lib")
            val index = lib.resolve("awake-classpath.jar")
            val paths = JarFile(index).use { it.manifest.mainAttributes.getValue("Class-Path").split(" ") }
            assertEquals(listOf("demo.jar", "second-runtime.jar", "first-runtime.jar"), paths)
            val java = File(System.getProperty("java.home"), "bin/java").absolutePath
            assertEquals(0, ProcessBuilder(java, "-cp", index.path, "Game").inheritIO().start().waitFor())
            ZipFile(dir.resolve("build/distributions/demo.zip")).use { zip ->
                for (path in paths + index.name) assertTrue(zip.getEntry("demo/lib/$path") != null)
            }
        } finally {
            dir.deleteRecursively()
        }
    }
}
