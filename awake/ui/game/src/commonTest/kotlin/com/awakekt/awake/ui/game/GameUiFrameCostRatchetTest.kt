/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.game

import com.awakekt.awake.compose.foundation.layout.Arrangement
import com.awakekt.awake.compose.foundation.layout.Box
import com.awakekt.awake.compose.foundation.layout.Column
import com.awakekt.awake.compose.foundation.layout.Row
import com.awakekt.awake.compose.foundation.layout.fillMaxSize
import com.awakekt.awake.compose.foundation.layout.fillMaxWidth
import com.awakekt.awake.compose.foundation.layout.padding
import com.awakekt.awake.compose.foundation.layout.width
import com.awakekt.awake.compose.foundation.sheet.SheetState
import com.awakekt.awake.compose.foundation.skin.Skin
import com.awakekt.awake.compose.foundation.skin.SurfaceStyle
import com.awakekt.awake.compose.foundation.skin.skin
import com.awakekt.awake.compose.game.InMemoryOverlayWindowPlaceStore
import com.awakekt.awake.compose.game.LocalOverlayWindowPlaceStore
import com.awakekt.awake.compose.game.WindowSizeBox
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.CompositionLocalProvider
import com.awakekt.awake.compose.runtime.provides
import com.awakekt.awake.compose.testing.composeFrame
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.platform.ComposeHost
import com.awakekt.awake.compose.ui.platform.FrameInput
import com.awakekt.awake.compose.ui.semantics.testTag
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.graphics2d.UiDrawPrimitive
import com.awakekt.awake.render.passes2d.UiRunCoalescer
import com.awakekt.awake.ui.game.chrome.Window
import com.awakekt.awake.ui.game.components.Badge
import com.awakekt.awake.ui.game.components.BadgeTone
import com.awakekt.awake.ui.game.components.Button
import com.awakekt.awake.ui.game.components.ButtonVariant
import com.awakekt.awake.ui.game.components.GameText
import com.awakekt.awake.ui.game.components.Pagination
import com.awakekt.awake.ui.game.components.Panel
import com.awakekt.awake.ui.game.components.TabBar
import com.awakekt.awake.ui.game.components.TabItem
import com.awakekt.awake.ui.game.hud.Gauge
import com.awakekt.awake.ui.game.hud.Slot
import com.awakekt.awake.ui.game.hud.UnitFrame
import com.awakekt.awake.ui.game.theme.GamePalettes
import com.awakekt.awake.ui.game.theme.GameSkinKeys
import com.awakekt.awake.ui.game.theme.GameSpace
import com.awakekt.awake.ui.game.theme.GameTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Deterministic frame-cost and invalidation ratchets for `:awake:ui:game`.
 *
 * Follows the same "counts, not milliseconds" discipline as `:awake:ui:shadcn`'s
 * `UiFrameCostRatchetTest`: wall-clock FPS is noisy across machines and software rasterisers, so
 * this suite asserts exact integer ceilings on GPU geometry ([UiDrawPrimitive.Mesh] vertices),
 * GPU batch/draw-call runs ([UiRunCoalescer]), total emitted primitives, and zero-recomposition /
 * zero-remeasure invariants during idle frames, window drags, and button hover/press transitions.
 */
class GameUiFrameCostRatchetTest {

    @Test
    fun defaultHudAndWindowStayWithinGeometryAndBatchBudget() {
        val primitives = composeFrame(FRAME_WIDTH, FRAME_HEIGHT) {
            gameUiFixture(skin = null)
        }.primitives
        assertGeometryBudget("default", primitives, MAX_DEFAULT_VERTICES, MAX_DEFAULT_RUNS, MAX_DEFAULT_PRIMITIVES)
    }

    @Test
    fun skinnedHudAndWindowStayWithinGeometryAndBatchBudget() {
        val primitives = composeFrame(FRAME_WIDTH, FRAME_HEIGHT) {
            gameUiFixture(skin = testGameSkin())
        }.primitives
        assertGeometryBudget("skinned", primitives, MAX_SKINNED_VERTICES, MAX_SKINNED_RUNS, MAX_SKINNED_PRIMITIVES)
    }

