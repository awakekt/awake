/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.authoring

import com.awakekt.awake.compose.foundation.ScrollState
import com.awakekt.awake.compose.foundation.clickable
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.Column
import com.awakekt.awake.compose.foundation.layout.fillMaxSize
import com.awakekt.awake.compose.foundation.layout.size
import com.awakekt.awake.compose.foundation.verticalScroll
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.input.Input
import com.awakekt.awake.ecs.System
import com.awakekt.awake.ecs.World
import com.awakekt.awake.engine.bootstrap.dsl.app
import com.awakekt.awake.engine.compose.composeAppModule
import com.awakekt.awake.engine.platform.dsl.requireService
import com.awakekt.awake.scene.authoring.infrastructure.gameplayInput
import com.awakekt.awake.scene.runtime.SceneAppLifecycleRuntime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Verifies that scene systems and camera controls read this frame's UI input ownership rather than
 * the previous frame's, and that wheel input over interactive UI (including scrollers at their
 * boundary and non-scrolling panels) does not leak into gameplay (#1851).
 */
class CameraWheelUiOwnershipTest {

    private class ScrollProbe(private val onUpdate: () -> Unit) : System {
        override fun update(world: World, delta: Float) = onUpdate()
    }

    @Test
    fun firstWheelNotchOverScrollablePanelDoesNotLeakToGameplayOnTheSameFrame() = runTest {
        val scrollState = ScrollState()
        val seenY = mutableListOf<Float>()
        val game = app {
            scene("scroll-lag") {
                frameSystem("probe") { ScrollProbe { seenY += gameplayInput().scrollDeltaY } }
                ui {
                    Box(Modifier.fillMaxSize()) {
                        Column(Modifier.size(120.dp, 120.dp).verticalScroll(scrollState)) {
                            Box(Modifier.size(120.dp, 400.dp))
                        }
                    }
                }
            }
        }
        game.ready(RecordingRenderer())
        val input = game.requireService<Input>()

        // Frame 1 places the UI tree with the pointer outside the panel.
        input.setPointer(false, 250f, 200f)
        input.updateSnapshot()
        game.update(1f / 60f, 320f, 240f)

        // Frame 2 moves into the scrollable panel AND sends the first wheel notch on the same frame.
        input.setPointer(false, 60f, 60f)
        input.scrollDeltaY = -1f
        input.updateSnapshot()
        game.update(1f / 60f, 320f, 240f)

        assertEquals(0f, seenY.last(), "first wheel notch over a scrollable UI panel must not leak into gameplay")
        assertTrue(scrollState.value > 0, "the scrollable UI panel must still receive the wheel event")
        game.dispose()
    }

    @Test
    fun wheelOverScrollerAtItsEndDoesNotLeakToGameplay() = runTest {
        val scrollState = ScrollState()
        var lastX = -99f
        var lastY = -99f
        val game = app {
            scene("scroll-end") {
                frameSystem("probe") {
                    ScrollProbe {
                        val gameplay = gameplayInput()
                        lastX = gameplay.scrollDeltaX
                        lastY = gameplay.scrollDeltaY
                    }
                }
                ui {
                    Box(Modifier.fillMaxSize()) {
                        // Content fits inside viewport -> maxValue == 0, so scrolling cannot consume.
                        Column(Modifier.size(120.dp, 120.dp).verticalScroll(scrollState)) {
                            Box(Modifier.size(120.dp, 60.dp))
                        }
                    }
                }
            }
        }
        game.ready(RecordingRenderer())
        val input = game.requireService<Input>()
        val runtime = game.requireService<SceneAppLifecycleRuntime>()

        // Frame 1 lays out the tree.
        input.setPointer(false, 60f, 60f)
        input.updateSnapshot()
        game.update(1f / 60f, 320f, 240f)

        // Frame 2 scrolls over the scroller already at its boundary.
        input.scrollDeltaX = 1.25f
        input.scrollDeltaY = -2f
        input.updateSnapshot()
        game.update(1f / 60f, 320f, 240f)

        assertFalse(runtime.uiOwnership.isScrollConsumed, "a scroller at its end still reports isScrollConsumed = false")
        assertTrue(runtime.uiOwnership.isPointerOverUi, "a scroller at its end still marks the pointer as over UI")
        assertEquals(0f, lastY, "vertical wheel over a scroller at its end must not zoom the camera")
        assertEquals(0f, lastX, "horizontal wheel over a scroller at its end must not pan the camera")
        game.dispose()
    }

    @Test
    fun wheelOverInteractivePanelIsBlockedWhileViewportBackgroundPassesThrough() = runTest {
        var lastY = 0f
        val game = app {
            scene("panel-vs-world") {
                frameSystem("probe") { ScrollProbe { lastY = gameplayInput().scrollDeltaY } }
                ui {
                    // Full-size plain Box is transparent background (HELD); inner panel is interactive (TAKEN).
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.size(120.dp, 120.dp).clickable {})
                    }
                }
            }
        }
        game.ready(RecordingRenderer())
        val input = game.requireService<Input>()

        // Frame 1 lays out the panel.
        input.setPointer(false, 60f, 60f)
        input.updateSnapshot()
        game.update(1f / 60f, 320f, 240f)

        // Wheel over the non-scrolling clickable panel must not reach gameplay.
        input.scrollDeltaY = -1f
        input.updateSnapshot()
        game.update(1f / 60f, 320f, 240f)
        assertEquals(0f, lastY, "wheel over an interactive non-scrolling panel must not reach gameplay")

        // Moving onto the transparent viewport background lets wheel reach gameplay on the same frame.
        input.setPointer(false, 260f, 200f)
        input.scrollDeltaY = 1.5f
        input.updateSnapshot()
        game.update(1f / 60f, 320f, 240f)
        assertEquals(1.5f, lastY, "wheel over open viewport background must reach gameplay")
        game.dispose()
    }

    @Test
    fun appLevelComposeModuleOwnershipAppliesBeforeSceneSystemsOnTheSameFrame() = runTest {
        val scrollState = ScrollState()
        val seenY = mutableListOf<Float>()
        val game = app {
            install(
                composeAppModule(
                    content = {
                        Box(Modifier.fillMaxSize()) {
                            Column(Modifier.size(120.dp, 120.dp).verticalScroll(scrollState)) {
                                Box(Modifier.size(120.dp, 400.dp))
                            }
                        }
                    },
                    presentWithoutScene = false,
                ),
            )
            scene("compose-app-module") {
                frameSystem("probe") { ScrollProbe { seenY += gameplayInput().scrollDeltaY } }
            }
        }
        game.ready(RecordingRenderer())
        val input = game.requireService<Input>()

        // Frame 1 places the app-level Compose UI tree.
        input.setPointer(false, 250f, 200f)
        input.updateSnapshot()
        game.update(1f / 60f, 320f, 240f)

        // Frame 2 moves into the panel and scrolls on the same frame.
        input.setPointer(false, 60f, 60f)
        input.scrollDeltaY = -1f
        input.updateSnapshot()
        game.update(1f / 60f, 320f, 240f)

        assertEquals(0f, seenY.last(), "app-level Compose UI must claim this frame's wheel before scene systems run")
        assertTrue(scrollState.value > 0, "app-level Compose UI must still apply the wheel event once")
        game.dispose()
    }
}
