/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.project.cli

import java.util.jar.JarOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GameRecorderTest {
    @Test
    fun frameBoundariesPreserveEverySimulationTick() {
        for (fps in 1..RECORD_TICKS) {
            var ticks = 0
            repeat(fps * 10) { frame ->
                ticks += ticksForFrame(frame, fps)
                assertEquals((frame + 1) * RECORD_TICKS / fps, ticks)
            }
            assertEquals(RECORD_TICKS * 10, ticks)
        }
    }

    @Test
    fun missingGameAndInvalidSettingsAreUsageErrorsAndMissingProviderIsAFailure() {
        val root = createTempDirectory("record game").toFile()
        try {
            val err = StringBuilder()
            val cli = AwakeCli(StringBuilder(), err, root)
            assertEquals(2, cli.run(listOf("record")))
            assertEquals(2, cli.run(listOf("record", "game")))
            assertTrue("installDist" in err.toString())
            val lib = root.resolve("game/lib").apply { mkdirs() }
            JarOutputStream(lib.resolve("awake-classpath.jar").outputStream()).use { }
            assertEquals(2, cli.run(listOf("record", "game", "--fps", "61")))
            assertEquals(2, cli.run(listOf("record", "game", "--frames", "0")))
            val loader = Thread.currentThread().contextClassLoader
            assertEquals(1, cli.run(listOf("record", "game")))
            assertTrue("GameRecording" in err.toString())
            assertEquals(loader, Thread.currentThread().contextClassLoader)
        } finally {
            root.deleteRecursively()
        }
    }
}