    @Test
    fun idleFramesSkipEveryCompositionAndMeasure() {
        val host = ComposeHost().apply {
            skipUnchangedComposition = true
            skipUnchangedMeasure = true
            retainUnchangedDraw = true
        }
        val input = FrameInput(FRAME_WIDTH, FRAME_HEIGHT)
        // Warm up first frame to establish initial composition, measure, and draw cache.
        host.frame(input) { gameUiFixture(skin = null) }
        val baseCompositionsSkipped = host.skippedCompositions
        val baseMeasuresSkipped = host.skippedMeasures
        val baseRetainedDraws = host.retainedDraws

        repeat(IDLE_FRAMES) {
            host.frame(input) { gameUiFixture(skin = null) }
        }

        assertEquals(
            IDLE_FRAMES,
            host.skippedCompositions - baseCompositionsSkipped,
            "idle game HUD + window must skip every composition",
        )
        assertEquals(
            IDLE_FRAMES,
            host.skippedMeasures - baseMeasuresSkipped,
            "idle game HUD + window must skip every measure",
        )
        assertTrue(
            host.retainedDraws > baseRetainedDraws,
            "idle game HUD + window must replay retained draw output",
        )
    }

    @Test
    fun draggingGameWindowSkipsCompositionAndMeasureEveryFrame() {
        val store = InMemoryOverlayWindowPlaceStore()
        val host = ComposeHost().apply {
            skipUnchangedComposition = true
            skipUnchangedMeasure = true
            retainUnchangedDraw = true
        }
        fun render(input: FrameInput) = host.frame(input) {
            CompositionLocalProvider(LocalOverlayWindowPlaceStore provides store) {
                gameUiFixture(skin = null)
            }
        }

        val initial = render(FrameInput(FRAME_WIDTH, FRAME_HEIGHT))
        val winBefore = initial.semantics.findTag("ratchet.win")
        val grabX = winBefore.x + 80
        val grabY = winBefore.y + 16

        // Press title bar.
        render(FrameInput(FRAME_WIDTH, FRAME_HEIGHT, pointerX = grabX, pointerY = grabY, pointerDown = true, pointerPressed = true))

        val skippedCompBefore = host.skippedCompositions
        val skippedMeasBefore = host.skippedMeasures

        // Drag smoothly across DRAG_STEPS frames: must be placement-only (0 recompositions, 0 remeasures).
        for (step in 1..DRAG_STEPS) {
            render(
                FrameInput(
                    FRAME_WIDTH,
                    FRAME_HEIGHT,
                    pointerX = grabX + step * 4,
                    pointerY = grabY + step * 2,
                    pointerDown = true,
                ),
            )
        }

        assertEquals(
            DRAG_STEPS,
            host.skippedCompositions - skippedCompBefore,
            "dragging Window must not recompose any frame",
        )
        assertEquals(
            DRAG_STEPS,
            host.skippedMeasures - skippedMeasBefore,
            "dragging Window must not remeasure any frame",
        )

        // Release and confirm the window actually moved.
        val endX = grabX + DRAG_STEPS * 4
        val endY = grabY + DRAG_STEPS * 2
        render(FrameInput(FRAME_WIDTH, FRAME_HEIGHT, pointerX = endX, pointerY = endY, pointerReleased = true))
        val winAfter = render(FrameInput(FRAME_WIDTH, FRAME_HEIGHT)).semantics.findTag("ratchet.win")
        assertEquals(winBefore.x + DRAG_STEPS * 4, winAfter.x, "window x must move by drag delta")
        assertEquals(winBefore.y + DRAG_STEPS * 2, winAfter.y, "window y must move by drag delta")
    }

