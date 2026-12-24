/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.game

import com.awakekt.awake.compose.foundation.interaction.Interaction
import com.awakekt.awake.compose.foundation.interaction.InteractionSource
import com.awakekt.awake.compose.foundation.sheet.SheetState
import com.awakekt.awake.compose.game.InMemoryOverlayWindowPlaceStore
import com.awakekt.awake.compose.game.LocalOverlayWindowPlaceStore
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.provides
import com.awakekt.awake.compose.ui.platform.ComposeHost
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.testing.allocation.assertAllocatesAtMost
import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import com.awakekt.awake.ui.game.GameUiFrameCostRatchetTest.Companion.findTag
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * JVM allocation gates for `:awake:ui:game`, running with `-XX:-DoEscapeAnalysis` (configured in
 * `awake/ui/game/build.gradle.kts`) so desktop JVM counts the short-lived objects Android ART and
 * Kotlin/Wasm actually allocate per frame.
 *
 * Uses Awake's shared [readAllocation] windowed median helper (`verifyAllocationGates` compliant).
 */
class GameUiAllocationRatchetTest {

    @Test
    fun idleGameHudWithRetainedDrawStaysUnderAllocationCeiling() {
        val host = ComposeHost().apply {
            skipUnchangedComposition = true
            skipUnchangedMeasure = true
            retainUnchangedDraw = true
        }
        val input = FrameInput(GameUiFrameCostRatchetTest.FRAME_WIDTH, GameUiFrameCostRatchetTest.FRAME_HEIGHT)
        val skin = GameUiFrameCostRatchetTest.testGameSkin()
        // Establish steady-state tree before measuring.
        repeat(WARMUP_FRAMES) {
            host.frame(input) { GameUiFrameCostRatchetTest.gameUiFixture(skin = skin) }
        }

        val reading = readAllocation(WINDOW_FRAMES) {
            repeat(WINDOW_FRAMES) {
                host.frame(input) { GameUiFrameCostRatchetTest.gameUiFixture(skin = skin) }
            }
        }
        println("PERF ui-game-idle-alloc: $reading")
        assertAllocatesAtMost(reading, IDLE_RETAINED_CEILING_BYTES, "idle GameTheme HUD + Window")
    }

    @Test
    fun draggingGameWindowWithRetainedDrawStaysUnderAllocationCeiling() {
        val store = InMemoryOverlayWindowPlaceStore()
        val host = ComposeHost().apply {
            skipUnchangedComposition = true
            skipUnchangedMeasure = true
            retainUnchangedDraw = true
        }
        fun render(input: FrameInput) = host.frame(input) {
            CompositionLocalProvider(LocalOverlayWindowPlaceStore provides store) {
                GameUiFrameCostRatchetTest.gameUiFixture(skin = null)
            }
        }

        val startFrame = render(FrameInput(GameUiFrameCostRatchetTest.FRAME_WIDTH, GameUiFrameCostRatchetTest.FRAME_HEIGHT))
        val winNode = startFrame.semantics.findTag("ratchet.win")
        val grabX = winNode.x + 80
        val grabY = winNode.y + 16
        render(
            FrameInput(
                GameUiFrameCostRatchetTest.FRAME_WIDTH,
                GameUiFrameCostRatchetTest.FRAME_HEIGHT,
                pointerX = grabX,
                pointerY = grabY,
                pointerDown = true,
                pointerPressed = true,
            ),
        )

        var step = 0
        val reading = readAllocation(DRAG_WINDOW_FRAMES) {
            repeat(DRAG_WINDOW_FRAMES) {
                step++
                val dx = (step % 40) - 20
                render(
                    FrameInput(
                        GameUiFrameCostRatchetTest.FRAME_WIDTH,
                        GameUiFrameCostRatchetTest.FRAME_HEIGHT,
                        pointerX = grabX + dx,
                        pointerY = grabY,
                        pointerDown = true,
                    ),
                )
            }
        }
        println("PERF ui-game-drag-alloc: $reading")
        assertAllocatesAtMost(reading, DRAG_RETAINED_CEILING_BYTES, "dragging Window placement-only frame")
    }

    @Test
    fun skinnedSurfacePartAndInkLookupAllocatesNothingInSteadyState() {
        val skin = GameUiFrameCostRatchetTest.testGameSkin()
        val source = InteractionSource()
        val enter = Interaction.Hover.Enter
        val exit = Interaction.Hover.Exit(enter)
        var checksum = 0

        val reading = readAllocation(SKIN_LOOKUP_OPS) {
            repeat(SKIN_LOOKUP_OPS) {
                source.tryEmit(enter)
                if (GameSkinKeys.WindowFrame in skin) checksum++
                if (GameSkinKeys.PanelFrame in skin) checksum++
                if (GameSkinKeys.ButtonFace in skin) checksum++
                if (GameSkinKeys.SlotFrame in skin) checksum++
                if (GameSkinKeys.GaugeFill in skin) checksum++
                if (skin.ink(GameSkinKeys.WindowFrame) != null) checksum++
                if (skin.ink(GameSkinKeys.ButtonFace, SheetState.Hovered) != null) checksum++
                source.tryEmit(exit)
            }
        }
        assertTrue(checksum > 0)
        println("PERF ui-game-skin-lookup: $reading")
        assertAllocatesNothing(reading, "GameSkinKeys membership and ink lookup")
    }

    private companion object {
        const val WARMUP_FRAMES = 50
        const val WINDOW_FRAMES = 200
        const val DRAG_WINDOW_FRAMES = 100
        const val SKIN_LOOKUP_OPS = 20_000

        // Measured 2026-12-22 with -XX:-DoEscapeAnalysis:
        // - idle retained draw: 160 B/frame (median of 5 x 200 frames)
        // - dragging Window (placement-only + retained draw): 1,383 B/frame (median of 5 x 100 frames)
        // Tight ceilings: any accidental recomposition or remeasure blows past these by 10x+.
        const val IDLE_RETAINED_CEILING_BYTES = 512L
        const val DRAG_RETAINED_CEILING_BYTES = 2_000L
    }
}