    @Test
    fun hoveringAndPressingPrimaryButtonSkipsCompositionAndMeasure() {
        val host = ComposeHost().apply {
            skipUnchangedComposition = true
            skipUnchangedMeasure = true
            retainUnchangedDraw = true
        }
        fun render(input: FrameInput) = host.frame(input) {
            GameTheme(palette = GamePalettes.Dark) {
                Box(Modifier.fillMaxSize().padding(24.dp)) {
                    Button(
                        label = "Confirm",
                        onClick = {},
                        variant = ButtonVariant.Primary,
                        modifier = Modifier.testTag("ratchet.btn"),
                    )
                }
            }
        }

        val initial = render(FrameInput(400, 200))
        val btn = initial.semantics.findTag("ratchet.btn")
        val cx = btn.x + btn.width / 2
        val cy = btn.y + btn.height / 2

        val skippedCompBefore = host.skippedCompositions
        val skippedMeasBefore = host.skippedMeasures

        // Hover enter -> press -> release -> hover exit (4 frames): all draw-only.
        render(FrameInput(400, 200, pointerX = cx, pointerY = cy))
        render(FrameInput(400, 200, pointerX = cx, pointerY = cy, pointerDown = true, pointerPressed = true))
        render(FrameInput(400, 200, pointerX = cx, pointerY = cy, pointerReleased = true))
        render(FrameInput(400, 200, pointerX = 0, pointerY = 0))

        assertEquals(
            4,
            host.skippedCompositions - skippedCompBefore,
            "hovering and pressing a Primary Button must stay draw-only (0 recompositions)",
        )
        assertEquals(
            4,
            host.skippedMeasures - skippedMeasBefore,
            "hovering and pressing a Primary Button must stay draw-only (0 remeasures)",
        )
    }

    private fun assertGeometryBudget(
        label: String,
        primitives: List<UiDrawPrimitive>,
        maxVertices: Int,
        maxRuns: Int,
        maxPrimitives: Int,
    ) {
        val meshVertices = primitives.filterIsInstance<UiDrawPrimitive.Mesh>().sumOf { it.mesh.vertices.size }
        val runs = UiRunCoalescer.coalesce(primitives, MAX_QUADS_PER_RUN).size
        val primitiveCount = primitives.size
        println("PERF ui-game-$label meshVertices=$meshVertices runs=$runs primitives=$primitiveCount")

        assertTrue(
            meshVertices <= maxVertices,
            "$label game UI tessellates $meshVertices mesh vertices, over the $maxVertices ceiling",
        )
        assertTrue(
            runs <= maxRuns,
            "$label game UI coalesces into $runs draw runs, over the $maxRuns ceiling",
        )
        assertTrue(
            primitiveCount <= maxPrimitives,
            "$label game UI emits $primitiveCount primitives, over the $maxPrimitives ceiling",
        )
    }

    companion object {
        internal const val FRAME_WIDTH = 1280
        internal const val FRAME_HEIGHT = 720
        private const val MAX_QUADS_PER_RUN = 1024
        private const val IDLE_FRAMES = 20
        private const val DRAG_STEPS = 20

        // Measured 2026-12-22:
        // - default: meshVertices=0, runs=62, primitives=212
        // - skinned: meshVertices=0, runs=60, primitives=212
        // Tight ceilings: raise only with a justifying measurement; lower whenever optimizations earn room.
        private const val MAX_DEFAULT_VERTICES = 0
        private const val MAX_DEFAULT_RUNS = 66
        private const val MAX_DEFAULT_PRIMITIVES = 224
        private const val MAX_SKINNED_VERTICES = 0
        private const val MAX_SKINNED_RUNS = 64
        private const val MAX_SKINNED_PRIMITIVES = 224

        internal fun testGameSkin(): Skin = skin {
            frame(GameSkinKeys.WindowFrame, SurfaceStyle(top = Color.fromHex(0x161B26), edge = Color.fromHex(0x6D7D9E), radius = 6f))
            frame(GameSkinKeys.PanelFrame, SurfaceStyle(top = Color.fromHex(0x1E2433), edge = Color.fromHex(0x475570), radius = 4f))
            frame(GameSkinKeys.GaugeTrack, SurfaceStyle(top = Color.fromHex(0x0B0E14), radius = 3f))
            bar(GameSkinKeys.GaugeFill) { value, _ ->
                drawRoundedRect(0f, 0f, width * value, height.toFloat(), Color.fromHex(0xD94B4B), 2f)
            }
            states(
                GameSkinKeys.ButtonFace,
                mapOf(
                    SheetState.Normal to SurfaceStyle(top = Color.fromHex(0x283248), edge = Color.fromHex(0x66789C), radius = 4f),
                    SheetState.Hovered to SurfaceStyle(top = Color.fromHex(0x32405C), edge = Color.fromHex(0x8CA2CC), radius = 4f),
                    SheetState.Pressed to SurfaceStyle(top = Color.fromHex(0x1E2638), edge = Color.fromHex(0x556688), radius = 4f),
                ),
            )
            ink(GameSkinKeys.WindowFrame, Color.fromHex(0xF0F4FA))
            ink(GameSkinKeys.ButtonFace, mapOf(SheetState.Normal to Color.fromHex(0xF0F4FA), SheetState.Hovered to Color.White))
            states(
                GameSkinKeys.SlotFrame,
                mapOf(
                    SheetState.Normal to SurfaceStyle(top = Color.fromHex(0x1C2230), edge = Color.fromHex(0x485670), radius = 4f),
                    SheetState.Selected to SurfaceStyle(top = Color.fromHex(0x293247), edge = Color.fromHex(0xE0A94B), radius = 4f),
                ),
            )
        }

        context(_: Composer)
        internal fun gameUiFixture(skin: Skin?) {
            GameTheme(palette = GamePalettes.Dark, skin = skin) {
                WindowSizeBox {
                    Box(Modifier.fillMaxSize()) {
                        hudOverlay()
                        partyFinderWindow()
                    }
                }
            }
        }

        context(_: Composer)
        private fun hudOverlay() {
            Column(
                modifier = Modifier.width(280.dp).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(GameSpace.Sm),
            ) {
                UnitFrame(
                    name = "Vanguard",
                    subtitle = "Lv. 80",
                    statuses = {
                        Badge("Haste", tone = BadgeTone.Positive)
                        Badge("Shield", tone = BadgeTone.Accent)
                    },
                ) {
                    Gauge(fraction = 0.82f, label = "8200 / 10000")
                    Gauge(fraction = 0.55f, label = "550 / 1000", fillColor = Color.fromHex(0x3B82F6))
                }
                Row(horizontalArrangement = Arrangement.spacedByHorizontal(GameSpace.Xs)) {
                    for (i in 1..6) {
                        Slot(
                            selected = i == 1,
                            hotkey = i.toString(),
                            count = if (i == 2) "25" else null,
                            cooldownFraction = if (i == 3) 0.35f else 0f,
                            cooldownLabel = if (i == 3) "1.8" else null,
                            onClick = {},
                        )
                    }
                }
            }
        }

        context(_: Composer)
        private fun partyFinderWindow() {
            Window(
                id = "ratchet-window",
                title = "Party Finder",
                width = 460.dp,
                height = 320.dp,
                initialX = 360.dp,
                initialY = 80.dp,
                onClose = {},
                modifier = Modifier.testTag("ratchet.win"),
            ) {
                TabBar(
                    tabs = listOf(TabItem("Browse"), TabItem("Recruit")),
                    selectedIndex = 0,
                    onSelect = {},
                )
                partyRow("Vanguard Squad", "4/8 members", "Apply", ButtonVariant.Primary)
                partyRow("Dungeon Run", "2/8 members", "Join", ButtonVariant.Outline)
                Pagination(page = 1, pageCount = 5, onPageChange = {})
            }
        }

        context(_: Composer)
        private fun partyRow(title: String, members: String, action: String, variant: ButtonVariant) {
            Panel(Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetweenHorizontal,
                ) {
                    Column {
                        GameText(title)
                        GameText(members)
                    }
                    Button(action, onClick = {}, variant = variant)
                }
            }
        }

        internal fun List<com.awakekt.awake.compose.ui.semantics.SemanticsNode>.findTag(
            tag: String,
        ): com.awakekt.awake.compose.ui.semantics.SemanticsNode =
            firstNotNullOfOrNull { it.findTagOrNull(tag) } ?: error("Missing testTag=$tag")

        private fun com.awakekt.awake.compose.ui.semantics.SemanticsNode.findTagOrNull(
            tag: String,
        ): com.awakekt.awake.compose.ui.semantics.SemanticsNode? =
            if (testTag == tag) this else children.firstNotNullOfOrNull { it.findTagOrNull(tag) }
    }
}
